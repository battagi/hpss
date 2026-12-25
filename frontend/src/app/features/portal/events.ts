import { Component, inject, signal } from "@angular/core";
import { DatePipe } from "@angular/common";
import { HttpClient } from "@angular/common/http";
import { firstValueFrom } from "rxjs";
import { apiMessage } from "../../core/models";
interface Event {
  eventId: string;
  occurredAt: string;
  callerId?: string;
  apiVersionId?: string;
  httpMethod: string;
  httpStatus: number;
  durationMs: number;
  rejectionReason?: string;
}
@Component({
  standalone: true,
  imports: [DatePipe],
  template: `<div class="page-heading">
      <div>
        <span class="eyebrow">SPRINT 4 EVENT CAPTURE</span>
        <h1>Gateway events</h1>
        <p>
          Latest 100 outcomes. Events contain no request bodies, API key secrets
          or query strings.
        </p>
      </div>
      <button class="secondary" (click)="load()" [disabled]="busy()">
        Refresh
      </button>
    </div>
    @if (error()) {
      <p class="alert alert-error">{{ error() }}</p>
    }
    <section class="panel">
      <h2>Initial event pipeline</h2>
      <p>
        Pending: {{ pipeline().pending }} · Published:
        {{ pipeline().published }} · Consumed: {{ pipeline().consumed }}
      </p>
      <p class="muted">
        Pending events remain durable while Kafka is disabled or unavailable.
        Enable Kafka to run the producer and consumer.
      </p>
    </section>
    <section class="panel">
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Time</th>
              <th>Method</th>
              <th>Status</th>
              <th>Duration</th>
              <th>Outcome</th>
            </tr>
          </thead>
          <tbody>
            @for (e of events(); track e.eventId) {
              <tr>
                <td>{{ e.occurredAt | date: "dd/MM/yyyy HH:mm:ss" }}</td>
                <td>{{ e.httpMethod }}</td>
                <td>
                  <strong>{{ e.httpStatus }}</strong>
                </td>
                <td>{{ e.durationMs }} ms</td>
                <td>{{ e.rejectionReason || "Upstream response" }}</td>
              </tr>
            } @empty {
              <tr>
                <td colspan="5">
                  No requests captured. Gateway requests will appear here once
                  client applications send them.
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    </section>`,
})
export class Events {
  readonly http = inject(HttpClient);
  readonly events = signal<Event[]>([]);
  readonly pipeline = signal({ pending: 0, published: 0, consumed: 0 });
  readonly error = signal("");
  readonly busy = signal(false);
  constructor() {
    void this.load();
  }
  async load() {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set("");
    try {
      const [events, pipeline] = await Promise.all([
        firstValueFrom(this.http.get<Event[]>("/api/events")),
        firstValueFrom(
          this.http.get<{
            pending: number;
            published: number;
            consumed: number;
          }>("/api/events/pipeline"),
        ),
      ]);
      this.events.set(events);
      this.pipeline.set(pipeline);
    } catch (e) {
      this.error.set(apiMessage(e));
    } finally {
      this.busy.set(false);
    }
  }
}
