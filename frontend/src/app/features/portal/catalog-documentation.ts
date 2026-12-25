import { DOCUMENT, isPlatformBrowser } from "@angular/common";
import { Component, computed, inject, input, PLATFORM_ID } from "@angular/core";
import { ApiVersion } from "../../core/catalog.service";

type JsonObject = Record<string, unknown>;
interface MediaDefinition {
  type: string;
  schema: string;
  examples: { name: string; value: string }[];
}
interface ParameterDefinition {
  name: string;
  location: string;
  required: boolean;
  description: string;
  schema: string;
}
interface OperationDefinition {
  key: string;
  method: string;
  path: string;
  summary: string;
  description: string;
  tags: string[];
  deprecated: boolean;
  parameters: ParameterDefinition[];
  request: {
    description: string;
    required: boolean;
    media: MediaDefinition[];
  } | null;
  responses: {
    status: string;
    description: string;
    media: MediaDefinition[];
  }[];
}
interface Documentation {
  state: "ready" | "empty" | "invalid";
  title: string;
  label: string;
  description: string;
  format: string;
  externalUrl: string;
  externalLabel: string;
  operations: OperationDefinition[];
}

function object(value: unknown): JsonObject {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as JsonObject)
    : {};
}

function string(value: unknown): string {
  return typeof value === "string" ? value : "";
}

function json(value: unknown): string {
  return value === undefined ? "" : JSON.stringify(value, null, 2);
}

function safeExternalUrl(value: unknown): string {
  try {
    const url = new URL(string(value));
    return ["https:", "http:"].includes(url.protocol) ? url.href : "";
  } catch {
    return "";
  }
}

/** Resolve local JSON pointers only; remote documents are never fetched. */
function resolve(value: unknown, root: JsonObject): JsonObject {
  let result = object(value);
  const visited = new Set<string>();
  while (typeof result["$ref"] === "string") {
    const ref = result["$ref"];
    if (!ref.startsWith("#/") || visited.has(ref)) return result;
    visited.add(ref);
    let target: unknown = root;
    for (const part of ref.slice(2).split("/")) {
      const key = part.replace(/~1/g, "/").replace(/~0/g, "~");
      const parent = object(target);
      if (!Object.prototype.hasOwnProperty.call(parent, key)) return result;
      target = parent[key];
    }
    const resolved = object(target);
    if (!Object.keys(resolved).length) return result;
    result = { ...result, ...resolved };
    if (!Object.prototype.hasOwnProperty.call(resolved, "$ref"))
      delete result["$ref"];
  }
  return result;
}

function mediaDefinitions(
  content: unknown,
  root: JsonObject,
): MediaDefinition[] {
  return Object.entries(object(content)).map(([type, value]) => {
    const media = object(value);
    const examples: MediaDefinition["examples"] = [];
    if (media["example"] !== undefined)
      examples.push({ name: "Example", value: json(media["example"]) });
    for (const [name, rawExample] of Object.entries(
      object(media["examples"]),
    )) {
      const example = resolve(rawExample, root);
      examples.push({ name, value: json(example["value"] ?? example) });
    }
    const schema = resolve(media["schema"], root);
    if (!examples.length && schema["example"] !== undefined) {
      examples.push({ name: "Example", value: json(schema["example"]) });
    }
    return {
      type,
      schema: Object.keys(schema).length ? json(schema) : "",
      examples,
    };
  });
}

function parseDocumentation(
  raw: string | undefined,
  fallback: string,
): Documentation {
  const result: Documentation = {
    state: "empty",
    title: "API documentation",
    label: fallback,
    description: "",
    format: "",
    externalUrl: "",
    externalLabel: "External documentation",
    operations: [],
  };
  if (!raw?.trim()) return result;
  try {
    const root = object(JSON.parse(raw));
    if (
      !string(root["openapi"]).startsWith("3.") &&
      root["swagger"] !== "2.0"
    ) {
      return { ...result, state: "invalid" };
    }
    const info = object(root["info"]);
    const external = object(root["externalDocs"]);
    result.state = "ready";
    result.title = string(info["title"]) || result.title;
    result.label = string(info["version"]) || fallback;
    result.description = string(info["description"]);
    result.format = string(root["openapi"])
      ? `OpenAPI ${string(root["openapi"])}`
      : "Swagger 2.0";
    result.externalUrl = safeExternalUrl(external["url"]);
    result.externalLabel =
      string(external["description"]) || result.externalLabel;
    for (const [path, rawPath] of Object.entries(object(root["paths"]))) {
      const pathItem = resolve(rawPath, root);
      for (const method of [
        "get",
        "post",
        "put",
        "patch",
        "delete",
        "options",
        "head",
        "trace",
      ]) {
        if (!Object.prototype.hasOwnProperty.call(pathItem, method)) continue;
        const operation = object(pathItem[method]);
        const parameters = new Map<string, ParameterDefinition>();
        const bodyParameters: JsonObject[] = [];
        for (const rawParameters of [
          pathItem["parameters"],
          operation["parameters"],
        ]) {
          for (const rawParameter of Array.isArray(rawParameters)
            ? rawParameters
            : []) {
            const parameter = resolve(rawParameter, root);
            if (parameter["in"] === "body") {
              bodyParameters.push(parameter);
              continue;
            }
            const name =
              string(parameter["name"]) ||
              string(parameter["$ref"]) ||
              "Parameter";
            const location = string(parameter["in"]);
            const schema = resolve(parameter["schema"], root);
            const schemaValue = Object.keys(schema).length
              ? schema
              : parameter["type"]
                ? {
                    type: parameter["type"],
                    ...(parameter["enum"] ? { enum: parameter["enum"] } : {}),
                  }
                : object(parameter["content"]);
            parameters.set(`${location}:${name}`, {
              name,
              location,
              required: parameter["required"] === true || location === "path",
              description: string(parameter["description"]),
              schema: Object.keys(schemaValue).length ? json(schemaValue) : "",
            });
          }
        }
        const requestBody = resolve(operation["requestBody"], root);
        const legacyBody = bodyParameters.at(-1);
        const request = Object.keys(requestBody).length
          ? {
              description: string(requestBody["description"]),
              required: requestBody["required"] === true,
              media: mediaDefinitions(requestBody["content"], root),
            }
          : legacyBody
            ? {
                description: string(legacyBody["description"]),
                required: legacyBody["required"] === true,
                media: mediaDefinitions(
                  { "Request body": { schema: legacyBody["schema"] } },
                  root,
                ),
              }
            : null;
        result.operations.push({
          key: `${method}:${path}`,
          method: method.toUpperCase(),
          path,
          summary:
            string(operation["summary"]) ||
            string(operation["operationId"]) ||
            `${method.toUpperCase()} ${path}`,
          description: string(operation["description"]),
          tags: Array.isArray(operation["tags"])
            ? operation["tags"].filter(
                (tag): tag is string => typeof tag === "string",
              )
            : [],
          deprecated: operation["deprecated"] === true,
          parameters: [...parameters.values()],
          request,
          responses: Object.entries(object(operation["responses"])).map(
            ([status, rawResponse]) => {
              const response = resolve(rawResponse, root);
              return {
                status,
                description: string(response["description"]),
                media: response["content"]
                  ? mediaDefinitions(response["content"], root)
                  : response["schema"]
                    ? mediaDefinitions(
                        {
                          "Response body": {
                            schema: response["schema"],
                            examples: response["examples"],
                          },
                        },
                        root,
                      )
                    : [],
              };
            },
          ),
        });
      }
    }
    return result;
  } catch {
    return { ...result, state: "invalid" };
  }
}

@Component({
  selector: "app-catalog-documentation",
  standalone: true,
  templateUrl: "./catalog-documentation.html",
  styleUrl: "./catalog-documentation.scss",
  host: { class: "catalog-documentation" },
})
export class CatalogDocumentation {
  readonly version = input.required<ApiVersion>();
  readonly documentation = computed(() =>
    parseDocumentation(this.version().openapiDocument, this.version().label),
  );
  private readonly document = inject(DOCUMENT);
  private readonly platformId = inject(PLATFORM_ID);

  download(): void {
    const raw = this.version().openapiDocument;
    if (!raw || !isPlatformBrowser(this.platformId)) return;
    const url = URL.createObjectURL(
      new Blob([raw], { type: "application/json" }),
    );
    const anchor = this.document.createElement("a");
    anchor.href = url;
    anchor.download = `openapi-${this.version().label.replace(/[^a-zA-Z0-9._-]/g, "_") || "version"}.json`;
    this.document.body.append(anchor);
    anchor.click();
    anchor.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}
