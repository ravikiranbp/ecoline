import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Notification, NotificationStatus, NotificationsApi } from './notifications-api';
import { errorMessage } from './staff-api';

@Component({
  imports: [DatePipe, FormsModule, RouterLink],
  template: `
    <h1>Notification queue</h1>
    <p>WhatsApp delivery is not enabled. Queued notifications have not been sent automatically.</p>
    <p>Cancelling a notification does not cancel the order or confirm that a message was received.</p>
    <label for="notification-status">Status</label>
    <select id="notification-status" [(ngModel)]="status" [disabled]="loading()" (ngModelChange)="load()">
      <option value="">All statuses</option>
      <option value="PENDING">Pending</option>
      <option value="IN_PROGRESS">In progress</option>
      <option value="RETRY">Retry</option>
      <option value="DELIVERED">Delivered</option>
      <option value="DEAD_LETTER">Dead letter</option>
      <option value="UNCERTAIN">Uncertain</option>
      <option value="CANCELLED">Cancelled</option>
    </select>
    <button type="button" [disabled]="loading()" (click)="load()">Refresh</button>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (loading()) { <p role="status">Loading...</p> }
    @if (!loading() && !items().length && !error()) { <p>No notifications found.</p> }
    @for (item of items(); track item.id) {
      <article>
        <strong>{{ item.orderNumber }}</strong> · {{ item.recipientKind }} · {{ item.eventType }}
        <p>{{ item.status }} · Attempts: {{ item.attempts }}</p>
        <p>Queued: {{ item.createdAt | date:'medium' }}</p>
        @if (item.nextRetryAt) { <p>Next retry: {{ item.nextRetryAt | date:'medium' }}</p> }
        <a routerLink="/admin/orders" [queryParams]="{ open: item.orderId }">View order</a>
        @if (item.status === 'PENDING' || item.status === 'RETRY' || item.status === 'DEAD_LETTER') {
          <form #cancelForm="ngForm" (ngSubmit)="cancel(item.id)">
            <label [for]="'reason-' + item.id">Reason for cancelling this notification</label>
            <input [id]="'reason-' + item.id" name="reason" [(ngModel)]="reasons[item.id]"
                   required maxlength="300">
            <button type="submit" [disabled]="loading() || cancelForm.invalid || !reasons[item.id]?.trim()">
              Cancel notification
            </button>
          </form>
        }
      </article>
    }
    @if (cursor()) {
      <button type="button" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    select, button { margin-inline: .5rem; }`],
})
export class Notifications implements OnInit {
  private readonly api = inject(NotificationsApi);
  private readonly router = inject(Router);
  readonly items = signal<Notification[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly loading = signal(false);
  status: NotificationStatus | '' = '';
  reasons: Record<string, string> = {};

  ngOnInit(): void { void this.load(); }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    if (!after) {
      this.items.set([]);
      this.cursor.set(null);
    }
    try {
      const page = await this.api.list(this.status, after);
      this.items.set(after ? [...this.items(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        await this.router.navigateByUrl('/admin/login');
      } else {
        this.error.set(errorMessage(error));
      }
    } finally {
      this.loading.set(false);
    }
  }

  async cancel(id: string): Promise<void> {
    const reason = this.reasons[id]?.trim();
    if (!reason) return;
    this.loading.set(true);
    this.error.set('');
    try {
      await this.api.cancel(id, reason);
      delete this.reasons[id];
      await this.load();
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        await this.router.navigateByUrl('/admin/login');
      } else {
        this.error.set(errorMessage(error));
      }
    } finally {
      this.loading.set(false);
    }
  }
}
