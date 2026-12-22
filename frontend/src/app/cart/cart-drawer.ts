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
                @if (item.unitPrice) { <span class="unit u-mono">KWD {{ item.unitPrice }} each</span> }
                @if (!item.purchasable) {
                  <span class="warning" role="status">
                    @if (item.available > 0) { Only {{ item.available }} available. } @else { Out of stock. }
                  </span>
                }
                <div class="stock-bar" aria-hidden="true">
                  <span [style.transform]="'scaleX(' + stockRatio(item) + ')'"></span>
                </div>
                <div class="stepper">
                  <button type="button" [disabled]="busy() || item.quantity <= 1"
                          (click)="change(cart, item, item.quantity - 1)"
                          [attr.aria-label]="'Decrease quantity of ' + item.name">−</button>
                  <span class="qty u-mono" aria-live="polite">@for (q of [item.quantity]; track q) {<span class="qty-value" animate.enter="qty-bump">{{ q }}</span>}</span>
                  <button type="button" [disabled]="busy() || item.quantity >= item.available"
                          (click)="change(cart, item, item.quantity + 1)"
                          [attr.aria-label]="'Increase quantity of ' + item.name">+</button>
                  <button type="button" class="link" [disabled]="busy()" (click)="remove(cart, item)">Remove</button>
                </div>
              </li>
            }
          </ul>
          @if (cart.items.length) {
            @if (cart.total) { <p class="total"><span>Total</span> <strong class="u-mono" translate="no">KWD {{ cart.total }}</strong></p> }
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
    .drawer { position: fixed; inset-block: 0; inset-inline-end: 0; inline-size: min(26rem, 100%); z-index: 21;
      padding: 1.25rem; overflow-y: auto; color: var(--text-primary);
      background: rgb(33 33 37 / 80%); backdrop-filter: blur(20px) saturate(140%); -webkit-backdrop-filter: blur(20px) saturate(140%);
      border-inline-start: 1px solid var(--border-hairline); border-block-start: 2px solid var(--accent-coral);
      box-shadow: -2px 0 24px rgb(0 0 0 / 40%); }
    header { display: flex; justify-content: space-between; align-items: center; }
    header h2 { margin: 0; font-family: var(--font-display, inherit); }
    header button { background: none; border: 1px solid var(--border-hairline); color: var(--text-secondary); border-radius: 999px;
      inline-size: 2rem; block-size: 2rem; cursor: pointer; transition: var(--transition-interactive); }
    header button:hover { color: var(--text-primary); border-color: var(--accent-coral); transform: rotate(calc(90deg * var(--motion))); }
    ul { list-style: none; padding-inline-start: 0; }
    li { display: grid; gap: .35rem; padding-block: .85rem; border-block-end: 1px solid var(--border-hairline); }
    .unit { color: var(--text-secondary); font-size: .85rem; }
    .stock-bar { block-size: 3px; border-radius: 999px; background: var(--border-hairline); overflow: hidden; }
    .stock-bar span { display: block; block-size: 100%; background: var(--accent-coral); transform-origin: left center;
      transition: transform var(--duration-slow) var(--ease-out); }
    :host-context([dir="rtl"]) .stock-bar span { transform-origin: right center; }
    .stepper { display: flex; align-items: center; gap: .5rem; }
    .stepper button:not(.link) { min-inline-size: 2rem; block-size: 2rem; border-radius: .4rem; cursor: pointer;
      background: rgb(255 255 255 / 4%); border: 1px solid var(--border-hairline); color: var(--text-primary); transition: var(--transition-interactive); }
    .stepper button:not(.link):hover:not(:disabled) { border-color: var(--accent-coral); }
    .stepper button:disabled { opacity: .4; cursor: not-allowed; }
    .qty { display: inline-grid; min-inline-size: 1.75rem; text-align: center; }
    .qty-bump { animation: qty-bump var(--duration-base) var(--ease-spring, var(--ease-out)) backwards; }
    @keyframes qty-bump { from { opacity: 0; transform: translateY(calc(-6px * var(--motion))) scale(1.25); } }
    .link { margin-inline-start: auto; background: none; border: none; color: var(--accent-coral); text-decoration: underline; cursor: pointer; }
    .warning { color: var(--status-warn); }
    .hint { color: var(--text-secondary); font-size: .9rem; }
    .total { display: flex; justify-content: space-between; align-items: baseline; font-weight: 600; }
    .total strong { font-size: 1.25rem; color: var(--text-primary); }
    .checkout { display: block; text-align: center; padding: .8rem; background: var(--accent-coral); color: var(--ink-on-accent);
      border-radius: .5rem; text-decoration: none; font-weight: 600; transition: var(--transition-interactive); }
    .checkout:hover { filter: brightness(1.08); transform: translateY(calc(-1px * var(--motion))); }
    .checkout.disabled { pointer-events: none; opacity: .5; }

    /* Phone: bottom sheet above the tab bar. */
    :host-context([data-device='phone']) .backdrop { z-index: var(--z-overlay); }
    :host-context([data-device='phone']) .drawer {
      inset-block: auto 0; inset-inline: 0; inline-size: 100%; max-block-size: 85dvh; z-index: var(--z-drawer);
      padding-block: 1.75rem calc(1.25rem + env(safe-area-inset-bottom)); border-inline-start: 0;
      border-radius: 20px 20px 0 0; box-shadow: 0 -8px 32px rgb(0 0 0 / 45%); }
    :host-context([data-device='phone']) .drawer::before { content: ''; position: absolute; inset-block-start: .6rem;
      inset-inline-start: 50%; inline-size: 2.5rem; block-size: 4px; margin-inline-start: -1.25rem;
      border-radius: 999px; background: var(--border-strong); }
    :host-context([data-device='phone']) .drawer-in { animation-name: sheet-in; }
    :host-context([data-device='phone']) .drawer-out { animation-name: sheet-out; }
    :host-context([data-device='phone']) .stepper button:not(.link) { min-inline-size: 44px; block-size: 44px; }
    :host-context([data-device='phone']) .checkout { padding: 1rem; font-size: 1rem; }
    @keyframes sheet-in { from { transform: translateY(calc(100% * var(--motion))); } }
    @keyframes sheet-out { to { transform: translateY(calc(100% * var(--motion))); opacity: .6; } }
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

  stockRatio(item: CartItem): number {
    return item.available > 0 ? Math.min(1, item.quantity / item.available) : 1;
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
