import { Component, inject } from "@angular/core";
import { RouterOutlet } from "@angular/router";
import { ThemeService } from "../../core/theme.service";
@Component({
  selector: "app-auth-layout",
  standalone: true,
  imports: [RouterOutlet],
  template: ` <div class="auth-layout">
    <aside class="auth-brand">
      <div class="brand-grid" aria-hidden="true"></div>
      <img
        class="auth-logo"
        src="/images/logo_hps_white.png"
        alt="HPS"
        width="140"
        height="140"
      />
      <div class="brand-copy">
        <span class="eyebrow">POWERCONNECT</span>
        <h1>One place.<br />Your API platform.</h1>
        <p>
          A secure workspace for the people who manage, operate and build with
          your APIs.
        </p>
        <div class="brand-feature">
          <span aria-hidden="true">01</span>
          <div>
            <strong>Controlled access</strong
            ><small>Private invitations from your Super Admin</small>
          </div>
        </div>
        <div class="brand-feature">
          <span aria-hidden="true">02</span>
          <div>
            <strong>Clear responsibilities</strong
            ><small>Administrator, operator and developer roles</small>
          </div>
        </div>
        <div class="brand-feature">
          <span aria-hidden="true">03</span>
          <div>
            <strong>Account traceability</strong
            ><small>Administrative changes recorded from day one</small>
          </div>
        </div>
      </div>
      <footer>HPS &nbsp; / &nbsp; PowerConnect APIM</footer>
    </aside>
    <main class="auth-main">
      <button
        class="theme-toggle"
        type="button"
        (click)="theme.toggle()"
        [attr.aria-label]="
          theme.dark() ? 'Switch to light mode' : 'Switch to dark mode'
        "
      >
        {{ theme.dark() ? "Light mode" : "Dark mode" }}
      </button>
      <div class="auth-form-container"><router-outlet /></div>
    </main>
  </div>`,
})
export class AuthLayout {
  readonly theme = inject(ThemeService);
}
