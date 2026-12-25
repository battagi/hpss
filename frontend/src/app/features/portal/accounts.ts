import { Component, inject, signal } from "@angular/core";
import { DatePipe } from "@angular/common";
import { FormsModule } from "@angular/forms";
import { HttpClient } from "@angular/common/http";
import { firstValueFrom } from "rxjs";
import { apiMessage, Page, User } from "../../core/models";
@Component({
  selector: "app-accounts",
  standalone: true,
  imports: [FormsModule, DatePipe],
  templateUrl: "./accounts.html",
})
export class Accounts {
  private readonly http = inject(HttpClient);
  readonly users = signal<User[]>([]);
  readonly error = signal("");
  readonly success = signal("");
  readonly busy = signal(false);
  email = "";
  fullName = "";
  editing = "";
  page = 0;
  total = 0;
  query = "";
  constructor() {
    void this.load();
  }
  async load(): Promise<void> {
    try {
      const r = await firstValueFrom(
        this.http.get<Page<User>>("/api/admin/accounts", {
          params: { page: this.page, size: 20, q: this.query },
        }),
      );
      this.users.set(r.items);
      this.total = r.total;
    } catch (e) {
      this.error.set(apiMessage(e));
    }
  }
  edit(user: User): void {
    this.editing = user.id;
    this.fullName = user.fullName;
    this.email = user.email;
  }
  cancel(): void {
    this.editing = "";
    this.email = "";
    this.fullName = "";
  }
  async save(): Promise<void> {
    await this.run(async () => {
      const response = await firstValueFrom(
        this.editing
          ? this.http.patch(
              "/api/admin/accounts/" + this.editing,
              {
                fullName: this.fullName,
              },
              { observe: "response" },
            )
          : this.http.post(
              "/api/admin/accounts",
              {
                email: this.email,
                fullName: this.fullName,
              },
              { observe: "response" },
            ),
      );
      this.success.set(
        this.editing
          ? "Admin updated."
          : "Admin created. " +
              this.invitationMessage(
                response.headers.get("X-APIM-Mail-Delivery"),
              ),
      );
      this.cancel();
    });
  }
  async action(user: User, name: string): Promise<void> {
    if (
      !confirm(
        `${name} Admin ${user.fullName}?${name === "delete" ? " Owned API keys will be revoked." : ""}`,
      )
    )
      return;
    await this.run(async () => {
      const response = await firstValueFrom(
        name === "delete"
          ? this.http.delete("/api/admin/accounts/" + user.id, {
              observe: "response",
            })
          : this.http.post(
              `/api/admin/accounts/${user.id}/${name}`,
              {},
              { observe: "response" },
            ),
      );
      this.success.set(
        name === "invite"
          ? this.invitationMessage(response.headers.get("X-APIM-Mail-Delivery"))
          : "Admin account updated.",
      );
    });
  }
  private invitationMessage(delivery: string | null): string {
    if (delivery === "SMTP_ACCEPTED")
      return "The SMTP provider accepted the setup email.";
    if (delivery === "FILE")
      return "The setup message was saved locally; SMTP delivery is not enabled.";
    return "The password setup email was requested.";
  }
  async run(work: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set("");
    this.success.set("");
    try {
      await work();
      await this.load();
    } catch (e) {
      this.error.set(apiMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
