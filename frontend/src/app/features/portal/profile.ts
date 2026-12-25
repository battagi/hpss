import { Component, inject, signal } from "@angular/core";
import { DatePipe } from "@angular/common";
import { HttpClient } from "@angular/common/http";
import { AuthService } from "../../core/auth.service";
import { apiMessage, User } from "../../core/models";
@Component({
  selector: "app-profile",
  standalone: true,
  imports: [DatePipe],
  template: ` <section class="page-heading">
      <div>
        <span class="eyebrow accent">ACCOUNT DETAILS</span>
        <h1>My account</h1>
        <p>Your identity and current platform permissions.</p>
      </div>
    </section>
    @if (error()) {
      <p class="alert alert-error" role="alert">{{ error() }}</p>
    }
    @if (user(); as u) {
      <article class="panel profile-panel">
        <div class="profile-heading">
          <span class="avatar large">{{ u.fullName.charAt(0) }}</span>
          <div>
            <h2>{{ u.fullName }}</h2>
            <p class="muted">{{ u.email }}</p>
          </div>
          <span class="badge active">{{ u.status }}</span>
        </div>
        <dl>
          <div class="detail-row">
            <dt>Role</dt>
            <dd>{{ u.role }}</dd>
          </div>
          <div class="detail-row">
            <dt>Email verification</dt>
            <dd>{{ u.emailVerified ? "Verified" : "Pending" }}</dd>
          </div>
          <div class="detail-row">
            <dt>Account created</dt>
            <dd>{{ u.createdAt | date: "medium" }}</dd>
          </div>
          <div class="detail-row">
            <dt>Account ID</dt>
            <dd class="monospace">{{ u.id }}</dd>
          </div>
        </dl>
        <p class="profile-note">
          To change your role or access, contact your platform administrator.
        </p>
      </article>
    }`,
})
export class Profile {
  private readonly auth = inject(AuthService);
  readonly user = signal<User | null>(this.auth.user());
  readonly error = signal("");
  constructor() {
    inject(HttpClient)
      .get<User>("/api/auth/me")
      .subscribe({
        next: (user) => {
          this.user.set(user);
          this.auth.user.set(user);
        },
        error: (error) => this.error.set(apiMessage(error)),
      });
  }
}
