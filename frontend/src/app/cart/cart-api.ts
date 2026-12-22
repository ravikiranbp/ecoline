import type { DeliveryAddress } from './checkout-form';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export interface CartItem {
  productId: string; sku: string; name: string; quantity: number;
  unitPrice: string | null; lineTotal: string | null; available: number; purchasable: boolean;
}
export interface Cart { id: string; items: CartItem[]; total: string | null; quote: string | null; mergeWarning: string | null }
export interface CheckoutRequest {
  name: string; phone: string; email: string | null; notes: string;
  /** Free-text address (older clients); the checkout form sends the structured delivery address. */
  address?: string;
  delivery?: DeliveryAddress;
  expectedTotal: string; expectedQuote: string; whatsappConsent: boolean;
}
export interface OrderReceipt {
  id: string; orderNumber: string; status: string; reservationExpiresAt: string | null; whatsappUrl: string | null;
}

@Injectable({ providedIn: 'root' })
export class CartApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  current(): Promise<Cart> {
    return firstValueFrom(this.http.get<Cart>('/api/carts/current'));
  }

  async prepare(): Promise<{ id: string; mergeWarning: string | null }> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.post<{ id: string; mergeWarning: string | null }>('/api/carts', {}, { headers }));
  }

  async add(productId: string): Promise<Cart> {
    const headers = await this.csrf.headers();
    const cart = await firstValueFrom(this.http.post<{ id: string; mergeWarning: string | null }>('/api/carts', {}, { headers }));
    const updated = await firstValueFrom(this.http.post<Cart>(
      `/api/carts/${encodeURIComponent(cart.id)}/items/${encodeURIComponent(productId)}`,
      { quantity: 1 }, { headers }));
    return { ...updated, mergeWarning: cart.mergeWarning };
  }

  async update(cartId: string, productId: string, quantity: number): Promise<Cart> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.put<Cart>(
      `/api/carts/${encodeURIComponent(cartId)}/items/${encodeURIComponent(productId)}`,
      { quantity }, { headers }));
  }

  async remove(cartId: string, productId: string): Promise<Cart> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.delete<Cart>(
      `/api/carts/${encodeURIComponent(cartId)}/items/${encodeURIComponent(productId)}`, { headers }));
  }

  async checkout(cartId: string, key: string, input: CheckoutRequest): Promise<OrderReceipt> {
    const headers = (await this.csrf.headers()).set('Idempotency-Key', key);
    return firstValueFrom(this.http.post<OrderReceipt>(
      `/api/carts/${encodeURIComponent(cartId)}/checkout`, input, { headers }));
  }

  receipt(cartId: string, key: string): Promise<OrderReceipt> {
    return firstValueFrom(this.http.get<OrderReceipt>(
      `/api/carts/${encodeURIComponent(cartId)}/checkout-receipt`,
      { headers: { 'Idempotency-Key': key } }));
  }
}

export function isMissingCart(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 404;
}
