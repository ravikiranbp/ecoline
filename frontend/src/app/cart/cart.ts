import { Component, OnInit, inject, signal } from '@angular/core';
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
    <h1>Retail cart</h1>
    <p>Items in your cart are not reserved. Stock is checked when you make changes.</p>
    <p><a routerLink="/">Continue shopping</a></p>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (sessionExpired()) {
      <p><a routerLink="/account/login">Sign in or continue as a guest</a>.</p>
    }
    @if (mergeWarning()) { <p role="alert">{{ mergeWarning() }}</p> }
    @if (loading()) { <p role="status">Loading cart...</p> }
    @if (receipt(); as order) {
      <p role="status">Order {{ order.orderNumber }}: {{ order.status }}.</p>
      @if (order.reservationExpiresAt) {
        <p>Stock is reserved until {{ order.reservationExpiresAt | date:'medium' }}. Contact staff before paying after expiry.</p>
      }
      <p>Staff will prepare your payment link and verify payment manually.</p>
      @if (isWhatsappLink(order.whatsappUrl)) {
        <p><a class="whatsapp" [href]="order.whatsappUrl" target="_blank" rel="noopener noreferrer">
          Message us on WhatsApp about order {{ order.orderNumber }}</a></p>
      }
    }
    @if (!loading() && !receipt() && !cart()?.items?.length) { <p>Your cart is empty.</p> }
    @if (cart(); as current) {
      @if (current.mergeWarning) { <p role="alert">{{ current.mergeWarning }}</p> }
      <button type="button" [disabled]="loading()" (click)="reload()">Refresh prices and stock</button>
      @for (item of current.items; track item.productId) {
        <article>
          <h2 data-mt>{{ item.name }}</h2>
          @if (item.sku) { <p>SKU {{ item.sku }}</p> }
          @if (item.unitPrice; as price) { <p>KWD {{ price }} each</p> }
          @if (!item.purchasable) { <p role="status">Unavailable at this quantity. Available: {{ item.available }}.</p> }
          <label [for]="'quantity-' + item.productId">Quantity</label>
          <input #quantity [id]="'quantity-' + item.productId" type="number" min="1" max="1000000"
                 step="1" [value]="item.quantity">
          <button type="button" [disabled]="loading()"
                  (click)="update(current.id, item.productId, quantity.valueAsNumber)">Update</button>
          <button type="button" [disabled]="loading()" (click)="remove(current.id, item.productId)">Remove</button>
          @if (item.lineTotal; as total) { <p>Line total: KWD {{ total }}</p> }
        </article>
      }
      @if (current.total; as total) { <p><strong>Total: KWD {{ total }}</strong></p> }
      @else { <p>Total unavailable until unavailable products are removed.</p> }
      @if (current.items.length) {
        <h2>Request a payment link</h2>
        <p>If you are not signed in, you may <a routerLink="/account/login">sign in</a> or continue as a guest.</p>
        <p>Submitting temporarily reserves available stock. Staff must verify payment manually.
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
          <label><input name="consent" type="checkbox" [(ngModel)]="checkoutDetails.whatsappConsent" required>
            I agree to receive WhatsApp messages about this order.</label>
          <button type="submit" [disabled]="checkoutForm.invalid || loading() || !current.total || !current.quote">Pay via Link</button>
        </form>
      }
    }
  `,
  styles: [`article { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    .whatsapp { display: inline-block; padding-block: .6rem; padding-inline: 1rem; background: #128c4a; color: #fff;
      border-radius: .4rem; text-decoration: none; }
    article input { max-inline-size: 7rem; margin-inline: .5rem; } button { margin-inline-end: .5rem; }
    form { display: grid; gap: .5rem; max-inline-size: 35rem; } textarea { min-block-size: 5rem; }`],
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
