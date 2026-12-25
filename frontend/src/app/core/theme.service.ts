import { Injectable, signal } from "@angular/core";
@Injectable({ providedIn: "root" })
export class ThemeService {
  readonly dark = signal(localStorage.getItem("apim-theme") === "dark");
  constructor() {
    this.apply();
  }
  toggle(): void {
    this.dark.update((v) => !v);
    this.apply();
  }
  private apply(): void {
    document.documentElement.classList.toggle("dark", this.dark());
    localStorage.setItem("apim-theme", this.dark() ? "dark" : "light");
  }
}
