import { Injectable, inject, signal } from '@angular/core';
import { Cart, CartApi, isMissingCart } from './cart-api';

/** Shared retail-cart state for the header badge and cart drawer. Stock is not reserved until checkout. */
@Injectable({ providedIn: 'root' })
export class CartStore {
  private readonly api = inject(CartApi);
  readonly cart = signal<Cart | null>(null);
  readonly open = signal(false);
  readonly loading = signal(false);

  count(): number {
    return this.cart()?.items.reduce((sum, item) => sum + item.quantity, 0) ?? 0;
  }

  set(cart: Cart | null): void {
    this.cart.set(cart);
  }

  async refresh(): Promise<void> {
    this.loading.set(true);
    try {
      this.cart.set(await this.api.current());
    } catch (error) {
      if (isMissingCart(error)) this.cart.set(null);
      else throw error;
    } finally {
      this.loading.set(false);
    }
  }
}
