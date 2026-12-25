import { inject } from "@angular/core";
import { CanActivateFn, Router } from "@angular/router";
import { AuthService } from "./auth.service";
export const authGuard: CanActivateFn = () =>
  inject(AuthService).authenticated() ||
  inject(Router).createUrlTree(["/login"]);
export const adminGuard: CanActivateFn = () =>
  inject(AuthService).admin() || inject(Router).createUrlTree(["/overview"]);
export const guestGuard: CanActivateFn = () =>
  !inject(AuthService).authenticated() ||
  inject(Router).createUrlTree(["/overview"]);
