import { Component, DestroyRef, inject, signal } from "@angular/core";
import {
  ActivatedRoute,
  NavigationEnd,
  Router,
  RouterLink,
  RouterLinkActive,
  RouterOutlet,
} from "@angular/router";
import { filter } from "rxjs";
import { takeUntilDestroyed } from "@angular/core/rxjs-interop";
import { AuthService } from "../../core/auth.service";
import { ThemeService } from "../../core/theme.service";
import { apiMessage } from "../../core/models";
@Component({
  selector: "app-shell",
  standalone: true,
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  template: ` <div class="portal-layout">
    <aside class="sidebar">
      <a class="sidebar-brand" routerLink="/overview"
        ><img
          src="/images/logo_hps_white.png"
          alt="HPS"
          width="62"
          height="62"
        />
        <div>PowerConnect<small>API MANAGEMENT</small></div></a
      >
      <span class="nav-label">WORKSPACE</span>
      <nav aria-label="Main navigation">
        <a routerLink="/overview" routerLinkActive="selected"
          ><svg viewBox="0 0 24 24" aria-hidden="true">
            <rect x="3" y="3" width="7" height="7" rx="1" />
            <rect x="14" y="3" width="7" height="7" rx="1" />
            <rect x="3" y="14" width="7" height="7" rx="1" />
            <rect x="14" y="14" width="7" height="7" rx="1" /></svg
          >Overview</a
        >
        @if (auth.admin()) {
          <a routerLink="/accounts" routerLinkActive="selected"
            ><svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="9" cy="8" r="3" />
              <path
                d="M3 21v-3a6 6 0 0 1 12 0v3M16 5a3 3 0 0 1 0 6M21 21v-3a6 6 0 0 0-3-5"
              /></svg
            >Accounts</a
          >
        }
        <a routerLink="/catalog" routerLinkActive="selected">API catalogue</a>
        <a routerLink="/events" routerLinkActive="selected">Gateway events</a>
        <a routerLink="/profile" routerLinkActive="selected"
          ><svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="8" r="4" />
            <path d="M4 22v-3a8 8 0 0 1 16 0v3" /></svg
          >My account</a
        >
      </nav>
      <div class="sidebar-bottom">
        <div class="workspace-name">
          <span class="status-dot"></span> PowerConnect workspace
        </div>
        <small>Account administration</small>
      </div>
    </aside>
    <div class="portal-main">
      <header class="topbar">
        <div>
          <span class="breadcrumb">Workspace / {{ title() }}</span
          ><strong>{{ title() }}</strong>
        </div>
        <div class="topbar-actions">
          <button
            class="secondary compact"
            type="button"
            (click)="theme.toggle()"
          >
            {{ theme.dark() ? "Light mode" : "Dark mode" }}</button
          ><a class="user-pill" routerLink="/profile"
            ><span class="avatar">{{ auth.user()?.fullName?.charAt(0) }}</span
            ><span
              >{{ auth.user()?.fullName
              }}<small>{{ auth.user()?.role }}</small></span
            ></a
          ><button
            type="button"
            class="secondary compact"
            (click)="logout()"
            [disabled]="busy()"
          >
            Sign out
          </button>
        </div>
      </header>
      <main class="content">
        @if (error()) {
          <p class="alert alert-error" role="alert">{{ error() }}</p>
        }
        <router-outlet />
      </main>
    </div>
  </div>`,
})
export class Shell {
  readonly auth = inject(AuthService);
  readonly theme = inject(ThemeService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  readonly title = signal("Overview");
  readonly busy = signal(false);
  readonly error = signal("");
  constructor() {
    this.updateTitle();
    this.router.events
      .pipe(
        filter((e) => e instanceof NavigationEnd),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe(() => this.updateTitle());
  }
  private updateTitle(): void {
    let current = this.route.snapshot;
    while (current.firstChild) current = current.firstChild;
    this.title.set(current.data["title"] ?? "Overview");
  }
  async logout(): Promise<void> {
    this.busy.set(true);
    try {
      await this.auth.logout();
    } catch (e) {
      this.error.set(apiMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
