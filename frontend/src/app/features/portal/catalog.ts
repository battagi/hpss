import {
  Component,
  ElementRef,
  computed,
  inject,
  signal,
  viewChild,
} from "@angular/core";
import { FormsModule } from "@angular/forms";
import { firstValueFrom } from "rxjs";
import {
  CatalogService,
  ManagedApi,
  ApiVersion,
  CatalogVersionSummary,
} from "../../core/catalog.service";
import { apiMessage } from "../../core/models";
import { CatalogDocumentation } from "./catalog-documentation";

@Component({
  standalone: true,
  imports: [FormsModule, CatalogDocumentation],
  templateUrl: "./catalog.html",
  styleUrl: "./catalog.scss",
})
export class Catalog {
  readonly store = inject(CatalogService);
  private readonly apiDialog =
    viewChild.required<ElementRef<HTMLDialogElement>>("apiDialog");
  private readonly versionDialog =
    viewChild.required<ElementRef<HTMLDialogElement>>("versionDialog");
  readonly apis = signal<ManagedApi[]>([]);
  readonly versions = signal<ApiVersion[]>([]);
  readonly catalogVersions = signal<CatalogVersionSummary[]>([]);
  readonly powercardVersion = signal("all");
  readonly search = signal("");
  readonly status = signal("all");
  readonly page = signal(1);
  readonly pageSize = 12;
  readonly loading = signal(true);
  readonly versionsLoading = signal(false);
  readonly error = signal("");
  readonly success = signal("");
  readonly busy = signal(false);
  readonly documentation = signal<ApiVersion | null>(null);
  readonly enabledCount = computed(
    () => this.apis().filter((api) => api.enabled).length,
  );
  readonly versionOptions = computed(() => {
    const labels = new Set([
      "v3.5",
      "v4",
      ...this.catalogVersions().map((item) =>
        this.normalizeVersion(item.version),
      ),
    ]);
    return [...labels].sort((a, b) =>
      a.localeCompare(b, undefined, { numeric: true }),
    );
  });
  readonly filteredApis = computed(() => {
    const version = this.powercardVersion();
    const query = this.search().trim().toLowerCase();
    const status = this.status();
    const ids = new Set(
      this.catalogVersions()
        .filter(
          (item) =>
            this.normalizeVersion(item.version) ===
            this.normalizeVersion(version),
        )
        .map((item) => item.id),
    );
    return this.apis().filter(
      (api) =>
        (version === "all" || ids.has(api.id)) &&
        (status === "all" || api.enabled === (status === "enabled")) &&
        (!query ||
          `${api.name} ${api.description}`.toLowerCase().includes(query)),
    );
  });
  readonly pageCount = computed(() =>
    Math.max(1, Math.ceil(this.filteredApis().length / this.pageSize)),
  );
  readonly currentPage = computed(() =>
    Math.min(this.page(), this.pageCount()),
  );
  readonly pageStart = computed(() => (this.currentPage() - 1) * this.pageSize);
  readonly pagedApis = computed(() =>
    this.filteredApis().slice(
      this.pageStart(),
      this.pageStart() + this.pageSize,
    ),
  );
  readonly rangeEnd = computed(
    () => this.pageStart() + this.pagedApis().length,
  );
  selected: ManagedApi | null = null;
  private selectionRequest = 0;
  apiId = "";
  name = "";
  description = "";
  enabled = true;
  versionId = "";
  label = "v1";
  upstreamUrl = "http://localhost:9099/echo";
  versionEnabled = true;
  timeoutMs = 5000;
  spec = "";

  constructor() {
    void this.load();
  }

  private normalizeVersion(value: string) {
    return "v" + value.trim().toLowerCase().replace(/^v/, "");
  }

  versionLabels(api: ManagedApi) {
    return [
      ...new Set(
        this.catalogVersions()
          .filter((item) => item.id === api.id)
          .map((item) => item.version.trim()),
      ),
    ];
  }

  setFilter(filter: "search" | "version" | "status", value: string) {
    if (filter === "search") this.search.set(value);
    if (filter === "version") this.powercardVersion.set(value);
    if (filter === "status") this.status.set(value);
    this.page.set(1);
  }

  resetFilters() {
    this.search.set("");
    this.powercardVersion.set("all");
    this.status.set("all");
    this.page.set(1);
  }

  async load(): Promise<boolean> {
    this.loading.set(true);
    this.error.set("");
    try {
      const [apis, summaries] = await Promise.all([
        this.store.list(),
        this.store.catalogVersions(),
      ]);
      this.apis.set(apis);
      this.catalogVersions.set(summaries);
      if (this.selected) {
        const id = this.selected.id;
        const request = this.selectionRequest;
        this.selected = apis.find((api) => api.id === id) ?? null;
        const versions = this.selected ? await this.store.versions(id) : [];
        if (request !== this.selectionRequest) return true;
        this.versions.set(versions);
        const document = this.documentation();
        if (document)
          this.documentation.set(
            this.versions().find((version) => version.id === document.id) ??
              null,
          );
      }
      return true;
    } catch (e) {
      this.error.set(apiMessage(e));
      return false;
    } finally {
      this.loading.set(false);
    }
  }

  async select(api: ManagedApi) {
    const request = ++this.selectionRequest;
    this.selected = api;
    this.documentation.set(null);
    this.versions.set([]);
    this.versionsLoading.set(true);
    this.error.set("");
    this.success.set("");
    try {
      const versions = await this.store.versions(api.id);
      if (request === this.selectionRequest) this.versions.set(versions);
    } catch (e) {
      if (request === this.selectionRequest) this.error.set(apiMessage(e));
    } finally {
      if (request === this.selectionRequest) this.versionsLoading.set(false);
    }
  }

  backToCatalog() {
    ++this.selectionRequest;
    this.selected = null;
    this.documentation.set(null);
    this.versions.set([]);
    this.versionsLoading.set(false);
    this.error.set("");
    this.success.set("");
  }

  register() {
    this.clear();
    this.error.set("");
    this.apiDialog().nativeElement.showModal();
  }

  edit(api: ManagedApi) {
    this.error.set("");
    this.apiId = api.id;
    this.name = api.name;
    this.description = api.description;
    this.enabled = api.enabled;
    this.apiDialog().nativeElement.showModal();
  }

  clear() {
    this.apiId = "";
    this.name = "";
    this.description = "";
    this.enabled = true;
  }

  addVersion() {
    this.clearVersion();
    this.error.set("");
    this.versionDialog().nativeElement.showModal();
  }

  editVersion(version: ApiVersion) {
    this.error.set("");
    this.versionId = version.id;
    this.label = version.label;
    this.upstreamUrl = version.upstreamUrl;
    this.versionEnabled = version.enabled;
    this.timeoutMs = version.timeoutMs;
    this.spec = version.openapiDocument ?? "";
    this.versionDialog().nativeElement.showModal();
  }

  clearVersion() {
    this.versionId = "";
    this.label = "v1";
    this.upstreamUrl = "http://localhost:9099/echo";
    this.versionEnabled = true;
    this.timeoutMs = 5000;
    this.spec = "";
  }

  async save() {
    const saved = await this.run(async () => {
      const body = {
        name: this.name,
        description: this.description,
        enabled: this.enabled,
      };
      await firstValueFrom(
        this.apiId
          ? this.store.http.put("/api/catalog/" + this.apiId, body)
          : this.store.http.post("/api/catalog", body),
      );
    });
    if (saved) {
      this.apiDialog().nativeElement.close();
      this.clear();
    }
  }

  async saveVersion() {
    if (!this.selected) return;
    const saved = await this.run(async () => {
      const url = `/api/catalog/${this.selected!.id}/versions`;
      const body = {
        label: this.label,
        upstreamUrl: this.upstreamUrl,
        enabled: this.versionEnabled,
        timeoutMs: this.timeoutMs,
        openapiDocument: this.spec || null,
      };
      await firstValueFrom(
        this.versionId
          ? this.store.http.put(url + "/" + this.versionId, body)
          : this.store.http.post(url, body),
      );
    });
    if (saved) {
      this.versionDialog().nativeElement.close();
      this.clearVersion();
    }
  }

  async remove(api: ManagedApi) {
    if (!confirm("Delete unused API " + api.name + "?")) return;
    await this.run(async () => {
      await firstValueFrom(this.store.http.delete("/api/catalog/" + api.id));
      if (this.selected?.id === api.id) this.backToCatalog();
    });
  }

  async removeVersion(version: ApiVersion) {
    if (!confirm("Delete unused version " + version.label + "?")) return;
    await this.run(async () => {
      await firstValueFrom(
        this.store.http.delete(
          `/api/catalog/${version.apiId}/versions/${version.id}`,
        ),
      );
    });
  }

  async run(work: () => Promise<void>): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.error.set("");
    this.success.set("");
    try {
      await work();
      const loaded = await this.load();
      if (loaded) this.success.set("Configuration saved.");
      // A successful write must close the editor even if the refresh fails.
      // Otherwise retrying a create could submit the same service twice.
      return true;
    } catch (e) {
      this.error.set(apiMessage(e));
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}
