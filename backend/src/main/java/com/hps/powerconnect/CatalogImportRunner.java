package com.hps.powerconnect;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

@Component
@Order(1)
public class CatalogImportRunner implements ApplicationRunner {
  private static final Logger log = LoggerFactory.getLogger(CatalogImportRunner.class);
  private final CatalogImportService importer;
  private final ObjectMapper json;
  private final ResourceLoader resources;
  private final String location;

  CatalogImportRunner(
      CatalogImportService importer,
      ObjectMapper json,
      ResourceLoader resources,
      @Value("${apim.catalog.import-resource:classpath:catalogue/hps-batch-07.json}") String location) {
    this.importer = importer;
    this.json = json;
    this.resources = resources;
    this.location = location;
  }

  @Override
  public void run(ApplicationArguments args) throws Exception {
    if (location.isBlank()) return;
    try (var input = resources.getResource(location).getInputStream()) {
      List<CatalogImportService.Entry> entries =
          json.readValue(input, new TypeReference<List<CatalogImportService.Entry>>() {});
      var result = importer.importEntries(null, entries);
      log.info(
          "Catalogue import processed {} entries: {} APIs and {} versions created; {} existing entries retained",
          result.processed(), result.apisCreated(), result.versionsCreated(), result.skipped());
    }
  }
}
