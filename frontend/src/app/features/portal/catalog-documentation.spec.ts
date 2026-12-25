import { ComponentFixture, TestBed } from "@angular/core/testing";
import { ApiVersion } from "../../core/catalog.service";
import { CatalogDocumentation } from "./catalog-documentation";

describe("Catalogue OpenAPI documentation", () => {
  let fixture: ComponentFixture<CatalogDocumentation>;
  const version: ApiVersion = {
    id: "service-version",
    apiId: "service",
    label: "v3.5",
    enabled: true,
    upstreamUrl: "http://localhost:9099/service",
    timeoutMs: 5000,
  };
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CatalogDocumentation],
    }).compileComponents();
    fixture = TestBed.createComponent(CatalogDocumentation);
  });
  function display(document: unknown, raw = false) {
    fixture.componentRef.setInput("version", {
      ...version,
      openapiDocument: raw ? document : JSON.stringify(document),
    });
    fixture.detectChanges();
    return fixture.componentInstance.documentation();
  }

  it("distinguishes missing documentation from malformed or unsupported documents", () => {
    expect(display(undefined, true).state).toBe("empty");
    expect(fixture.nativeElement.textContent).toContain(
      "No OpenAPI document yet",
    );
    expect(display("{broken json", true).state).toBe("invalid");
    expect(fixture.nativeElement.textContent).toContain(
      "Documentation could not be displayed",
    );
    expect(display({ arbitrary: true }).state).toBe("invalid");
  });

  it("renders operation parameters, local schema references, request examples and responses", () => {
    const docs = display({
      openapi: "3.0.3",
      info: { title: "Corporate API", version: "3.5.5" },
      components: {
        parameters: {
          id: { name: "id", in: "path", schema: { type: "string" } },
        },
        schemas: {
          Corporate: {
            type: "object",
            properties: { name: { type: "string" } },
          },
        },
      },
      paths: {
        "/corporate/{id}": {
          parameters: [{ $ref: "#/components/parameters/id" }],
          post: {
            summary: "Update corporate",
            tags: ["Corporate"],
            requestBody: {
              required: true,
              content: {
                "application/json": {
                  schema: { $ref: "#/components/schemas/Corporate" },
                  example: { name: "Example company" },
                },
              },
            },
            responses: {
              "200": {
                description: "Updated corporate",
                content: {
                  "application/json": {
                    schema: { $ref: "#/components/schemas/Corporate" },
                  },
                },
              },
            },
          },
        },
      },
    });
    const operation = docs.operations[0];
    expect(docs.title).toBe("Corporate API");
    expect(operation.method).toBe("POST");
    expect(operation.parameters[0]).toMatchObject({
      name: "id",
      location: "path",
      required: true,
    });
    expect(operation.request!.media[0].schema).toContain('"properties"');
    expect(operation.request!.media[0].examples[0].value).toContain(
      "Example company",
    );
    expect(operation.responses[0]).toMatchObject({
      status: "200",
      description: "Updated corporate",
    });
    expect(fixture.nativeElement.textContent).toContain("Example company");
    expect(fixture.nativeElement.textContent).toContain("/corporate/{id}");
  });

  it("rejects script URLs and displays document text without executing HTML", () => {
    const base = {
      openapi: "3.0.3",
      info: { title: "<script>alert(1)</script>", version: "1" },
      paths: {},
    };
    expect(
      display({ ...base, externalDocs: { url: "javascript:alert(1)" } })
        .externalUrl,
    ).toBe("");
    expect(fixture.nativeElement.querySelector("a.external-link")).toBeNull();
    expect(fixture.nativeElement.querySelector("script")).toBeNull();
    display({ ...base, externalDocs: { url: "https://example.com/docs" } });
    const link = (
      fixture.nativeElement as HTMLElement
    ).querySelector<HTMLAnchorElement>("a.external-link")!;
    expect(link.href).toBe("https://example.com/docs");
    expect(link.rel).toContain("noopener");
  });
});
