import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { QueueItem, ReviewStatus, ReviewsApi } from '../catalog/reviews-api';
import { errorMessage } from './staff-api';
import { ConfirmService } from '../shared/confirm-dialog';
import { SelectOption, UiSelect } from '../shared/ui-select';

@Component({
  selector: 'app-review-moderation',
  imports: [DatePipe, FormsModule, RouterLink, UiSelect],
  template: `
    <header class="head">
      <p class="eyebrow">Storefront</p>
      <h1>Product reviews</h1>
      <p class="hint">Only verified buyers can submit reviews. Reviews stay hidden until approved here.</p>
    </header>
    <div class="toolbar">
      <label for="review-status">Status</label>
      <app-select inputId="review-status" [(ngModel)]="status" (ngModelChange)="load()" [disabled]="loading()"
                  [options]="statusOptions" />
      <button type="button" class="btn btn--ghost" [disabled]="loading()" (click)="load()">Refresh</button>
    </div>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status" animate.enter="fx-rise-in">{{ notice() }}</p> }
    @if (loading()) { <p class="muted" role="status">Loading...</p> }
    @if (!loading() && !items().length && !error()) { <p class="muted">No reviews in this list.</p> }
    @for (item of items(); track item.id) {
      <article animate.enter="fx-rise-in" animate.leave="fx-fade-out">
        <header>
          <span class="stars" [attr.aria-label]="item.rating + ' out of 5 stars'">{{ '★'.repeat(item.rating) }}<span class="dim">{{ '★'.repeat(5 - item.rating) }}</span></span>
          <h2>{{ item.title }}</h2>
        </header>
        <p class="body">{{ item.body }}</p>
        <p class="muted meta">
          {{ item.authorName }} · <a [routerLink]="['/products', item.productId]" target="_blank" data-mt>{{ item.productName }}</a>
          · <time [attr.datetime]="item.createdAt">{{ item.createdAt | date:'medium' }}</time>
        </p>
        @if (item.status === 'PENDING') {
          <div class="actions">
            <button type="button" class="btn btn--primary" [disabled]="busy() === item.id" (click)="moderate(item, 'approve')">Approve</button>
            <button type="button" class="btn danger" [disabled]="busy() === item.id" (click)="moderate(item, 'reject')">Reject</button>
          </div>
        } @else {
          <span class="status" [attr.data-status]="item.status === 'APPROVED' ? 'SUCCEEDED' : 'FAILED'">{{ item.status }}</span>
        }
      </article>
    }
    @if (cursor()) {
      <button type="button" class="btn" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`
    .head h1 { margin-block: 0 .4rem; }
    .hint, .muted { color: var(--text-secondary); font-size: .9rem; }
    .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; margin-block: 1rem; }
    select { min-block-size: 2.5rem; padding-inline: .75rem; border: 1px solid var(--border-strong); border-radius: .35rem;
      background: var(--bg-void); color: var(--text-primary); font: inherit; }
    label { color: var(--text-secondary); font-size: .85rem; }
    article { display: grid; gap: .5rem; padding: 1rem 1.1rem; margin-block: .85rem; border: 1px solid var(--border-hairline);
      border-radius: .75rem; background: var(--bg-surface); box-shadow: var(--highlight-inset); }
    article header { display: flex; flex-wrap: wrap; align-items: center; gap: .6rem; }
    h2 { margin: 0; font-size: 1.05rem; }
    .stars { color: var(--accent-coral); letter-spacing: .08em; }
    .dim { color: var(--border-strong); }
    .body { margin: 0; white-space: pre-line; line-height: 1.55; }
    .meta { margin: 0; font-size: .85rem; }
    .meta a { color: var(--accent-coral); }
    .actions { display: flex; gap: .5rem; }
    .danger { color: var(--status-danger); }
    .danger:hover { border-color: var(--status-danger); }
    .status { justify-self: start; }
    .alert { margin-block: .75rem; }
  `],
})
export class ReviewModeration implements OnInit {
  private readonly api = inject(ReviewsApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmService);
  readonly statusOptions: SelectOption[] = [
    { value: 'PENDING', label: 'Waiting for approval' }, { value: 'APPROVED', label: 'Approved' },
    { value: 'REJECTED', label: 'Rejected' },
  ];
  readonly items = signal<QueueItem[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly busy = signal<string | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  status: ReviewStatus = 'PENDING';

  ngOnInit(): void { void this.load(); }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await this.api.queue(this.status, after);
      this.items.set(after ? [...this.items(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  async moderate(item: QueueItem, decision: 'approve' | 'reject'): Promise<void> {
    if (decision === 'reject' && !(await this.confirm.ask({ title: 'Reject this review?',
      message: 'It will not be published. The customer cannot submit another review for this product.',
      confirmLabel: 'Reject review', tone: 'danger' }))) return;
    this.busy.set(item.id);
    this.error.set('');
    this.notice.set('');
    try {
      await this.api.moderate(item.id, decision);
      this.items.update(items => items.filter(other => other.id !== item.id));
      this.notice.set(decision === 'approve' ? 'Review approved and published.' : 'Review rejected.');
    } catch (error) {
      await this.showError(error);
      if (error instanceof HttpErrorResponse && error.status === 409) await this.load();
    } finally {
      this.busy.set(null);
    }
  }

  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) await this.router.navigateByUrl('/admin/login');
    else this.error.set(errorMessage(error));
  }
}
