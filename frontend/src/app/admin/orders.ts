import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { distinctUntilChanged, map } from 'rxjs';
import { errorMessage } from './staff-api';
import { Assignee, Order, OrderCapabilities, OrderSummary, OrdersApi, listenToOrderStream } from './orders-api';

@Component({
  selector: 'app-orders',
  imports: [FormsModule, DatePipe],
  template: `
    <h1>Orders</h1>
    <p>Payment confirmation is a staff attestation; the application does not verify bank payments.</p>
    <p>Use payment links that expire no later than the reservation. Verify late payments manually; do not promise stock.</p>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (notice()) { <p role="status">{{ notice() }}</p> }
    @if (liveStatus()) { <p role="status">{{ liveStatus() }}</p> }
    @if (busy()) { <p role="status">Working...</p> }
    @for (order of orders(); track order.id) {
      <article>
        <strong>{{ order.orderNumber }}</strong>
        <span>{{ order.status }} · KWD {{ order.total }}</span>
        <button type="button" [disabled]="busy()" (click)="open(order.id)">View</button>
      </article>
    }
    @if (cursor()) {
      <button type="button" [disabled]="busy()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
    @if (selected(); as order) {
      <section>
        <h2>{{ order.orderNumber }}</h2>
        <p>{{ order.status }} · KWD {{ order.total }}</p>
        @if (order.cancellationReason === 'EXPIRED') { <p>Reservation expired; payment was not verified.</p> }
        @if (order.reservationExpiresAt) {
          <p>Reservation expires: {{ order.reservationExpiresAt | date:'medium' }}</p>
        }
        <p>Customer: {{ order.customerName }} · {{ order.customerPhone }}</p>
        @if (isWhatsappLink(order.customerWhatsappUrl)) {
          <p><a [href]="order.customerWhatsappUrl" target="_blank" rel="noopener noreferrer">
            Open WhatsApp chat with customer</a> (opens WhatsApp on this device; nothing is sent automatically)</p>
        }
        @if (order.customerEmail) { <p>Email: {{ order.customerEmail }}</p> }
        <p>Address: {{ order.address }}</p>
        @if (order.notes) { <p>Notes: {{ order.notes }}</p> }
        <ul>
          @for (item of order.items; track item.productId) {
            <li>{{ item.name }} ({{ item.sku }}) × {{ item.quantity }} — KWD {{ item.lineTotal }}</li>
          }
        </ul>
        @if (order.paymentLinkUrl) {
          <p>Payment link: {{ order.paymentLinkUrl }}</p>
          <button type="button" (click)="copy(order)">Copy payment message</button>
        }
        @if (order.status === 'AWAITING_PAYMENT_LINK') {
          <form #linkForm="ngForm" (ngSubmit)="saveLink(order.id)">
            <label for="order-link">Externally created HTTPS payment link</label>
            <input id="order-link" name="link" type="url" [(ngModel)]="paymentLink" required maxlength="2048">
            <button type="submit" [disabled]="busy() || linkForm.invalid">Save link</button>
          </form>
          <button type="button" [disabled]="busy() || !order.paymentLinkUrl"
                  (click)="change(order.id, 'link-sent')">Mark link sent</button>
        }
        @if (order.status === 'AWAITING_PAYMENT_LINK' || order.status === 'PAYMENT_LINK_SENT') {
          @if (capabilities()?.canConfirm) {
            <button type="button" [disabled]="busy()" (click)="change(order.id, 'confirm')">Confirm payment</button>
          }
          @if (capabilities()?.canAssignAndCancel) {
            <button type="button" [disabled]="busy()" (click)="change(order.id, 'cancel')">Cancel order</button>
            <form #assignmentForm="ngForm" (ngSubmit)="assign(order.id)">
              <label for="order-assignee">Assign staff member</label>
              <select id="order-assignee" name="assignee" [(ngModel)]="assignee" required>
                <option value="">Select staff</option>
                @for (user of assignees(); track user.id) { <option [value]="user.id">{{ user.displayName }}</option> }
              </select>
              <button type="submit" [disabled]="busy() || assignmentForm.invalid">Assign</button>
            </form>
          }
        }
        @if (order.status === 'CANCELLED' && capabilities()?.canConfirm) {
          <button type="button" [disabled]="busy()" (click)="change(order.id, 'confirm-after-cancellation')">
            Confirm payment after cancellation
          </button>
          <p>Stock is not reserved; availability will be checked again.</p>
        }
      </section>
    }
  `,
  styles: [`article, section { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    article { display: flex; gap: 1rem; align-items: center; flex-wrap: wrap; }
    button, input, select { margin-inline-end: .5rem; } form { margin-block: 1rem; }`],
})
export class Orders implements OnInit {
  private readonly api = inject(OrdersApi);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  readonly orders = signal<OrderSummary[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly selected = signal<Order | null>(null);
  readonly capabilities = signal<OrderCapabilities | null>(null);
  readonly assignees = signal<Assignee[]>([]);
  readonly error = signal('');
  readonly notice = signal('');
  readonly busy = signal(false);
  readonly liveStatus = signal('');
  paymentLink = '';
  assignee = '';
  private refreshTimer: ReturnType<typeof setTimeout> | undefined;
  private morePagesLoaded = false;

  async ngOnInit(): Promise<void> {
    this.busy.set(true);
    try {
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
    if ((action === 'confirm' || action === 'cancel' || action === 'confirm-after-cancellation')
        && !window.confirm(action === 'confirm'
          ? 'Confirm that you have verified payment? This deducts stock.'
          : action === 'confirm-after-cancellation'
            ? 'Have you verified payment? Confirming this cancelled order checks and deducts available stock.'
            : 'Cancel this order and release its stock reservation?')) return;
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
  private async readPage(after?: string): Promise<void> {
    const page = await this.api.list(after);
    this.morePagesLoaded = !!after;
    this.orders.set(after ? [...this.orders(), ...page.items] : page.items);
    this.cursor.set(page.nextCursor);
  }
  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) await this.router.navigateByUrl('/admin/login');
    else this.error.set(errorMessage(error));
  }
}
