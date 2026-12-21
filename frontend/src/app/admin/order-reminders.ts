import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { EMPTY, catchError, exhaustMap, filter, from, timer } from 'rxjs';
import { OrderReminder, OrdersApi } from './orders-api';
import { errorMessage } from './staff-api';

@Component({
  selector: 'app-order-reminders',
  imports: [DatePipe, RouterLink],
  template: `
    @if (error()) { <p class="error" role="alert">Order reminders: {{ error() }}</p> }
    @if (reminders().length) {
      <section aria-label="Order reminders">
        <h2>Orders need attention</h2>
        <ul>
          @for (reminder of reminders(); track reminder.orderId) {
            <li>
              <a routerLink="/admin/orders" [queryParams]="{ open: reminder.orderId }">{{ reminder.orderNumber }}</a>:
              @if (reminder.status === 'AWAITING_PAYMENT_LINK') {
                arrange a payment link.
              } @else {
                check payment and update the order.
              }
              <span>Reminder: {{ reminder.reminderAt | date:'medium' }}.
                Reservation expires: {{ reminder.reservationExpiresAt | date:'medium' }}.</span>
            </li>
          }
        </ul>
        @if (cursor()) {
          <button type="button" [disabled]="loadingMore()" (click)="loadMore()">Load more reminders</button>
        }
      </section>
    }
  `,
  styles: [`
    section, .error { border: 1px solid var(--border-hairline); background: var(--bg-surface); padding: 1rem; margin-block-end: 1rem; }
    h2 { font-size: 1.1rem; margin-block: 0 .5rem; }
    ul { margin-block: 0; padding-inline-start: 1.5rem; }
    li { margin-block: .4rem; }
    span { display: block; font-size: .9rem; }
  `],
})
export class OrderReminders implements OnInit {
  private readonly api = inject(OrdersApi);
  private readonly destroyRef = inject(DestroyRef);
  readonly reminders = signal<OrderReminder[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly loadingMore = signal(false);
  readonly error = signal('');

  ngOnInit(): void {
    timer(0, 60_000).pipe(
      filter(() => !this.loadingMore()),
      exhaustMap(() => from(this.api.reminders()).pipe(catchError(error => {
        this.reminders.set([]);
        this.cursor.set(null);
        this.error.set(errorMessage(error));
        return EMPTY;
      }))),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(page => {
      this.error.set('');
      this.reminders.set(page.items);
      this.cursor.set(page.nextCursor);
    });
  }

  loadMore(): void {
    const cursor = this.cursor();
    if (!cursor || this.loadingMore()) return;
    this.loadingMore.set(true);
    from(this.api.reminders(cursor)).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: page => {
        this.reminders.update(items => [...items, ...page.items]);
        this.cursor.set(page.nextCursor);
        this.loadingMore.set(false);
        this.error.set('');
      },
      error: error => {
        this.loadingMore.set(false);
        this.error.set(errorMessage(error));
      },
    });
  }
}
