import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { HttpErrorResponse } from '@angular/common/http';
import { CustomerApi } from '../customer/customer-api';
import { Cart, CartApi, OrderReceipt, isMissingCart } from './cart-api';
import { CartStore } from './cart-store';

@Component({
  selector: 'app-cart',
  imports: [RouterLink, FormsModule, DatePipe],
  template: `
    <header class="page-head">
      <div>
        <p class="eyebrow">Pay via Link</p>
        <h1>Retail cart</h1>
        <p class="hint">Items in your cart are not reserved. Stock is checked when you make changes.</p>
      </div>
      <a class="btn" routerLink="/">Continue shopping</a>
    </header>

    @if (error()) { <p class="alert alert--danger" role="alert" animate.enter="fx-rise-in">{{ error() }}</p> }
    @if (sessionExpired()) {
      <p class="alert"><a routerLink="/account/login">Sign in or continue as a guest</a>.</p>
    }
    @if (mergeWarning()) { <p class="alert alert--warn" role="alert">{{ mergeWarning() }}</p> }
    @if (loading()) { <p class="hint" role="status">Loading cart...</p> }

    @if (receipt(); as order) {
      <section class="ticket" [attr.data-status]="order.status" aria-labelledby="ticket-number" animate.enter="fx-rise-in">
        <p class="sr-only" role="status">Order {{ order.orderNumber }}: {{ order.status }}.</p>
        <header class="ticket-head">
          <span class="ticket-brand">EuroLine</span>
          <span class="badge badge--coral">Pay via Link</span>
        </header>
        <div class="ticket-main">
          <div>
            <span class="ticket-label">Order</span>
            <strong id="ticket-number" class="ticket-number u-mono" translate="no">{{ order.orderNumber }}</strong>
          </div>
          <div class="ticket-status">
            <span class="ticket-label">Status</span>
            <span class="status-chip u-mono" [attr.data-status]="order.status">{{ order.status }}</span>
          </div>
        </div>
        @if (order.status === 'CANCELLED') {
          <p class="ticket-cancelled">This order was cancelled.</p>
        } @else {
          <ol class="steps" aria-label="Order progress">
            <li class="done"><span class="step-dot" aria-hidden="true"></span>Placed</li>
            <li [class.done]="order.status !== 'AWAITING_PAYMENT_LINK'" [class.current]="order.status === 'AWAITING_PAYMENT_LINK'">
              <span class="step-dot" aria-hidden="true"></span>Payment link</li>
            <li [class.done]="order.status === 'ORDER_CONFIRMED'" [class.current]="order.status === 'PAYMENT_LINK_SENT'">
              <span class="step-dot" aria-hidden="true"></span>Confirmed</li>
          </ol>
        }
        <div class="perforation" aria-hidden="true"></div>
        <div class="ticket-stub">
          @if (order.reservationExpiresAt) {
            <div class="countdown">
              <span class="ticket-label">Time left</span>
              <strong class="u-mono" translate="no">{{ countdown(order.reservationExpiresAt) }}</strong>
            </div>
            <p>Stock is reserved until {{ order.reservationExpiresAt | date:'medium' }}. Contact staff before paying after expiry.</p>
          }
          @if (order.status !== 'CANCELLED') {
            <p>Staff will prepare your payment link and verify payment manually.</p>
          }
          @if (isWhatsappLink(order.whatsappUrl)) {
            <a class="whatsapp" [href]="order.whatsappUrl" target="_blank" rel="noopener noreferrer">
              Message us on WhatsApp about order {{ order.orderNumber }}</a>
          }
        </div>
      </section>
    }

    @if (!loading() && !receipt() && !cart()?.items?.length) {
      <div class="empty">
        <p>Your cart is empty.</p>
        <a class="btn btn--primary" routerLink="/">Continue shopping</a>
      </div>
    }

    @if (cart(); as current) {
      @if (current.mergeWarning) { <p class="alert alert--warn" role="alert">{{ current.mergeWarning }}</p> }
      @if (current.items.length) {
        <div class="cart-layout">
          <section class="items" aria-label="Your cart">
            <div class="items-head">
              <h2>Your cart</h2>
              <button type="button" class="btn btn--ghost" [disabled]="loading()" (click)="reload()">Refresh prices and stock</button>
            </div>
            @for (item of current.items; track item.productId) {
              <article class="line" [class.unavailable]="!item.purchasable" animate.enter="fx-rise-in">
                <div class="line-info">
                  <h3 data-mt>{{ item.name }}</h3>
                  @if (item.sku) { <p class="sku u-mono">SKU {{ item.sku }}</p> }
                  @if (item.unitPrice; as price) { <p class="unit u-mono">KWD {{ price }} each</p> }
                  @if (!item.purchasable) { <p class="warning" role="status">Unavailable at this quantity. Available: {{ item.available }}.</p> }
                  <div class="stock-bar" aria-hidden="true">
                    <span [style.transform]="'scaleX(' + stockRatio(item.quantity, item.available) + ')'"
                          [class.full]="item.quantity >= item.available"></span>
                  </div>
                </div>
                <div class="line-controls">
                  <label [for]="'quantity-' + item.productId">Quantity</label>
                  <div class="qty-row">
                    <input #quantity [id]="'quantity-' + item.productId" type="number" min="1" max="1000000"
                           step="1" [value]="item.quantity" class="u-mono">
                    <button type="button" class="btn" [disabled]="loading()"
                            (click)="update(current.id, item.productId, quantity.valueAsNumber)">Update</button>
                    <button type="button" class="btn btn--ghost" [disabled]="loading()" (click)="remove(current.id, item.productId)">Remove</button>
                  </div>
                  @if (item.lineTotal; as total) { <p class="line-total u-mono">Line total: KWD {{ total }}</p> }
                </div>
              </article>
            }
          </section>

          <aside class="summary">
            <h2>Request a payment link</h2>
            @if (current.total; as total) { <p class="total u-mono"><strong>Total: KWD {{ total }}</strong></p> }
            @else { <p class="warning">Total unavailable until unavailable products are removed.</p> }
            <p class="hint">If you are not signed in, you may <a routerLink="/account/login">sign in</a> or continue as a guest.</p>
            <p class="hint">Submitting temporarily reserves available stock. Staff must verify payment manually.
              If a reservation expires, contact staff before paying.</p>
            <form #checkoutForm="ngForm" (ngSubmit)="checkout(current.id, current.total, current.quote)">
              <label for="checkout-name">Name</label>
              <input id="checkout-name" name="name" [(ngModel)]="checkoutDetails.name" maxlength="200" required>
              <label for="checkout-phone">Phone</label>
              <input id="checkout-phone" name="phone" type="tel" [(ngModel)]="checkoutDetails.phone" maxlength="30" required>
              <label for="checkout-email">Email (optional)</label>
              <input id="checkout-email" name="email" type="email" email [(ngModel)]="checkoutDetails.email" maxlength="254">
              <label for="checkout-address">Delivery address</label>
              <textarea id="checkout-address" name="address" [(ngModel)]="checkoutDetails.address" maxlength="2000" required></textarea>
              <label for="checkout-notes">Notes (optional)</label>
              <textarea id="checkout-notes" name="notes" [(ngModel)]="checkoutDetails.notes" maxlength="2000"></textarea>
              <label class="consent"><input name="consent" type="checkbox" [(ngModel)]="checkoutDetails.whatsappConsent" required>
                I agree to receive WhatsApp messages about this order.</label>
              <button type="submit" class="btn btn--primary pay"
                      [disabled]="checkoutForm.invalid || loading() || !current.total || !current.quote">Pay via Link</button>
            </form>
          </aside>
        </div>
      }
    }
  `,
  styleUrl: './cart.scss',
})
export class CartPage implements OnInit {
  private readonly api = inject(CartApi);
  private readonly customers = inject(CustomerApi);
  private readonly store = inject(CartStore);
  readonly cart = signal<Cart | null>(null);
  readonly error = signal('');
  readonly sessionExpired = signal(false);
  readonly loading = signal(false);
  readonly receipt = signal<OrderReceipt | null>(null);
  readonly mergeWarning = signal('');
  checkoutDetails = { name: '', phone: '', email: '', address: '', notes: '', whatsappConsent: false };
  /** Current time, ticking once a second for the reservation countdown on the order ticket. */
  readonly now = signal(Date.now());

  constructor() {
    const timer = setInterval(() => this.now.set(Date.now()), 1000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  countdown(expiresAt: string): string {
    const seconds = Math.floor((Date.parse(expiresAt) - this.now()) / 1000);
    if (!(seconds > 0)) return 'Expired';
    const hours = Math.floor(seconds / 3600);
    const pad = (value: number) => String(value).padStart(2, '0');
    return (hours ? hours + ':' : '') + pad(Math.floor(seconds / 60) % 60) + ':' + pad(seconds % 60);
  }

  /** Share of available stock already in the cart, for the remaining-stock bar (0..1). */
  stockRatio(quantity: number, available: number): number {
    return available > 0 ? Math.min(1, quantity / available) : 1;
  }

  async ngOnInit(): Promise<void> {
    this.loading.set(true);
    try {
      const pendingText = sessionStorage.getItem('euroline-pending-checkout');
      if (pendingText) {
        const pending: unknown = JSON.parse(pendingText);
        if (!this.isPendingCheckout(pending)) throw new Error('Invalid pending checkout state');
        try {
          this.receipt.set(await this.api.receipt(pending.cartId, pending.key));
          this.clearPending(pending.cartId);
          return;
        } catch (error) {
          if (!isMissingCart(error)) throw error;
        }
      }
      try {
        await this.customers.me();
        const prepared = await this.api.prepare();
        this.mergeWarning.set(prepared.mergeWarning ?? '');
      } catch (error) {
        if (!(error instanceof HttpErrorResponse && error.status === 401)) throw error;
      }
      this.apply(await this.api.current());
    } catch (error) {
      if (!isMissingCart(error)) this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  isWhatsappLink(url: string | null): url is string {
    return !!url && url.startsWith('https://wa.me/');
  }

  /** Keeps the header badge and drawer in step with this page. */
  private apply(cart: Cart | null): void {
    this.cart.set(cart);
    this.store.set(cart);
  }

  async update(cartId: string, productId: string, quantity: number): Promise<void> {
    if (!Number.isInteger(quantity) || quantity < 1 || quantity > 1_000_000) {
      this.error.set('Enter a whole quantity between 1 and 1000000.');
      return;
    }
    await this.change(() => this.api.update(cartId, productId, quantity));
  }

  async remove(cartId: string, productId: string): Promise<void> {
    await this.change(() => this.api.remove(cartId, productId));
  }

  async reload(): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try { this.apply(await this.api.current()); }
    catch (error) { this.showError(error); }
    finally { this.loading.set(false); }
  }

  async checkout(cartId: string, expectedTotal: string | null, expectedQuote: string | null): Promise<void> {
    if (expectedTotal === null || expectedQuote === null) {
      this.error.set('Remove unavailable products before checkout.');
      return;
    }
    this.loading.set(true);
    this.error.set('');
    try {
      const storageKey = `euroline-checkout-${cartId}`;
      let key = sessionStorage.getItem(storageKey);
      if (!key) {
        key = crypto.randomUUID();
        sessionStorage.setItem(storageKey, key);
      }
      sessionStorage.setItem('euroline-pending-checkout', JSON.stringify({ cartId, key }));
      const receipt = await this.api.checkout(cartId, key, {
        ...this.checkoutDetails, email: this.checkoutDetails.email.trim() || null, expectedTotal, expectedQuote,
      });
      this.receipt.set(receipt);
      this.apply(null);
      this.clearPending(cartId);
    } catch (error) {
      this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  private isPendingCheckout(value: unknown): value is { cartId: string; key: string } {
    if (typeof value !== 'object' || value === null || !('cartId' in value) || !('key' in value)) return false;
    return typeof value.cartId === 'string' && typeof value.key === 'string'
      && /^[0-9a-f-]{36}$/i.test(value.cartId) && /^[0-9a-f-]{36}$/i.test(value.key);
  }

  private clearPending(cartId: string): void {
    sessionStorage.removeItem(`euroline-checkout-${cartId}`);
    sessionStorage.removeItem('euroline-pending-checkout');
  }

  private async change(request: () => Promise<Cart>): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      this.apply(await request());
    } catch (error) {
      this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  private showError(error: unknown): void {
    if (error instanceof HttpErrorResponse && error.status === 401) this.sessionExpired.set(true);
    this.error.set(errorMessage(error));
  }
}
