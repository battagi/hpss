import { Routes } from "@angular/router";
import { adminGuard, authGuard, guestGuard } from "./core/guards";
export const routes: Routes = [
  { path: "", pathMatch: "full", redirectTo: "overview" },
  {
    path: "",
    loadComponent: () =>
      import("./features/auth/auth-layout").then((m) => m.AuthLayout),
    children: [
      {
        path: "login",
        canActivate: [guestGuard],
        loadComponent: () =>
          import("./features/auth/auth-form").then((m) => m.AuthForm),
        data: { mode: "login" },
      },
      {
        path: "forgot-password",
        loadComponent: () =>
          import("./features/auth/auth-form").then((m) => m.AuthForm),
        data: { mode: "forgot-password" },
      },
      {
        path: "reset-password",
        loadComponent: () =>
          import("./features/auth/auth-form").then((m) => m.AuthForm),
        data: { mode: "reset-password" },
      },
    ],
  },
  {
    path: "",
    canActivate: [authGuard],
    loadComponent: () => import("./features/portal/shell").then((m) => m.Shell),
    children: [
      {
        path: "overview",
        loadComponent: () =>
          import("./features/portal/overview").then((m) => m.Overview),
        data: { title: "Overview" },
      },
      {
        path: "accounts",
        canActivate: [adminGuard],
        loadComponent: () =>
          import("./features/portal/accounts").then((m) => m.Accounts),
        data: { title: "Account management" },
      },
      {
        path: "catalog",
        loadComponent: () =>
          import("./features/portal/catalog").then((m) => m.Catalog),
        data: { title: "API catalogue" },
      },
      {
        path: "events",
        loadComponent: () =>
          import("./features/portal/events").then((m) => m.Events),
        data: { title: "Gateway events" },
      },
      {
        path: "profile",
        loadComponent: () =>
          import("./features/portal/profile").then((m) => m.Profile),
        data: { title: "My account" },
      },
    ],
  },
  { path: "**", redirectTo: "overview" },
];
