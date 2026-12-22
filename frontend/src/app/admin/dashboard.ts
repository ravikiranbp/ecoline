import { firstValueFrom } from 'rxjs';
import { HttpClient } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { StaffSession } from '../core/staff-session';
import { ManagerSyncApi } from './manager-sync-api';
import { ToastService } from '../core/toast';
import { OrderStats, OrderSummary, OrdersApi, listenToOrderStream } from './orders-api';
import { errorMessage } from './staff-api';

interface SyncSummary { enabled: boolean; deadLetters: string; drift: string }

@Component({
  selector: 'app-dashboard',
  imports: [DatePipe, RouterLink],
  template: `
    <header class="head">
      <div>
        <p class="eyebrow">Operations</p>
        <h1>Dashboard</h1>
        @if (session.current(); as staff) {
          <p class="hint">Signed in as {{ staff.displayName }} ({{ staff.roles.join(', ') }}).</p>
        }
      </div>
      <span class="live" [class.off]="!!liveStatus()"><span class="dot" aria-hidden="true"></span>
        {{ liveStatus() || 'Live' }}</span>
    </header>
    @if (denied()) { <p class="alert alert--warn" role="alert">You do not have access to {{ denied() }}.</p> }
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }

    <div class="bento">
      @if (stats(); as s) {
        <section class="kpi kpi--hero" aria-label="Revenue today">
          <span class="kpi-label">Revenue today</span>
          <strong class="kpi-value u-mono" translate="no">KWD {{ s.revenueToday }}</strong>
          <span class="kpi-sub">{{ s.confirmedToday }} confirmed today</span>
        </section>
        <a class="kpi" routerLink="/admin/orders" [queryParams]="{ status: 'AWAITING_PAYMENT_LINK' }" data-tone="warn">
          <span class="kpi-label">Awaiting payment link</span>
          <strong class="kpi-value u-mono">{{ s.awaitingPaymentLink }}</strong>
        </a>
        <a class="kpi" routerLink="/admin/orders" [queryParams]="{ status: 'PAYMENT_LINK_SENT' }" data-tone="info">
          <span class="kpi-label">Payment link sent</span>
          <strong class="kpi-value u-mono">{{ s.paymentLinkSent }}</strong>
        </a>
        <a class="kpi" routerLink="/admin/orders" [queryParams]="{ status: 'ORDER_CONFIRMED' }" data-tone="ok">
          <span class="kpi-label">Confirmed</span>
          <strong class="kpi-value u-mono">{{ s.confirmed }}</strong>
        </a>
        <a class="kpi" routerLink="/admin/orders" [queryParams]="{ status: 'CANCELLED' }" data-tone="danger">
          <span class="kpi-label">Cancelled</span>
          <strong class="kpi-value u-mono">{{ s.cancelled }}</strong>
        </a>
      }

      <section class="panel feed-panel" aria-labelledby="feed-heading">
        <div class="panel-head">
          <h2 id="feed-heading">Live order feed</h2>
          <a routerLink="/admin/orders">All orders</a>
        </div>
        @if (!orders().length) { <p class="hint">No orders yet.</p> }
        <ul class="feed">
          @for (order of orders(); track order.id) {
            <li [class.fresh]="fresh().has(order.id)" animate.enter="fx-rise-in">
              <a class="u-mono" routerLink="/admin/orders" [queryParams]="{ open: order.id }">{{ order.orderNumber }}</a>
              <span class="customer">{{ order.customerName }}</span>
              <span class="status" [attr.data-status]="order.status">{{ statusLabel(order.status) }}</span>
              <span class="u-mono amount" translate="no">KWD {{ order.total }}</span>
              <time [attr.datetime]="order.createdAt">{{ order.createdAt | date:'short' }}</time>
            </li>
          }
        </ul>
      </section>

      @if (stock(); as st) {
        <section class="panel" aria-labelledby="stock-heading">
          <div class="panel-head">
            <h2 id="stock-heading">Stock alerts</h2>
            <a routerLink="/admin/inventory">Inventory</a>
          </div>
          <div class="stock-alerts">
            <a routerLink="/admin/inventory" [queryParams]="{ filter: 'OUT' }" data-tone="danger" [class.zero]="!st.out">
              <strong class="u-mono">{{ st.out }}</strong><span>Out of stock</span></a>
            <a routerLink="/admin/inventory" [queryParams]="{ filter: 'LOW' }" data-tone="warn" [class.zero]="!st.low">
              <strong class="u-mono">{{ st.low }}</strong><span>Low stock</span></a>
            <a routerLink="/admin/inventory" [queryParams]="{ filter: 'RESERVED' }" [class.zero]="!st.reserved">
              <strong class="u-mono">{{ st.reserved }}</strong><span>Reserved for orders</span></a>
          </div>
        </section>
      }

      @if (sync(); as summary) {        <section class="panel" aria-labelledby="sync-heading">
          <div class="panel-head">
            <h2 id="sync-heading">Manager.io sync</h2>
            <span class="pill" [class.pill--ok]="summary.enabled">{{ summary.enabled ? 'Enabled' : 'Disabled' }}</span>
          </div>
          <dl class="sync-stats">
            <div><dt>Failed invoices</dt><dd class="u-mono">{{ summary.deadLetters }}</dd></div>
            <div><dt>Stock differences</dt><dd class="u-mono">{{ summary.drift }}</dd></div>
          </dl>
          <a routerLink="/admin/manager-sync">Open sync monitor</a>
        </section>
      }
    </div>
  `,
  styles: [`
    .head { display: flex; justify-content: space-between; align-items: flex-end; gap: 1rem; margin-block-end: 1.25rem; }
    .head h1 { margin: 0; }
    .hint { color: var(--text-secondary); font-size: .9rem; margin: .25rem 0 0; }
    .live { display: inline-flex; align-items: center; gap: .45rem; font-size: .8rem; color: var(--status-ok);
      padding: .3rem .7rem; border-radius: 999px; border: 1px solid var(--border-hairline); }
    .live.off { color: var(--status-warn); }
    .live .dot { inline-size: .5rem; block-size: .5rem; border-radius: 50%; background: currentColor;
      animation: live-pulse 2s var(--ease-out) infinite; }
    @keyframes live-pulse { 50% { opacity: .35; } }
    .bento { display: grid; gap: 1rem; grid-template-columns: repeat(4, minmax(0, 1fr)); }
    .kpi { display: grid; gap: .35rem; align-content: start; padding: 1rem 1.1rem; border-radius: .75rem; text-decoration: none;
      color: var(--text-primary); background: var(--bg-surface); border: 1px solid var(--border-hairline);
      border-block-start: 2px solid var(--kpi-tone, var(--border-hairline)); transition: var(--transition-interactive); }
    a.kpi:hover { transform: translateY(calc(-2px * var(--motion))); border-color: var(--kpi-tone); }
    .kpi[data-tone="warn"] { --kpi-tone: var(--status-warn); }
    .kpi[data-tone="info"] { --kpi-tone: var(--accent-coral); }
    .kpi[data-tone="ok"] { --kpi-tone: var(--status-ok); }
    .kpi[data-tone="danger"] { --kpi-tone: var(--status-danger); }
    .kpi--hero { grid-column: 1 / -1; --kpi-tone: var(--accent-coral);
      background: linear-gradient(135deg, var(--accent-coral-subtle), var(--bg-surface) 60%); }
    .kpi-label { color: var(--text-secondary); font-size: .8rem; letter-spacing: .04em; }
    .kpi-value { font-size: 1.9rem; line-height: 1.1; }
    .kpi--hero .kpi-value { font-size: clamp(2rem, 4vw, 2.75rem); }
    .kpi-sub { color: var(--text-secondary); font-size: .85rem; }
    .panel { grid-column: span 2; padding: 1rem 1.1rem; border-radius: .75rem; background: var(--bg-surface);
      border: 1px solid var(--border-hairline); }
    .feed-panel { grid-column: span 2; }
    .panel:only-child, .feed-panel:last-child { grid-column: 1 / -1; }
    .panel-head { display: flex; justify-content: space-between; align-items: center; gap: 1rem; }
    .panel-head h2 { margin: 0; font-size: 1rem; }
    .panel a { color: var(--accent-coral); }
    .feed { list-style: none; padding-inline-start: 0; margin-block: .75rem 0; }
    .feed li { display: grid; grid-template-columns: auto 1fr auto auto auto; gap: 1rem; align-items: center; padding: .55rem .5rem;
      border-block-end: 1px solid var(--border-hairline); border-radius: .4rem;
      transition: background-color var(--duration-slow) var(--ease-out); }
    .feed li:hover { background: rgb(255 255 255 / 3%); }
    .feed li.fresh { background: var(--accent-coral-subtle); }
    .feed time { color: var(--text-secondary); font-size: .85rem; }
    .pill { font-size: .78rem; padding: .15rem .6rem; border-radius: 1rem; background: var(--status-danger-subtle); color: var(--status-danger); }
    .pill--ok { background: var(--status-ok-subtle); color: var(--status-ok); }
    .feed .customer { color: var(--text-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .stock-alerts { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: .6rem; margin-block-start: .9rem; }
    .stock-alerts a { display: grid; gap: .15rem; padding: .7rem .8rem; border-radius: .6rem; text-decoration: none;
      color: var(--text-secondary); font-size: .8rem; border: 1px solid var(--border-hairline);
      border-block-start: 2px solid var(--alert-tone, var(--border-strong)); }
    .stock-alerts a:hover { border-color: var(--alert-tone, var(--border-strong)); }
    .stock-alerts a strong { color: var(--alert-tone, var(--text-primary)); font-size: 1.5rem; }
    .stock-alerts a[data-tone='danger'] { --alert-tone: var(--status-danger); }
    .stock-alerts a[data-tone='warn'] { --alert-tone: var(--status-warn); }
    .stock-alerts a.zero { --alert-tone: var(--border-strong); }
    .stock-alerts a.zero strong { color: var(--text-secondary); }
    .sync-stats { display: grid; grid-template-columns: 1fr 1fr; gap: .75rem; margin-block: 1rem; }
    .sync-stats dt { color: var(--text-secondary); font-size: .8rem; }
    .sync-stats dd { margin: 0; font-size: 1.5rem; }
    @media (max-width: 900px) {
      .bento { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .panel, .feed-panel { grid-column: 1 / -1; }
      .feed li { grid-template-columns: 1fr auto; }
      .feed .customer { display: none; }
    }
  `],
})export class Dashboard implements OnInit {
  readonly session = inject(StaffSession);
  private readonly ordersApi = inject(OrdersApi);
  private readonly managerApi = inject(ManagerSyncApi);
  private readonly destroyRef = inject(DestroyRef);
  readonly denied = signal(inject(ActivatedRoute).snapshot.queryParamMap.get('denied') ?? '');
  private readonly toasts = inject(ToastService);
  readonly orders = signal<OrderSummary[]>([]);
  readonly stats = signal<OrderStats | null>(null);
  readonly fresh = signal<Set<string>>(new Set());
  readonly sync = signal<SyncSummary | null>(null);
  readonly stock = signal<{ out: number; low: number; reserved: number } | null>(null);
  private readonly http = inject(HttpClient);
  readonly liveStatus = signal('');
  readonly error = signal('');
  private known = new Map<string, string>();
  private loaded = false;

  async ngOnInit(): Promise<void> {
    await this.loadOrders();
    listenToOrderStream(this.destroyRef, () => void this.loadOrders(), message => this.liveStatus.set(message));
    void this.loadStock();
    if (this.session.hasAny(['ADMIN'])) await this.loadSync();
  }

  statusLabel(status: OrderSummary['status']): string {
    return { AWAITING_PAYMENT_LINK: 'Awaiting payment link', PAYMENT_LINK_SENT: 'Payment link sent',
      ORDER_CONFIRMED: 'Confirmed', CANCELLED: 'Cancelled' }[status];
  }

  private async loadStock(): Promise<void> {
    try {
      const summary = await firstValueFrom(this.http.get<{ counts: { out: number; low: number; reserved: number } }>(
        '/api/admin/inventory/summary'));
      this.stock.set(summary.counts);
    } catch {
      // Stock alerts are optional on the dashboard.
    }
  }

  private async loadOrders(): Promise<void> {
    try {
      const [items, stats] = await Promise.all([this.ordersApi.recent(), this.ordersApi.stats().catch(() => null)]);
      if (stats) this.stats.set(stats);
      if (this.loaded) {
        for (const order of items.filter(item => !this.known.has(item.id))) {
          this.toasts.show({ title: 'New order ' + order.orderNumber, body: 'KWD ' + order.total,
            link: '/admin/orders', queryParams: { open: order.id } });
        }
      }
      const changed = new Set(items.filter(order => this.known.size && this.known.get(order.id) !== order.status)
        .map(order => order.id));
      this.known = new Map(items.map(order => [order.id, order.status]));
      this.loaded = true;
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
