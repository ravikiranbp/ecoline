import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { Subject, debounceTime, distinctUntilChanged, map } from 'rxjs';
import { errorMessage } from './staff-api';
import { ConfirmService } from '../shared/confirm-dialog';
import { UiSelect } from '../shared/ui-select';
import { addressView } from '../shared/address-text';
import {
  Assignee, Order, OrderCapabilities, OrderListFilter, OrderStats, OrderStatus, OrderSummary, OrdersApi, listenToOrderStream,
} from './orders-api';

@Component({
  selector: 'app-orders',
  imports: [FormsModule, DatePipe, UiSelect],
  template: `
    <header class="head">
      <p class="eyebrow">Pay via Link</p>
      <h1>Orders</h1>
      <p class="hint">Payment confirmation is a staff attestation; the application does not verify bank payments.</p>
      <p class="hint">Use payment links that expire no later than the reservation. Verify late payments manually; do not promise stock.</p>
    </header>
    @if (error()) { <p class="alert alert--danger" role="alert" animate.enter="fx-rise-in">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status" animate.enter="fx-rise-in">{{ notice() }}</p> }
    @if (liveStatus()) { <p class="alert alert--warn" role="status">{{ liveStatus() }}</p> }

    <section class="toolbar orders-toolbar" aria-label="Find orders">
      <label class="search">
        <span class="sr-only">Search orders</span>
        <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
          <circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>
        </svg>
        <input type="search" name="search" [ngModel]="search" (ngModelChange)="onSearch($event)" autocomplete="off"
               placeholder="Order number, customer name, phone or email" maxlength="100">
      </label>
      <label class="mine"><input type="checkbox" name="mine" [ngModel]="mine()" (ngModelChange)="setMine($event)"> Assigned to me</label>
    </section>
    <div class="chips" role="group" aria-label="Order status">
      @for (option of statusFilters; track option.value) {
        <button type="button" class="chip" [attr.data-tone]="option.tone || null" [class.selected]="status() === option.value"
                [attr.aria-pressed]="status() === option.value" (click)="setStatus(option.value)">
          {{ option.label }} @if (statusCount(option.value); as n) { <span class="chip-count u-mono">{{ n }}</span> }
        </button>
      }
    </div>
    <p class="result-line" role="status">
      Showing {{ orders().length }} of {{ total() }} orders
      @if (filtered()) { <button type="button" class="link" (click)="clearFilters()">Clear filters</button> }
    </p>
    <div class="layout" [class.has-detail]="!!selected()">
      <div class="table-wrap" [attr.aria-busy]="busy()">
        <table>
          <thead><tr><th scope="col">Order</th><th scope="col">Customer</th><th scope="col">Status</th><th scope="col" class="num">Total</th>
            <th scope="col">Placed</th><th scope="col"><span class="sr-only">Actions</span></th></tr></thead>
          <tbody>
            @for (order of orders(); track order.id) {
              <tr [class.active]="selected()?.id === order.id" animate.enter="fx-fade-in">
                <td class="u-mono">{{ order.orderNumber }}</td>
                <td data-label="Customer"><span class="customer">{{ order.customerName }}</span>
                  <span class="muted u-mono" dir="ltr">{{ order.customerPhone }}</span></td>
                <td data-label="Status"><span class="status" [attr.data-status]="order.status">{{ statusLabel(order.status) }}</span></td>
                <td class="num u-mono" data-label="Total" translate="no">KWD {{ order.total }}</td>
                <td class="muted" data-label="Placed">{{ order.createdAt | date:'short' }}</td>
                <td class="end"><button type="button" class="btn btn--ghost" [disabled]="busy()" (click)="open(order.id)">View</button></td>
              </tr>
            } @empty {
              <tr><td colspan="6" class="muted">{{ busy() ? 'Working...' : filtered() ? 'No orders match these filters.' : 'No orders yet.' }}</td></tr>
            }
          </tbody>
        </table>
        @if (cursor()) {
          <button type="button" class="btn more" [disabled]="busy()" (click)="load(cursor() ?? undefined)">Load more</button>
        }
      </div>

      @if (selected(); as order) {
        <section class="detail" aria-labelledby="order-heading" animate.enter="fx-rise-in">
          <header class="detail-head">
            <h2 id="order-heading" class="u-mono">{{ order.orderNumber }}</h2>
            <button type="button" class="close" (click)="selected.set(null)" aria-label="Close order details">✕</button>
          </header>
          <p class="detail-meta"><span class="status" [attr.data-status]="order.status">{{ statusLabel(order.status) }}</span>
            <strong class="u-mono" translate="no">KWD {{ order.total }}</strong></p>
          @if (busy()) { <p class="muted" role="status">Working...</p> }
          @if (order.cancellationReason === 'EXPIRED') { <p class="alert alert--warn">Reservation expired; payment was not verified.</p> }
          @if (order.reservationExpiresAt) {
            <p class="muted">Reservation expires: {{ order.reservationExpiresAt | date:'medium' }}</p>
          }
          <dl class="facts">
            <div><dt>Customer</dt><dd>{{ order.customerName }} · <span class="u-mono">{{ order.customerPhone }}</span></dd></div>
            @if (order.customerEmail) { <div><dt>Email</dt><dd>{{ order.customerEmail }}</dd></div> }
            <div><dt>Address</dt><dd class="addr">@let addr = addressView(order.address); @for (line of addr.lines; track $index) { <span class="addr-line">{{ line }}</span> } @if (addr.mapUrl) { <a class="addr-map" [href]="addr.mapUrl" target="_blank" rel="noopener noreferrer">Open location in Google Maps</a> }</dd></div>
            @if (order.notes) { <div><dt>Notes</dt><dd>{{ order.notes }}</dd></div> }
          </dl>
          @if (isWhatsappLink(order.customerWhatsappUrl)) {
            <p class="muted"><a [href]="order.customerWhatsappUrl" target="_blank" rel="noopener noreferrer">
              Open WhatsApp chat with customer</a> (opens WhatsApp on this device; nothing is sent automatically)</p>
          }
          <ul class="items">
            @for (item of order.items; track item.productId) {
              <li><span>{{ item.name }} <span class="muted u-mono">({{ item.sku }}) × {{ item.quantity }}</span></span>
                <span class="u-mono" translate="no">KWD {{ item.lineTotal }}</span></li>
            }
          </ul>
          @if (order.paymentLinkUrl) {
            <p class="link-url">Payment link: <span class="u-mono">{{ order.paymentLinkUrl }}</span></p>
            <button type="button" class="btn" (click)="copy(order)">Copy payment message</button>
          }
          @if (order.status === 'AWAITING_PAYMENT_LINK') {
            <form #linkForm="ngForm" (ngSubmit)="saveLink(order.id)">
              <label for="order-link">Externally created HTTPS payment link</label>
              <div class="row">
                <input id="order-link" name="link" type="url" [(ngModel)]="paymentLink" required maxlength="2048">
                <button type="submit" class="btn btn--primary" [disabled]="busy() || linkForm.invalid">Save link</button>
              </div>
            </form>
            <button type="button" class="btn" [disabled]="busy() || !order.paymentLinkUrl"
                    (click)="change(order.id, 'link-sent')">Mark link sent</button>
          }
          @if (order.status === 'AWAITING_PAYMENT_LINK' || order.status === 'PAYMENT_LINK_SENT') {
            <div class="actions">
              @if (capabilities()?.canConfirm) {
                <button type="button" class="btn btn--primary" [disabled]="busy()" (click)="change(order.id, 'confirm')">Confirm payment</button>
              }
              @if (capabilities()?.canAssignAndCancel) {
                <button type="button" class="btn danger" [disabled]="busy()" (click)="change(order.id, 'cancel')">Cancel order</button>
              }
            </div>
            @if (capabilities()?.canAssignAndCancel) {
              <form #assignmentForm="ngForm" (ngSubmit)="assign(order.id)">
                <label for="order-assignee">Assign staff member</label>
                <div class="row">
                  <app-select inputId="order-assignee" name="assignee" [(ngModel)]="assignee" required
                              [options]="assigneeOptions()" placeholder="Select staff" />
                  <button type="submit" class="btn" [disabled]="busy() || assignmentForm.invalid">Assign</button>
                </div>
              </form>
            }
          }
          @if (order.status === 'CANCELLED' && capabilities()?.canConfirm) {
            <button type="button" class="btn" [disabled]="busy()" (click)="change(order.id, 'confirm-after-cancellation')">
              Confirm payment after cancellation
            </button>
            <p class="muted">Stock is not reserved; availability will be checked again.</p>
          }
        </section>
      }
    </div>
  `,
  styleUrls: ['./admin-table.scss', './admin-table.device.scss', './admin-filters.scss'],
})export class Orders implements OnInit {
  protected readonly addressView = addressView;
  private readonly api = inject(OrdersApi);
  private readonly router = inject(Router);
  private readonly confirm = inject(ConfirmService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  readonly orders = signal<OrderSummary[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly selected = signal<Order | null>(null);
  readonly capabilities = signal<OrderCapabilities | null>(null);
  readonly assignees = signal<Assignee[]>([]);
  readonly assigneeOptions = computed(() => this.assignees().map(user => ({ value: user.id, label: user.displayName })));
  readonly error = signal('');
  readonly notice = signal('');
  readonly busy = signal(false);
  readonly liveStatus = signal('');
  readonly total = signal(0);
  readonly stats = signal<OrderStats | null>(null);
  readonly status = signal<OrderListFilter>('ALL');
  readonly mine = signal(false);
  search = '';
  private readonly searches = new Subject<string>();
  readonly statusFilters: { value: OrderListFilter; label: string; tone: string }[] = [
    { value: 'ALL', label: 'All', tone: '' },
    { value: 'OPEN', label: 'Needs action', tone: 'warn' },
    { value: 'AWAITING_PAYMENT_LINK', label: 'Awaiting payment link', tone: 'warn' },
    { value: 'PAYMENT_LINK_SENT', label: 'Payment link sent', tone: '' },
    { value: 'ORDER_CONFIRMED', label: 'Confirmed', tone: 'ok' },
    { value: 'CANCELLED', label: 'Cancelled', tone: '' },
  ];  paymentLink = '';
  assignee = '';
  private refreshTimer: ReturnType<typeof setTimeout> | undefined;
  private morePagesLoaded = false;

  async ngOnInit(): Promise<void> {
    const params = this.route.snapshot.queryParamMap;
    this.search = params.get('q') ?? '';
    this.searchText.set(this.search.trim());
    const status = params.get('status') as OrderListFilter | null;
    if (status && this.statusFilters.some(option => option.value === status)) this.status.set(status);
    this.mine.set(params.get('mine') === 'true');
    this.searches.pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef)).subscribe(text => {
      this.searchText.set(text);
      void this.load();
    });
    this.busy.set(true);    try {
      const capabilities = await this.api.capabilities();
      this.capabilities.set(capabilities);
      if (capabilities.canAssignAndCancel) this.assignees.set(await this.api.assignees());
      await this.readPage();
      this.route.queryParamMap.pipe(
        map(params => params.get('open')), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef),
      ).subscribe(id => { if (id) void this.open(id); });
      this.listen();
    } catch (error) {
      await this.showError(error);
    } finally {
      this.busy.set(false);
    }
  }

  isWhatsappLink(url: string | null): url is string {
    return !!url && url.startsWith('https://wa.me/');
  }

  private listen(): void {
    listenToOrderStream(this.destroyRef, () => void this.refresh(), message => this.liveStatus.set(message));
    this.destroyRef.onDestroy(() => clearTimeout(this.refreshTimer));
  }

  private scheduleRefresh(): void {
    clearTimeout(this.refreshTimer);
    this.refreshTimer = setTimeout(() => void this.refresh(), 500);
  }

  private async refresh(): Promise<void> {
    if (this.busy()) { this.scheduleRefresh(); return; }
    try {
      // Re-reading only the first page would drop pages the user loaded, so ask them to reload instead.
      if (this.morePagesLoaded) this.liveStatus.set('Orders have changed. Reload the page to see the latest list.');
      else await this.readPage();
      const selected = this.selected();
      if (selected) {
        try { this.selected.set(await this.api.detail(selected.id)); }
        catch (error) {
          if (error instanceof HttpErrorResponse && (error.status === 403 || error.status === 404)) {
            this.selected.set(null);
            this.notice.set('The open order is no longer available to you.');
          } else throw error;
        }
      }
    } catch (error) { await this.showError(error); }
  }

  async load(after?: string): Promise<void> {
    this.busy.set(true);
    try { await this.readPage(after); }
    catch (error) { await this.showError(error); }
    finally { this.busy.set(false); }
  }

  async open(id: string): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const order = await this.api.detail(id);
      this.selected.set(order);
      this.paymentLink = order.paymentLinkUrl ?? '';
      this.assignee = order.assignedUserId ?? '';
    } catch (error) { await this.showError(error); }
    finally { this.busy.set(false); }
  }

  async saveLink(id: string): Promise<void> {
    await this.update(() => this.api.paymentLink(id, this.paymentLink), 'Payment link saved.');
  }
  async assign(id: string): Promise<void> {
    if (!this.assignee) return;
    await this.update(() => this.api.assign(id, this.assignee), 'Order assigned.');
  }
  async change(id: string, action: 'link-sent' | 'confirm' | 'cancel' | 'confirm-after-cancellation'): Promise<void> {
    const question = action === 'confirm'
      ? { title: 'Confirm payment?', message: 'Confirm that you have verified payment. This deducts stock.',
          confirmLabel: 'Confirm payment' }
      : action === 'confirm-after-cancellation'
        ? { title: 'Confirm payment after cancellation?',
            message: 'Have you verified payment? Confirming this cancelled order checks and deducts available stock.',
            confirmLabel: 'Confirm payment' }
        : action === 'cancel'
          ? { title: 'Cancel this order?', message: 'Its stock reservation will be released.', confirmLabel: 'Cancel order',
              cancelLabel: 'Keep order', tone: 'danger' as const }
          : null;
    if (question && !(await this.confirm.ask(question))) return;
    await this.update(() => this.api.transition(id, action), 'Order updated.');
  }
  async copy(order: Order): Promise<void> {
    if (!order.paymentLinkUrl) return;
    try {
      await navigator.clipboard.writeText(`Payment link for order ${order.orderNumber}: ${order.paymentLinkUrl}`);
      this.notice.set('Payment message copied. Send it to the customer separately.');
    } catch {
      this.error.set('Could not access the clipboard. Copy the payment link manually.');
    }
  }

  private async update(request: () => Promise<Order>, notice: string): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      this.selected.set(await request());
      await this.readPage();
      this.notice.set(notice);
    } catch (error) { await this.showError(error); }
    finally { this.busy.set(false); }
  }
  readonly filtered = computed(() => this.status() !== 'ALL' || this.mine() || this.searchText() !== '');
  private readonly searchText = signal('');

  statusLabel(status: OrderStatus): string {
    return { AWAITING_PAYMENT_LINK: 'Awaiting payment link', PAYMENT_LINK_SENT: 'Payment link sent',
      ORDER_CONFIRMED: 'Confirmed', CANCELLED: 'Cancelled' }[status];
  }

  /** Count for a status chip (whole visible list, not the current search); null for "All". */
  statusCount(filter: OrderListFilter): number | null {
    const stats = this.stats();
    if (!stats) return null;
    switch (filter) {
      case 'ALL': return stats.awaitingPaymentLink + stats.paymentLinkSent + stats.confirmed + stats.cancelled;
      case 'OPEN': return stats.awaitingPaymentLink + stats.paymentLinkSent;
      case 'AWAITING_PAYMENT_LINK': return stats.awaitingPaymentLink;
      case 'PAYMENT_LINK_SENT': return stats.paymentLinkSent;
      case 'ORDER_CONFIRMED': return stats.confirmed;
      case 'CANCELLED': return stats.cancelled;
    }
  }

  onSearch(value: string): void {
    this.search = value;
    this.searches.next(value.trim());
  }

  setStatus(status: OrderListFilter): void {
    this.status.set(status);
    void this.load();
  }

  setMine(mine: boolean): void {
    this.mine.set(mine);
    void this.load();
  }

  clearFilters(): void {
    this.search = '';
    this.searchText.set('');
    this.status.set('ALL');
    this.mine.set(false);
    void this.load();
  }

  private syncUrl(): void {
    void this.router.navigate([], {
      relativeTo: this.route, replaceUrl: true, queryParamsHandling: 'merge',
      queryParams: { q: this.searchText() || null, status: this.status() === 'ALL' ? null : this.status(), mine: this.mine() || null },
    });
  }

  private async readPage(after?: string): Promise<void> {
    if (!after) this.syncUrl();
    const [page, stats] = await Promise.all([
      this.api.list({ search: this.searchText(), status: this.status(), mine: this.mine() }, after),
      after ? Promise.resolve(this.stats()) : this.api.stats(),
    ]);
    this.morePagesLoaded = !!after;
    this.orders.set(after ? [...this.orders(), ...page.items] : page.items);
    this.total.set(page.total);
    this.stats.set(stats);
    this.cursor.set(page.nextCursor);
  }
  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) await this.router.navigateByUrl('/admin/login');
    else this.error.set(errorMessage(error));
  }
}
