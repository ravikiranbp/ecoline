import { Component, effect, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { Cart, CartApi, CartItem } from './cart-api';
import { CartStore } from './cart-store';

@Component({
  selector: 'app-cart-drawer',
  imports: [RouterLink],
  template: `
    @if (store.open()) {
      <div class="backdrop" (click)="close()" aria-hidden="true" animate.enter="fx-fade-in" animate.leave="fx-fade-out"></div>
      <aside class="drawer" animate.enter="drawer-in" animate.leave="drawer-out" role="dialog" aria-modal="true" aria-labelledby="cart-drawer-title"
             (keydown.escape)="close()">
        <header>
          <h2 id="cart-drawer-title">Your cart</h2>
          <button type="button" (click)="close()" aria-label="Close cart">✕</button>
        </header>
        <p class="hint">Items are not reserved until you request a payment link.</p>
        @if (error()) { <p role="alert">{{ error() }}</p> }
        @if (store.loading() || busy()) { <p role="status">Updating...</p> }
        @if (store.cart(); as cart) {
          @if (!cart.items.length) { <p>Your cart is empty.</p> }
          <ul>
            @for (item of cart.items; track item.productId) {
              <li>
                <strong data-mt>{{ item.name }}</strong>
                @if (item.unitPrice) { <span>KWD {{ item.unitPrice }} each</span> }
                @if (!item.purchasable) {
                  <span class="warning" role="status">
                    @if (item.available > 0) { Only {{ item.available }} available. } @else { Out of stock. }
                  </span>
                }
                <div class="stepper">
                  <button type="button" [disabled]="busy() || item.quantity <= 1"
                          (click)="change(cart, item, item.quantity - 1)"
                          [attr.aria-label]="'Decrease quantity of ' + item.name">−</button>
                  <span aria-live="polite">{{ item.quantity }}</span>
                  <button type="button" [disabled]="busy() || item.quantity >= item.available"
                          (click)="change(cart, item, item.quantity + 1)"
                          [attr.aria-label]="'Increase quantity of ' + item.name">+</button>
                  <button type="button" class="link" [disabled]="busy()" (click)="remove(cart, item)">Remove</button>
                </div>
              </li>
            }
          </ul>
          @if (cart.items.length) {
            @if (cart.total) { <p class="total">Total: KWD {{ cart.total }}</p> }
            @else { <p class="warning">Remove unavailable items to see the total.</p> }
            <a class="checkout" routerLink="/cart" (click)="close()"
               [class.disabled]="!cart.total">Checkout · Pay via Link</a>
          }
        } @else if (!store.loading()) {
          <p>Your cart is empty.</p>
        }
      </aside>
    }
  `,
  styles: [`
    .backdrop { position: fixed; inset: 0; background: rgb(0 0 0 / 35%); z-index: 20; }
    :host-context([dir="rtl"]) .drawer { box-shadow: 2px 0 12px rgb(0 0 0 / 20%); --slide: -1; }
    .drawer { --slide: 1; }
    .drawer-in { animation: drawer-in var(--duration-slow) var(--ease-out) backwards; }
    .drawer-out { animation: drawer-out var(--duration-base) var(--ease-in-out) forwards; }
    @keyframes drawer-in { from { opacity: 0; transform: translateX(calc(100% * var(--slide) * var(--motion))); } }
    @keyframes drawer-out { to { opacity: 0; transform: translateX(calc(100% * var(--slide) * var(--motion))); } }
    li { transition: opacity var(--duration-base) var(--ease-out); }
    .drawer { position: fixed; inset-block: 0; inset-inline-end: 0; inline-size: min(26rem, 100%);
      background: var(--bg-surface); z-index: 21; padding: 1.25rem; overflow-y: auto; box-shadow: -2px 0 12px rgb(0 0 0 / 20%); }
    header { display: flex; justify-content: space-between; align-items: center; }
    ul { list-style: none; padding-inline-start: 0; }
    li { display: grid; gap: .25rem; padding-block: .75rem; border-block-end: 1px solid var(--border-hairline); }
    .stepper { display: flex; align-items: center; gap: .5rem; }
    .stepper button { min-inline-size: 2rem; }
    .link { margin-inline-start: auto; background: none; border: none; color: var(--accent-coral); text-decoration: underline; }
    .warning { color: var(--status-warn); }
    .hint { color: var(--text-secondary); font-size: .9rem; }
    .total { font-weight: 700; }
    .checkout { display: block; text-align: center; padding: .75rem; background: var(--accent-coral); color: var(--ink-on-accent);
      border-radius: .4rem; text-decoration: none; }
    .checkout.disabled { pointer-events: none; opacity: .5; }
  `],
})
export class CartDrawer {
  readonly store = inject(CartStore);
  private readonly api = inject(CartApi);
  readonly busy = signal(false);
  readonly error = signal('');

  constructor() {
    effect(() => {
      if (this.store.open()) void this.store.refresh().catch(error => this.error.set(errorMessage(error)));
    });
  }

  close(): void {
    this.store.open.set(false);
    this.error.set('');
  }

  async change(cart: Cart, item: CartItem, quantity: number): Promise<void> {
    await this.run(() => this.api.update(cart.id, item.productId, quantity));
  }

  async remove(cart: Cart, item: CartItem): Promise<void> {
    await this.run(() => this.api.remove(cart.id, item.productId));
  }

  private async run(request: () => Promise<Cart>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      this.store.set(await request());
    } catch (error) {
      this.error.set(errorMessage(error));
      await this.store.refresh().catch(() => undefined);
    } finally {
      this.busy.set(false);
    }
  }
}
