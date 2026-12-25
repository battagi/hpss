package com.hps.powerconnect;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = "spring.datasource.url=jdbc:h2:mem:catalog-import-test;DB_CLOSE_DELAY=-1;MODE=Oracle")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class CatalogImportIntegrationTest {
  private static final List<String> EXPECTED =
      List.of(
          "GetEligibleHierarchies", "CreateCorporate", "AddCorporateAccounts", "GetCorporateDetails",
          "SearchCorporate", "SetCorporateDetails", "UpdateCorporateStatus", "GetCorporateHierarchy",
          "GetCorporateSelectedProducts", "SetCorpDomain", "GetCorpDomain", "SearchTransactions",
          "UpdateCollaboratorAuthenticationCode", "GetCardCharacteristics", "GetSummaryCardTransactions",
          "TokenAuthentication", "SetCustomerDetail", "GetCustomerDetails", "CheckCorporateContactInformation",
          "UpdateCustomerDemog", "UpdateCustomerCategory", "UpdateCustomerName", "UpdateCustomerEmail",
          "UpdateCustomerPhoneNumber", "UpdateCustomerStatus", "UpdateAddress", "GetEventNotificationList",
          "UpdateEventNotification", "UpdateAlertService", "ImportCollaborators", "SearchCollaborators",
          "InitiateCollaboratorSubscription", "GetCollaboratorInitiatedSubscription",
          "UpdateCollaboratorSubscriptionStatus", "DeleteCollaboratorSubscription", "CheckDeduplicationControl",
          "updateCustomerDetails", "SetObjectMemo", "SearchObjectMemo");

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired CatalogService catalog;
  @Autowired CatalogImportService importer;
  @Autowired AccountStore accounts;

  private String actor() {
    return accounts.byEmail("admin@powerconnect.local").orElseThrow().id();
  }

  private RequestPostProcessor admin() {
    return jwt().jwt(token -> token.subject(actor()))
        .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
  }

  private List<CatalogImportService.Entry> batch() throws Exception {
    try (var input = new ClassPathResource("catalogue/hps-batch-07.json").getInputStream()) {
      return json.readValue(input, new TypeReference<List<CatalogImportService.Entry>>() {});
    }
  }

  private long count(String table) {
    return db.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
  }

  @Test
  @Transactional
  void startupMakesAllThirtyNineOperationsAvailableThroughBothCatalogueEndpoints() throws Exception {
    assertThat(batch()).hasSize(39);
    assertThat(batch()).extracting(CatalogImportService.Entry::name)
        .containsExactlyInAnyOrderElementsOf(EXPECTED);
    var listed =
        mvc.perform(get("/api/catalog").with(admin()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    var catalogueNames = new ArrayList<String>();
    json.readTree(listed).forEach(item -> catalogueNames.add(item.get("name").asText()));
    assertThat(catalogueNames).containsAll(EXPECTED);
    assertThat(catalogueNames.stream().filter(EXPECTED::contains)).hasSize(39);

    var foundation =
        mvc.perform(get("/api/foundation/catalog").with(admin()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    var familyNames = new ArrayList<String>();
    json.readTree(foundation).forEach(item -> {
      if (EXPECTED.contains(item.get("name").asText())) {
        assertThat(item.get("version").asText()).isEqualTo("v3.5");
        familyNames.add(item.get("name").asText());
      }
    });
    assertThat(familyNames).containsExactlyInAnyOrderElementsOf(EXPECTED);

    for (var api : catalog.list()) {
      if (!EXPECTED.contains(api.name())) continue;
      assertThat(api.enabled()).isTrue();
      var version = catalog.versions(api.id()).get(0);
      assertThat(version.label()).isEqualTo("v3.5");
      assertThat(version.enabled()).isTrue();
      assertThat(version.timeoutMs()).isEqualTo(5000);
      var source = batch().stream().filter(entry -> entry.name().equals(api.name())).findFirst().orElseThrow();
      assertThat(version.upstreamUrl()).isEqualTo(source.upstreamUrl());
      mvc.perform(get("/api/catalog/" + api.id() + "/versions").with(admin()))
          .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(version.id()));
    }
    assertThat(db.sql(
        "SELECT COUNT(*) FROM api_catalog c JOIN api_versions v ON v.api_id=c.id"
            + " JOIN API_M_SERVICE_UNITS s ON s.ID=v.legacy_service_id"
            + " WHERE c.api_name IN (:names) AND s.WEB_SERVICE_NAME=c.api_name"
            + " AND s.WEB_SERVICE_VERSION=v.version_label AND s.DESTINATION_URI=v.upstream_url"
            + " AND s.WEB_SERVICE_URL=('/gateway/' || v.id)")
        .param("names", EXPECTED).query(Long.class).single()).isEqualTo(39);
    var transactions = catalog.list().stream().filter(api -> api.name().equals("SearchTransactions"))
        .findFirst().orElseThrow();
    assertThat(catalog.versions(transactions.id()).get(0).upstreamUrl()).endsWith("/SearchTransactions/V4");
    assertThat(catalog.versions(transactions.id()).get(0).label()).isEqualTo("v3.5");
  }

  @Test
  @Transactional
  void reimportDoesNotAddApisVersionsLegacyRowsOrAuditEvents() throws Exception {
    long apis = count("api_catalog"), versions = count("api_versions");
    long legacy = count("API_M_SERVICE_UNITS"), audit = count("audit_events");
    var result = importer.importEntries(actor(), batch());
    assertThat(result).isEqualTo(new CatalogImportService.Result(39, 0, 0, 39));
    mvc.perform(post("/api/catalog/import").with(admin()).contentType("application/json")
            .content(json.writeValueAsBytes(batch())))
        .andExpect(status().isOk()).andExpect(jsonPath("$.skipped").value(39))
        .andExpect(jsonPath("$.versionsCreated").value(0));
    assertThat(count("api_catalog")).isEqualTo(apis);
    assertThat(count("api_versions")).isEqualTo(versions);
    assertThat(count("API_M_SERVICE_UNITS")).isEqualTo(legacy);
    assertThat(count("audit_events")).isEqualTo(audit);
  }

  @Test
  @Transactional
  void reimportPreservesExistingIdsDisabledFlagsAndCustomizedRouteSettings() throws Exception {
    var api = catalog.list().stream().filter(item -> item.name().equals(EXPECTED.get(0)))
        .findFirst().orElseThrow();
    var previous = catalog.versions(api.id()).get(0);
    var configured = catalog.save(actor(), api.id(), "geteligiblehierarchies", "Local description", false);
    catalog.saveVersion(actor(), api.id(), previous.id(), " V3.5 ",
        "http://localhost:9099/customized", false, 1700, "{\"openapi\":\"3.0.3\",\"paths\":{}}");
    var version = catalog.version(previous.id());
    var legacy = db.sql("SELECT * FROM API_M_SERVICE_UNITS WHERE ID=(SELECT legacy_service_id FROM api_versions WHERE id=:id)")
        .param("id", previous.id()).query().singleRow();
    long audit = count("audit_events");
    assertThat(importer.importEntries(actor(), batch()).versionsCreated()).isZero();
    assertThat(catalog.list().stream().filter(item -> item.id().equals(api.id())).findFirst().orElseThrow())
        .isEqualTo(configured);
    assertThat(catalog.version(previous.id())).isEqualTo(version);
    assertThat(db.sql("SELECT * FROM API_M_SERVICE_UNITS WHERE ID=(SELECT legacy_service_id FROM api_versions WHERE id=:id)")
        .param("id", previous.id()).query().singleRow()).isEqualTo(legacy);
    assertThat(count("audit_events")).isEqualTo(audit);
  }

  @Test
  @Transactional
  void addsDistinctPowercardFamiliesToOneApiAndDeduplicatesWithinTheBatch() {
    String name = "Future Operation " + UUID.randomUUID();
    var entries = List.of(
        new CatalogImportService.Entry(name, "Original", "3.5", "https://example.test/v35", null),
        new CatalogImportService.Entry(" " + name.toLowerCase() + " ", "Other", "V4", "https://example.test/v4", null),
        new CatalogImportService.Entry(name, "Original", " V3.5 ", "https://example.test/v35", null));
    assertThat(importer.importEntries(actor(), entries))
        .isEqualTo(new CatalogImportService.Result(3, 1, 2, 1));
    var api = catalog.list().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    assertThat(api.description()).isEqualTo("Original");
    assertThat(catalog.versions(api.id())).extracting(CatalogService.Version::label)
        .containsExactlyInAnyOrder("v3.5", "v4");
    assertThat(catalog.versions(api.id()).stream().filter(v -> v.label().equals("v3.5"))
        .findFirst().orElseThrow().upstreamUrl()).isEqualTo("https://example.test/v35");
  }

  @Test
  @Transactional
  void rejectsConflictingDuplicateDefinitionsBeforeAnyInsert() {
    String name = "Conflicting " + UUID.randomUUID();
    long apis = count("api_catalog"), legacy = count("API_M_SERVICE_UNITS");
    long audit = count("audit_events");
    assertThatThrownBy(() -> importer.importEntries(actor(), List.of(
        new CatalogImportService.Entry(name, "Same", "v4", "https://example.test/first", null),
        new CatalogImportService.Entry(" " + name.toUpperCase() + " ", "Same", "4", "https://example.test/second", null))))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("Conflicting entries");
    assertThat(count("api_catalog")).isEqualTo(apis);
    assertThat(count("API_M_SERVICE_UNITS")).isEqualTo(legacy);
    assertThat(count("audit_events")).isEqualTo(audit);
  }

  @Test
  void rollsBackEarlierInsertsWhenAnExistingAmbiguousNameFailsLaterInTheBatch() {
    String suffix = UUID.randomUUID().toString();
    var first = catalog.save(actor(), null, "Ambiguous " + suffix, "First", true);
    var second = catalog.save(actor(), null, "ambiguous " + suffix, "Second", true);
    String newName = "Must roll back " + suffix;
    long apis = count("api_catalog"), versions = count("api_versions");
    long legacy = count("API_M_SERVICE_UNITS"), audit = count("audit_events");
    try {
      assertThatThrownBy(() -> importer.importEntries(actor(), List.of(
          new CatalogImportService.Entry(newName, "First valid insertion", "v4", "https://example.test/api", null),
          new CatalogImportService.Entry(first.name(), "Ambiguous", "v3.5", "https://example.test/api", null))))
          .isInstanceOf(ApiException.class)
          .satisfies(error -> assertThat(((ApiException) error).code).isEqualTo("AMBIGUOUS_CATALOG_API"));
      assertThat(count("api_catalog")).isEqualTo(apis);
      assertThat(count("api_versions")).isEqualTo(versions);
      assertThat(count("API_M_SERVICE_UNITS")).isEqualTo(legacy);
      assertThat(count("audit_events")).isEqualTo(audit);
      assertThat(catalog.list()).extracting(CatalogService.Api::name).doesNotContain(newName);
    } finally {
      catalog.delete(actor(), first.id());
      catalog.delete(actor(), second.id());
    }
  }

  @Test
  @Transactional
  void validatesWholeBatchAndKeepsGatewayOriginEnforcement() throws Exception {
    var entries = new ArrayList<>(batch());
    entries.add(new CatalogImportService.Entry("Invalid", "Invalid URI", "v4",
        "https://user:password@example.test/api", null));
    long audit = count("audit_events");
    assertThatThrownBy(() -> importer.importEntries(actor(), entries)).isInstanceOf(ApiException.class);
    assertThat(count("audit_events")).isEqualTo(audit);
    assertThatThrownBy(() -> catalog.validateOrigin(batch().get(0).upstreamUrl()))
        .isInstanceOf(ApiException.class)
        .satisfies(error -> assertThat(((ApiException) error).code).isEqualTo("UPSTREAM_NOT_ALLOWED"));
    mvc.perform(post("/api/catalog/import").contentType("application/json")
            .content(json.writeValueAsBytes(batch())))
        .andExpect(status().isUnauthorized());
    mvc.perform(post("/api/catalog/import").with(admin()).contentType("application/json")
            .content(json.writeValueAsBytes(List.of(new CatalogImportService.Entry(
                "Bad version", "Invalid family", "v2", "https://example.test/api", null)))))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CATALOG_IMPORT"));
  }
}
