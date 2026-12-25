import { ComponentFixture, TestBed } from "@angular/core/testing";
import { of, throwError } from "rxjs";
import {
  ApiVersion,
  CatalogService,
  CatalogVersionSummary,
  ManagedApi,
} from "../../core/catalog.service";
import { Catalog } from "./catalog";

describe("API catalogue browser", () => {
  let fixture: ComponentFixture<Catalog>;
  let apis: ManagedApi[];
  let summaries: CatalogVersionSummary[];
  let store: {
    list: ReturnType<typeof vi.fn>;
    catalogVersions: ReturnType<typeof vi.fn>;
    versions: ReturnType<typeof vi.fn>;
    http: {
      post: ReturnType<typeof vi.fn>;
      put: ReturnType<typeof vi.fn>;
      delete: ReturnType<typeof vi.fn>;
    };
  };

  // jsdom does not implement the native dialog lifecycle.
  beforeAll(() => {
    Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
      configurable: true,
      value: function (this: HTMLDialogElement) {
        this.setAttribute("open", "");
      },
    });
    Object.defineProperty(HTMLDialogElement.prototype, "close", {
      configurable: true,
      value: function (this: HTMLDialogElement) {
        this.removeAttribute("open");
      },
    });
  });

  afterAll(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });

  beforeEach(async () => {
    apis = Array.from({ length: 39 }, (_, index) => ({
      id: `api-${index}`,
      name: `Imported API ${index + 1}`,
      description: "Imported service",
      enabled: true,
    }));
    summaries = apis.map((api) => ({ id: api.id, version: "v3.5" }));
    store = {
      list: vi.fn().mockResolvedValue(apis),
      catalogVersions: vi.fn().mockResolvedValue(summaries),
      versions: vi.fn().mockResolvedValue([]),
      http: {
        post: vi.fn().mockReturnValue(of({})),
        put: vi.fn().mockReturnValue(of({})),
        delete: vi.fn().mockReturnValue(of(null)),
      },
    };
    await TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [{ provide: CatalogService, useValue: store }],
    }).compileComponents();
    fixture = TestBed.createComponent(Catalog);
    await vi.waitFor(() =>
      expect(fixture.componentInstance.loading()).toBe(false),
    );
    await render();
  });

  afterEach(() => vi.restoreAllMocks());

  const root = (): HTMLElement => fixture.nativeElement;
  const component = () => fixture.componentInstance;
  async function render() {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }
  function names() {
    return [
      ...root().querySelectorAll<HTMLElement>(
        '.service-grid[aria-label="API catalogue"] .service-name',
      ),
    ].map((element) => element.textContent!.trim());
  }
  async function choose(selector: string, value: string) {
    const control = root().querySelector<HTMLInputElement | HTMLSelectElement>(
      selector,
    )!;
    control.value = value;
    control.dispatchEvent(
      new Event(control.tagName === "SELECT" ? "change" : "input"),
    );
    await render();
  }
  async function click(selector: string) {
    root().querySelector<HTMLButtonElement>(selector)!.click();
    await vi.waitFor(() => {
      expect(component().loading()).toBe(false);
      expect(component().versionsLoading()).toBe(false);
    });
    await render();
  }
  function version(api = apis[0]): ApiVersion {
    return {
      id: `version-${api.id}`,
      apiId: api.id,
      label: "v3.5",
      upstreamUrl: "http://localhost:9099/service",
      enabled: true,
      timeoutMs: 5000,
    };
  }

  it("paginates all 39 imported APIs and filters v3.5 and an empty v4 result", async () => {
    expect(names()).toHaveLength(12);
    const allNames = [...names()];
    for (let page = 2; page <= 4; page++) {
      await click('button[aria-label="Next page"]');
      allNames.push(...names());
    }
    expect(allNames).toEqual(apis.map((api) => api.name));
    expect(
      root().querySelector<HTMLButtonElement>('button[aria-label="Next page"]')!
        .disabled,
    ).toBe(true);
    await choose("#powercard-version", "v3.5");
    expect(component().filteredApis()).toHaveLength(39);
    expect(names()[0]).toBe(apis[0].name);
    await choose("#powercard-version", "v4");
    expect(names()).toHaveLength(0);
    expect(root().textContent).toContain("No matching web services");
    await choose("#powercard-version", "all");
    expect(component().filteredApis()).toHaveLength(39);
  });

  it("normalizes version labels without duplicate APIs or confusing endpoint revisions with PowerCARD families", async () => {
    const v4 = {
      id: "future-v4",
      name: "Future v4 API",
      description: "",
      enabled: true,
    };
    const sandbox = {
      id: "sandbox",
      name: "Sandbox Echo",
      description: "",
      enabled: true,
    };
    apis[0].name = "SearchTransactions /V4";
    store.list.mockResolvedValue([...apis, v4, sandbox]);
    store.catalogVersions.mockResolvedValue([
      ...summaries,
      { id: apis[0].id, version: " V3.5 " },
      { id: apis[1].id, version: "v4" },
      { id: v4.id, version: "4" },
      { id: sandbox.id, version: "v1" },
    ]);
    await component().load();
    await choose("#powercard-version", "v3.5");
    expect(component().filteredApis()).toHaveLength(39);
    expect(names()).toContain("SearchTransactions /V4");
    await choose("#powercard-version", "v4");
    expect(names()).toEqual([apis[1].name, v4.name]);
    await choose("#powercard-version", "v1");
    expect(names()).toEqual([sandbox.name]);
  });

  it("combines description search, version and status and resets pagination on filter changes", async () => {
    apis[0].description = "Corporate account lookup";
    apis[1].description = "Corporate account update";
    apis[1].enabled = false;
    await click('button[aria-label="Next page"]');
    await choose("#catalog-search", "  CORPORATE  ");
    expect(names()).toEqual([apis[0].name, apis[1].name]);
    expect(root().textContent).toContain("Page 1 of 1");
    await choose("#powercard-version", "v3.5");
    await choose("#catalog-status", "disabled");
    expect(names()).toEqual([apis[1].name]);
    await choose("#powercard-version", "v4");
    expect(names()).toHaveLength(0);
    await click(".catalog-empty button");
    expect(names()).toHaveLength(12);
    expect(component().search()).toBe("");
    expect(component().status()).toBe("all");
    expect(component().powercardVersion()).toBe("all");
  });

  it("opens service versions and documentation and returns to the previous filtered page", async () => {
    const documented = {
      ...version(apis[12]),
      openapiDocument: JSON.stringify({
        openapi: "3.0.3",
        info: { title: "Corporate lookup", version: "3.5.5" },
        paths: {
          "/corporate": {
            post: {
              summary: "Find a corporate",
              responses: { "200": { description: "Found" } },
            },
          },
        },
      }),
    };
    store.versions.mockResolvedValue([documented]);
    await choose("#powercard-version", "v3.5");
    await click('button[aria-label="Next page"]');
    const previousNames = names();
    await click(".service-card .service-open");
    expect(store.versions).toHaveBeenCalledWith(apis[12].id);
    expect(
      root().querySelectorAll(
        '.service-grid[aria-label="API versions"] .version-card',
      ),
    ).toHaveLength(1);
    await click(".version-card .service-open");
    expect(
      root().querySelector("app-catalog-documentation")?.textContent,
    ).toContain("Corporate lookup");
    expect(
      root().querySelector("app-catalog-documentation")?.textContent,
    ).toContain("/corporate");
    await click(".detail-heading button");
    expect(root().querySelector("app-catalog-documentation")).toBeNull();
    await click(".catalog-breadcrumb button");
    expect(names()).toEqual(previousNames);
    expect(component().powercardVersion()).toBe("v3.5");
  });

  it("refreshes selected versions and PowerCARD filter membership after an edit", async () => {
    const original = version();
    store.versions.mockResolvedValue([original]);
    await choose("#powercard-version", "v3.5");
    await click(".service-card .service-open");
    component().editVersion(original);
    component().label = "v4";
    store.catalogVersions.mockResolvedValue([
      { id: apis[0].id, version: "v4" },
      ...summaries.slice(1),
    ]);
    store.versions.mockResolvedValue([{ ...original, label: "v4" }]);
    await component().saveVersion();
    await render();
    expect(
      root().querySelector<HTMLDialogElement>(".version-dialog")!.open,
    ).toBe(false);
    expect(component().versions()[0].label).toBe("v4");
    component().backToCatalog();
    await render();
    expect(component().filteredApis()).toHaveLength(38);
    expect(names()).not.toContain(apis[0].name);
    await choose("#powercard-version", "v4");
    expect(names()).toEqual([apis[0].name]);
  });

  it("keeps an API under All after its last version is deleted", async () => {
    const original = version();
    vi.spyOn(window, "confirm").mockReturnValue(true);
    store.versions.mockResolvedValue([original]);
    await choose("#powercard-version", "v3.5");
    await component().select(apis[0]);
    store.catalogVersions.mockResolvedValue(summaries.slice(1));
    store.versions.mockResolvedValue([]);
    await component().removeVersion(original);
    expect(store.http.delete).toHaveBeenCalledWith(
      `/api/catalog/${original.apiId}/versions/${original.id}`,
    );
    expect(component().versions()).toEqual([]);
    component().backToCatalog();
    await render();
    expect(component().filteredApis()).toHaveLength(38);
    await choose("#powercard-version", "all");
    expect(component().filteredApis()).toHaveLength(39);
    expect(names()).toContain(apis[0].name);
  });

  it("ignores stale version responses after another selection or returning to the catalogue", async () => {
    let resolveFirst!: (value: ApiVersion[]) => void;
    store.versions.mockReturnValueOnce(
      new Promise<ApiVersion[]>((resolve) => {
        resolveFirst = resolve;
      }),
    );
    const firstSelection = component().select(apis[0]);
    const latest = version(apis[1]);
    store.versions.mockResolvedValue([latest]);
    await component().select(apis[1]);
    resolveFirst([version(apis[0])]);
    await firstSelection;
    expect(component().selected!.id).toBe(apis[1].id);
    expect(component().versions()).toEqual([latest]);
    let resolveLast!: (value: ApiVersion[]) => void;
    store.versions.mockReturnValueOnce(
      new Promise<ApiVersion[]>((resolve) => {
        resolveLast = resolve;
      }),
    );
    const pending = component().select(apis[2]);
    component().backToCatalog();
    resolveLast([version(apis[2])]);
    await pending;
    await render();
    expect(component().selected).toBeNull();
    expect(component().versions()).toEqual([]);
    expect(names()).toHaveLength(12);
  });

  it("shows a catalogue load failure and recovers using refresh", async () => {
    store.list.mockRejectedValueOnce({ status: 0 });
    await component().load();
    await render();
    expect(root().querySelector('[role="alert"]')!.textContent).toContain(
      "Cannot reach the backend",
    );
    expect(component().loading()).toBe(false);
    await click('button[aria-label="Refresh catalogue"]');
    expect(root().querySelector('[role="alert"]')).toBeNull();
    expect(names()).toHaveLength(12);
  });

  it("preserves failed edits in an open dialog and closes after a successful retry", async () => {
    component().edit(apis[0]);
    component().name = "Renamed service";
    store.http.put.mockReturnValueOnce(
      throwError(() => ({
        error: { message: "Service name already exists." },
      })),
    );
    await component().save();
    await render();
    const dialog = root().querySelector<HTMLDialogElement>(".catalog-dialog")!;
    expect(dialog.open).toBe(true);
    expect(dialog.textContent).toContain("Service name already exists.");
    expect(component().name).toBe("Renamed service");
    expect(component().busy()).toBe(false);
    store.list.mockResolvedValue([
      { ...apis[0], name: "Renamed service" },
      ...apis.slice(1),
    ]);
    await component().save();
    await render();
    expect(dialog.open).toBe(false);
    expect(names()[0]).toBe("Renamed service");
    expect(component().success()).toBe("Configuration saved.");
  });

  it("closes a successful create if refreshing fails and never replays the mutation", async () => {
    component().register();
    component().name = "New service";
    store.list.mockRejectedValueOnce({ status: 0 });
    await component().save();
    await render();
    expect(
      root().querySelector<HTMLDialogElement>(".catalog-dialog")!.open,
    ).toBe(false);
    expect(root().querySelector('[role="alert"]')!.textContent).toContain(
      "Cannot reach the backend",
    );
    expect(store.http.post).toHaveBeenCalledTimes(1);
    await click('button[aria-label="Refresh catalogue"]');
    expect(store.http.post).toHaveBeenCalledTimes(1);
    expect(root().querySelector('[role="alert"]')).toBeNull();
  });
});
