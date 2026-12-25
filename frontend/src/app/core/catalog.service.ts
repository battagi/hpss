import { Injectable, inject } from "@angular/core";
import { HttpClient } from "@angular/common/http";
import { firstValueFrom } from "rxjs";
export interface ManagedApi {
  id: string;
  name: string;
  description: string;
  enabled: boolean;
}
export interface ApiVersion {
  id: string;
  apiId: string;
  label: string;
  upstreamUrl: string;
  enabled: boolean;
  timeoutMs: number;
  openapiDocument?: string;
}
export interface CatalogVersionSummary {
  id: string;
  version: string;
}
@Injectable({ providedIn: "root" })
export class CatalogService {
  readonly http = inject(HttpClient);
  list() {
    return firstValueFrom(this.http.get<ManagedApi[]>("/api/catalog"));
  }
  catalogVersions() {
    return firstValueFrom(
      this.http.get<CatalogVersionSummary[]>("/api/foundation/catalog"),
    );
  }
  versions(id: string) {
    return firstValueFrom(
      this.http.get<ApiVersion[]>(`/api/catalog/${id}/versions`),
    );
  }
}
