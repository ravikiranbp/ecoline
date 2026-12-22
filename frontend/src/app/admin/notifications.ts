import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Notification, NotificationStatus, NotificationsApi } from './notifications-api';
import { errorMessage } from './staff-api';
import { SelectOption, UiSelect } from '../shared/ui-select';

@Component({
  imports: [DatePipe, FormsModule, RouterLink, UiSelect],
  template: `
    <p class="eyebrow">WhatsApp</p>
    <h1>Notification queue</h1>
    <p>WhatsApp delivery is not enabled. Queued notifications have not been sent automatically.</p>
    <p>Cancelling a notification does not cancel the order or confirm that a message was received.</p>
    <div class="toolbar">
    <label for="notification-status">Status</label>
    <app-select inputId="notification-status" [(ngModel)]="status" [disabled]="loading()" (ngModelChange)="load()"
                [options]="statusOptions" />
    <button type="button" class="btn btn--ghost" [disabled]="loading()" (click)="load()">Refresh</button>
    </div>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (loading()) { <p role="status">Loading...</p> }
    @if (!loading() && !items().length && !error()) { <p>No notifications found.</p> }
    @for (item of items(); track item.id) {
      <article>
        <strong class="u-mono">{{ item.orderNumber }}</strong> · {{ item.recipientKind }} · {{ item.eventType }}
        <p><span class="status" [attr.data-status]="item.status">{{ item.status }}</span> · Attempts: {{ item.attempts }}</p>
        <p>Queued: {{ item.createdAt | date:'medium' }}</p>
        @if (item.nextRetryAt) { <p>Next retry: {{ item.nextRetryAt | date:'medium' }}</p> }
        <a routerLink="/admin/orders" [queryParams]="{ open: item.orderId }">View order</a>
        @if (item.status === 'PENDING' || item.status === 'RETRY' || item.status === 'DEAD_LETTER') {
          <form #cancelForm="ngForm" (ngSubmit)="cancel(item.id)">
            <label [for]="'reason-' + item.id">Reason for cancelling this notification</label>
            <input [id]="'reason-' + item.id" name="reason" [(ngModel)]="reasons[item.id]"
                   required maxlength="300">
            <button type="submit" class="btn" [disabled]="loading() || cancelForm.invalid || !reasons[item.id]?.trim()">
              Cancel notification
            </button>
          </form>
        }
      </article>
    }
    @if (cursor()) {
      <button type="button" class="btn" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { padding: 1rem 1.1rem; margin-block: .85rem; border: 1px solid var(--border-hairline); border-radius: .75rem;
      background: var(--bg-surface); box-shadow: var(--highlight-inset); transition: var(--transition-interactive); }
    article:hover { border-color: var(--border-strong); }
    article p { margin-block: .3rem; color: var(--text-secondary); }
    article a { color: var(--accent-coral); }
    .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; margin-block: 1rem; }
    select, input { min-block-size: 2.5rem; padding-inline: .75rem; border: 1px solid var(--border-strong); border-radius: .35rem;
      background: var(--bg-base, var(--bg-surface)); color: var(--text-primary); font: inherit; }
    form { display: grid; gap: .4rem; max-inline-size: 32rem; margin-block-start: .75rem; }
    label { color: var(--text-secondary); font-size: .85rem; }`],
})
export class Notifications implements OnInit {
  private readonly api = inject(NotificationsApi);
  private readonly router = inject(Router);
  readonly statusOptions: SelectOption[] = [
    { value: '', label: 'All statuses' }, { value: 'PENDING', label: 'Pending' }, { value: 'IN_PROGRESS', label: 'In progress' },
    { value: 'RETRY', label: 'Retry' }, { value: 'DELIVERED', label: 'Delivered' }, { value: 'DEAD_LETTER', label: 'Dead letter' },
    { value: 'UNCERTAIN', label: 'Uncertain' }, { value: 'CANCELLED', label: 'Cancelled' },
  ];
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
