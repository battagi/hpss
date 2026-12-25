import { inject } from "@angular/core";
import { HttpErrorResponse, HttpInterceptorFn } from "@angular/common/http";
import { catchError, switchMap, throwError } from "rxjs";
import { AuthService } from "./auth.service";
const publicAuth = new Set([
  "/api/auth/login",
  "/api/auth/refresh",
  "/api/auth/forgot-password",
  "/api/auth/reset-password",
]);
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  // Credentials are only attached to this application's relative API paths.
  if (!request.url.startsWith("/api/") || publicAuth.has(request.url))
    return next(request);
  const auth = inject(AuthService),
    token = auth.token();
  const secured = token
    ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })
    : request;
  return next(secured).pipe(
    catchError((error: HttpErrorResponse) => {
      if (error.status !== 401 || !token) return throwError(() => error);
      return auth.refresh().pipe(
        switchMap((r) =>
          next(
            request.clone({
              setHeaders: { Authorization: `Bearer ${r.accessToken}` },
            }),
          ),
        ),
        catchError((failure) => {
          auth.expire();
          return throwError(() => failure);
        }),
      );
    }),
  );
};
