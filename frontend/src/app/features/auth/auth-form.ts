import { Component, DestroyRef, inject, signal } from "@angular/core";
import { ActivatedRoute, Router, RouterLink } from "@angular/router";
import { FormBuilder, ReactiveFormsModule, Validators } from "@angular/forms";
import { HttpClient } from "@angular/common/http";
import { takeUntilDestroyed } from "@angular/core/rxjs-interop";
import { firstValueFrom } from "rxjs";
import { AuthService } from "../../core/auth.service";
import { apiMessage, Message } from "../../core/models";
import { UiButtonComponent } from "../../shared/ui-button/ui-button.component";
type Mode = "login" | "forgot-password" | "reset-password";
const copy: Record<
  Mode,
  { title: string; description: string; button: string }
> = {
  login: {
    title: "Welcome back",
    description: "Sign in to your PowerConnect workspace.",
    button: "Sign in",
  },
  "forgot-password": {
    title: "Forgot your password?",
    description: "We will send a reset link to your verified email address.",
    button: "Send reset link",
  },
  "reset-password": {
    title: "Choose a new password",
    description: "Resetting your password will end your existing sessions.",
    button: "Reset password",
  },
};
@Component({
  selector: "app-auth-form",
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, UiButtonComponent],
  templateUrl: "./auth-form.html",
})
export class AuthForm {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);
  private readonly http = inject(HttpClient);
  private readonly fb = inject(FormBuilder);
  readonly mode = signal<Mode>("login");
  readonly busy = signal(false);
  readonly error = signal("");
  readonly success = signal("");
  readonly showPassword = signal(false);
  private actionToken = "";
  readonly form = this.fb.nonNullable.group({
    email: [""],
    fullName: [""],
    password: [""],
    confirmPassword: [""],
  });
  constructor() {
    this.route.data
      .pipe(takeUntilDestroyed(inject(DestroyRef)))
      .subscribe((data) => {
        this.mode.set(data["mode"] as Mode);
        this.error.set("");
        this.success.set("");
        this.form.reset();
        this.actionToken = "";
        const mode = this.mode();
        for (const control of Object.values(this.form.controls))
          control.clearValidators();
        if (!["reset-password"].includes(mode))
          this.form.controls.email.setValidators([
            Validators.required,
            Validators.email,
            Validators.maxLength(254),
          ]);
        if (["login", "reset-password"].includes(mode))
          this.form.controls.password.setValidators([
            Validators.required,
            Validators.maxLength(72),
            ...(mode === "login" ? [] : [Validators.minLength(12)]),
          ]);
        if (["reset-password"].includes(mode))
          this.form.controls.confirmPassword.setValidators([
            Validators.required,
          ]);
        for (const control of Object.values(this.form.controls))
          control.updateValueAndValidity();
        if (["reset-password"].includes(mode)) {
          this.actionToken =
            new URLSearchParams(this.route.snapshot.fragment ?? "").get(
              "token",
            ) ?? "";
          // Keep one-time tokens out of URL history and referrers after capture.
          if (this.actionToken)
            history.replaceState(history.state, "", location.pathname);
          else
            this.error.set(
              "This link is missing its token. Request a new email and use the complete link.",
            );
        }
      });
  }
  get text() {
    return copy[this.mode()];
  }
  invalid(
    name: "email" | "fullName" | "password" | "confirmPassword",
  ): boolean {
    const field = this.form.controls[name];
    return field.invalid && field.touched;
  }
  async submit(): Promise<void> {
    if (this.busy()) return;
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const mode = this.mode(),
      value = this.form.getRawValue();
    if (
      ["reset-password"].includes(mode) &&
      value.password !== value.confirmPassword
    ) {
      this.error.set("The passwords do not match.");
      return;
    }
    if (["reset-password"].includes(mode) && !this.actionToken) return;
    this.busy.set(true);
    this.error.set("");
    this.success.set("");
    try {
      if (mode === "login") {
        await firstValueFrom(
          this.auth.login(value.email.trim(), value.password),
        );
        await this.router.navigateByUrl("/overview");
      } else {
        const payload =
          mode === "reset-password"
            ? { token: this.actionToken, password: value.password }
            : { email: value.email.trim() };
        const result = await firstValueFrom(
          this.http.post<Message>(`/api/auth/${mode}`, payload),
        );
        this.success.set(result.message);
        this.form.controls.password.reset();
        this.form.controls.confirmPassword.reset();
      }
    } catch (error) {
      this.error.set(apiMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
