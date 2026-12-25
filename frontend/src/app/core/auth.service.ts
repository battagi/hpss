import { computed, inject, Injectable, signal } from "@angular/core";
import { HttpClient } from "@angular/common/http";
import { Router } from "@angular/router";
import {
  catchError,
  firstValueFrom,
  finalize,
  Observable,
  shareReplay,
  tap,
  throwError,
} from "rxjs";
import { AuthResponse, Message, User } from "./models";

@Injectable({ providedIn: "root" })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  readonly user = signal<User | null>(null);
  private readonly accessToken = signal<string | null>(null);
  private refreshRequest: Observable<AuthResponse> | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  readonly authenticated = computed(
    () => !!this.accessToken() && !!this.user(),
  );
  readonly admin = computed(() => this.user()?.role === "SUPER_ADMIN");
  token(): string | null {
    return this.accessToken();
  }
  async restore(): Promise<void> {
    try {
      await firstValueFrom(this.refresh());
    } catch {
      this.clear();
    }
  }
  login(email: string, password: string): Observable<AuthResponse> {
    return this.http
      .post<AuthResponse>(
        "/api/auth/login",
        { email, password },
        { withCredentials: true },
      )
      .pipe(tap((r) => this.accept(r)));
  }
  refresh(): Observable<AuthResponse> {
    if (this.refreshRequest) return this.refreshRequest;
    this.refreshRequest = this.http
      .post<AuthResponse>("/api/auth/refresh", {}, { withCredentials: true })
      .pipe(
        tap((r) => this.accept(r)),
        catchError((error) => {
          this.clear();
          return throwError(() => error);
        }),
        finalize(() => (this.refreshRequest = null)),
        shareReplay({ bufferSize: 1, refCount: false }),
      );
    return this.refreshRequest;
  }
  async logout(): Promise<void> {
    await firstValueFrom(
      this.http.post<Message>(
        "/api/auth/logout",
        {},
        { withCredentials: true },
      ),
    );
    this.clear();
    await this.router.navigateByUrl("/login");
  }
  clear(): void {
    this.accessToken.set(null);
    this.user.set(null);
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }
  expire(): void {
    this.clear();
    void this.router.navigateByUrl("/login");
  }
  private accept(r: AuthResponse): void {
    this.accessToken.set(r.accessToken);
    this.user.set(r.user);
    if (this.timer) clearTimeout(this.timer);
    this.timer = setTimeout(
      () => this.refresh().subscribe({ error: () => this.expire() }),
      Math.max(1000, (r.expiresIn - 30) * 1000),
    );
  }
}
