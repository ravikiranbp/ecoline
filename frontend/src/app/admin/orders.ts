import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { distinctUntilChanged, map } from 'rxjs';
import { errorMessage } from './staff-api';
import { ConfirmService } from '../shared/confirm-dialog';
import { UiSelect } from '../shared/ui-select';
import { Assignee, Order, OrderCapabilities, OrderSummary, OrdersApi, listenToOrderStream } from './orders-api';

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

    <div class="layout" [class.has-detail]="!!selected()">
      <div class="table-wrap" [attr.aria-busy]="busy()">
        <table>
          <thead><tr><th scope="col">Order</th><th scope="col">Status</th><th scope="col" class="num">Total</th>
            <th scope="col">Placed</th><th scope="col"><span class="sr-only">Actions</span></th></tr></thead>
          <tbody>
            @for (order of orders(); track order.id) {
              <tr [class.active]="selected()?.id === order.id" animate.enter="fx-fade-in">
                <td class="u-mono">{{ order.orderNumber }}</td>
                <td data-label="Status"><span class="status" [attr.data-status]="order.status">{{ order.status }}</span></td>
                <td class="num u-mono" data-label="Total" translate="no">KWD {{ order.total }}</td>
                <td class="muted" data-label="Placed">{{ order.createdAt | date:'short' }}</td>
                <td class="end"><button type="button" class="btn btn--ghost" [disabled]="busy()" (click)="open(order.id)">View</button></td>
              </tr>
            } @empty {
              <tr><td colspan="5" class="muted">{{ busy() ? 'Working...' : 'No orders yet.' }}</td></tr>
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
          <p class="detail-meta"><span class="status" [attr.data-status]="order.status">{{ order.status }}</span>
            <strong class="u-mono" translate="no">KWD {{ order.total }}</strong></p>
          @if (busy()) { <p class="muted" role="status">Working...</p> }
          @if (order.cancellationReason === 'EXPIRED') { <p class="alert alert--warn">Reservation expired; payment was not verified.</p> }
          @if (order.reservationExpiresAt) {
            <p class="muted">Reservation expires: {{ order.reservationExpiresAt | date:'medium' }}</p>
          }
          <dl class="facts">
            <div><dt>Customer</dt><dd>{{ order.customerName }} · <span class="u-mono">{{ order.customerPhone }}</span></dd></div>
            @if (order.customerEmail) { <div><dt>Email</dt><dd>{{ order.customerEmail }}</dd></div> }
            <div><dt>Address</dt><dd>{{ order.address }}</dd></div>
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
  styleUrls: ['./admin-table.scss', './admin-table.device.scss'],
})export class Orders implements OnInit {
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
