import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { StaffSession } from '../core/staff-session';
import { ManagerSyncApi } from './manager-sync-api';
import { OrderSummary, OrdersApi, listenToOrderStream } from './orders-api';
import { errorMessage } from './staff-api';

interface SyncSummary { enabled: boolean; deadLetters: string; drift: string }

@Component({
  selector: 'app-dashboard',
  imports: [DatePipe, RouterLink],
  template: `
    <h1>Dashboard</h1>
    @if (session.current(); as staff) {
      <p>Signed in as {{ staff.displayName }} ({{ staff.roles.join(', ') }}).</p>
    }
    @if (denied()) { <p role="alert">You do not have access to {{ denied() }}.</p> }
    @if (error()) { <p role="alert">{{ error() }}</p> }

    <section aria-labelledby="feed-heading">
      <h2 id="feed-heading">Live order feed</h2>
      <p class="hint">{{ liveStatus() || 'Updates automatically when orders are created or change.' }}</p>
      @if (!orders().length) { <p>No orders yet.</p> }
      <ul class="feed">
        @for (order of orders(); track order.id) {
          <li [class.fresh]="fresh().has(order.id)">
            <a routerLink="/admin/orders" [queryParams]="{ open: order.id }">{{ order.orderNumber }}</a>
            <span class="status" [attr.data-status]="order.status">{{ label(order.status) }}</span>
            <span>KWD {{ order.total }}</span>
            <time [attr.datetime]="order.createdAt">{{ order.createdAt | date:'short' }}</time>
          </li>
        }
      </ul>
      <a routerLink="/admin/orders">All orders</a>
    </section>

    @if (sync(); as summary) {
      <section aria-labelledby="sync-heading">
        <h2 id="sync-heading">Manager.io sync</h2>
        <p>{{ summary.enabled ? 'Enabled' : 'Disabled' }} · Failed invoices: {{ summary.deadLetters }}
          · Stock differences: {{ summary.drift }}</p>
        <a routerLink="/admin/manager-sync">Open sync monitor</a>
      </section>
    }
  `,
  styles: [`
    section { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    .feed { list-style: none; padding-inline-start: 0; }
    .feed li { display: grid; grid-template-columns: 1fr auto auto auto; gap: 1rem; padding-block: .5rem;
      border-block-end: 1px solid var(--border-hairline); transition: background-color 1s; }
    .feed li.fresh { background: var(--accent-coral-subtle); }
    .status { font-size: .85rem; padding-inline: .5rem; border-radius: 1rem; background: var(--border-hairline); }
    .status[data-status="AWAITING_PAYMENT_LINK"] { background: var(--status-warn-subtle); color: var(--status-warn); }
    .status[data-status="ORDER_CONFIRMED"] { background: var(--status-ok-subtle); color: var(--status-ok); }
    .status[data-status="CANCELLED"] { background: var(--status-danger-subtle); color: var(--status-danger); }
    .hint { color: var(--text-secondary); font-size: .9rem; }
  `],
})
export class Dashboard implements OnInit {
  readonly session = inject(StaffSession);
  private readonly ordersApi = inject(OrdersApi);
  private readonly managerApi = inject(ManagerSyncApi);
  private readonly destroyRef = inject(DestroyRef);
  readonly denied = signal(inject(ActivatedRoute).snapshot.queryParamMap.get('denied') ?? '');
  readonly orders = signal<OrderSummary[]>([]);
  readonly fresh = signal<Set<string>>(new Set());
  readonly sync = signal<SyncSummary | null>(null);
  readonly liveStatus = signal('');
  readonly error = signal('');
  private known = new Map<string, string>();

  async ngOnInit(): Promise<void> {
    await this.loadOrders();
    listenToOrderStream(this.destroyRef, () => void this.loadOrders(), message => this.liveStatus.set(message));
    if (this.session.hasAny(['ADMIN'])) await this.loadSync();
  }

  label(status: OrderSummary['status']): string {
    return status.replaceAll('_', ' ').toLowerCase();
  }

  private async loadOrders(): Promise<void> {
    try {
      const items = await this.ordersApi.recent();
      const changed = new Set(items.filter(order => this.known.size && this.known.get(order.id) !== order.status)
        .map(order => order.id));
      this.known = new Map(items.map(order => [order.id, order.status]));
      this.orders.set(items);
      this.fresh.set(changed);
      this.error.set('');
    } catch (error) {
      this.error.set(errorMessage(error));
    }
  }

  private async loadSync(): Promise<void> {
    try {
      const [status, dead, drift] = await Promise.all([this.managerApi.status(),
        this.managerApi.outbox('DEAD_LETTER'), this.managerApi.reconciliation('DRIFT')]);
      const count = (page: { items: unknown[]; nextCursor: string | null }) =>
        page.nextCursor ? `${page.items.length}+` : String(page.items.length);
      this.sync.set({ enabled: status.enabled, deadLetters: count(dead), drift: count(drift) });
    } catch (error) {
      this.error.set(errorMessage(error));
    }
  }
}
