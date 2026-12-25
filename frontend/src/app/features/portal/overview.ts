import { Component, inject, signal } from "@angular/core";
import { HttpClient } from "@angular/common/http";
import { RouterLink } from "@angular/router";
import { firstValueFrom } from "rxjs";
import { AuthService } from "../../core/auth.service";
import { apiMessage, Foundation } from "../../core/models";
interface CatalogItem {
  id: string;
  name: string;
  description: string;
  version: string;
}
@Component({
  selector: "app-overview",
  standalone: true,
  imports: [RouterLink],
  template: ` <section class="page-heading">
      <div>
        <span class="eyebrow accent">YOUR WORKSPACE</span>
        <h1>Welcome, {{ auth.user()?.fullName }}</h1>
        <p>Manage access to your PowerConnect platform.</p>
      </div>
      <button class="secondary" (click)="load()" [disabled]="loading()">
        Refresh
      </button>
    </section>
    @if (error()) {
      <div class="alert alert-error" role="alert">{{ error() }}</div>
    }
    @if (loading()) {
      <div class="panel loading" role="status">Loading your workspace…</div>
    }
    @if (summary(); as s) {
      <section class="stat-grid" aria-label="Platform summary">
        <article class="stat-card">
          <span class="stat-label">Registered accounts</span
          ><strong>{{ s.accounts }}</strong
          ><small>Stored in the platform database</small>
        </article>
        <article class="stat-card">
          <span class="stat-label">Invited Admins</span
          ><strong>{{ s.pendingAccounts }}</strong
          ><small>Private password setup pending</small>
        </article>
        <article class="stat-card">
          <span class="stat-label">Available roles</span
          ><strong>{{ s.roles }}</strong
          ><small>Admin · Super Admin</small>
        </article>
        <article class="stat-card">
          <span class="stat-label">Recorded changes</span
          ><strong>{{ s.auditEvents }}</strong
          ><small>Identity and administrative events</small>
        </article>
      </section>
      <section class="overview-grid">
        <article class="panel">
          <div class="panel-heading">
            <h2>Workspace status</h2>
            <span class="badge active">Connected</span>
          </div>
          <div class="detail-row">
            <span>Backend service</span><strong>Available</strong>
          </div>
          <div class="detail-row">
            <span>Database</span><strong>{{ s.database }}</strong>
          </div>
          <div class="detail-row">
            <span>Account</span
            ><span class="badge active">{{ auth.user()?.status }}</span>
          </div>
          <div class="detail-row">
            <span>Email ownership</span><strong>Verified</strong>
          </div>
        </article>
        <article class="panel access-panel">
          <span class="eyebrow accent">ACCESS CONTROL</span>
          <h2>Right access.<br />Clear responsibility.</h2>
          <p>
            Super Admin provisions Admin accounts. Both roles manage APIs and
            versions. Backend permissions protect each operation.
          </p>
          @if (auth.admin()) {
            <a class="primary" routerLink="/accounts"
              >Manage Admins <span aria-hidden="true">→</span></a
            >
          } @else {
            <a class="primary" routerLink="/profile"
              >View my account <span aria-hidden="true">→</span></a
            >
          }
        </article>
      </section>
      <article class="panel">
        <div class="panel-heading">
          <div>
            <h2>Registered API versions</h2>
            <p class="muted">
              Manage service configuration from the API catalogue.
            </p>
          </div>
          <span class="badge neutral">{{ s.apis }} record(s)</span>
        </div>
        @for (item of catalog(); track item.id) {
          <div class="catalog-row">
            <span class="api-icon" aria-hidden="true">&lt;/&gt;</span>
            <div>
              <strong
                >{{ item.name }}
                <span class="badge neutral">{{ item.version }}</span></strong
              >
              <p class="muted">{{ item.description }}</p>
            </div>
          </div>
        }
        @if (!catalog().length) {
          <p class="empty-text">No catalogue records are configured.</p>
        }
      </article>
    }`,
})
export class Overview {
  readonly auth = inject(AuthService);
  private readonly http = inject(HttpClient);
  readonly summary = signal<Foundation | null>(null);
  readonly catalog = signal<CatalogItem[]>([]);
  readonly loading = signal(false);
  readonly error = signal("");
  constructor() {
    void this.load();
  }
  async load(): Promise<void> {
    if (this.loading()) return;
    this.loading.set(true);
    this.error.set("");
    try {
      const [summary, catalog] = await Promise.all([
        firstValueFrom(this.http.get<Foundation>("/api/foundation/summary")),
        firstValueFrom(this.http.get<CatalogItem[]>("/api/foundation/catalog")),
      ]);
      this.summary.set(summary);
      this.catalog.set(catalog);
    } catch (error) {
      this.error.set(apiMessage(error));
      this.summary.set(null);
    } finally {
      this.loading.set(false);
    }
  }
}
