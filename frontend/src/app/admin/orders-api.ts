import { HttpClient } from '@angular/common/http';
import { DestroyRef, Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export type OrderStatus = 'AWAITING_PAYMENT_LINK' | 'PAYMENT_LINK_SENT' | 'ORDER_CONFIRMED' | 'CANCELLED';
export interface OrderSummary {
  id: string; orderNumber: string; status: OrderStatus; assignedUserId: string | null;
  total: string; createdAt: string; customerName: string; customerPhone: string;
}
export interface OrderItem {
  productId: string; sku: string; name: string; quantity: number; unitPrice: string; lineTotal: string;
}
export interface Order extends OrderSummary {
  customerName: string; customerPhone: string; customerEmail: string | null;
  address: string; notes: string; paymentLinkUrl: string | null; reservationExpiresAt: string | null;
  cancellationReason: 'UNKNOWN' | 'STAFF_CANCELLED' | 'EXPIRED' | null;
  items: OrderItem[];
  customerWhatsappUrl: string | null;
}
export interface OrderStats {
  awaitingPaymentLink: number; paymentLinkSent: number; confirmed: number; cancelled: number;
  confirmedToday: number; revenueToday: string;
}
export interface OrderPage { items: OrderSummary[]; total: number; nextCursor: string | null }
/** Staff order list filter; OPEN = awaiting a payment link or payment. */
export type OrderListFilter = 'ALL' | 'OPEN' | OrderStatus;
export interface OrderQuery { search: string; status: OrderListFilter; mine: boolean }
export interface OrderCapabilities { role: string; canAssignAndCancel: boolean; canConfirm: boolean }
export interface Assignee { id: string; displayName: string }
export interface OrderReminder {
  orderId: string; orderNumber: string; status: 'AWAITING_PAYMENT_LINK' | 'PAYMENT_LINK_SENT';
  reminderAt: string; reservationExpiresAt: string;
}
export interface ReminderPage { items: OrderReminder[]; nextCursor: string | null }

/**
 * Subscribes to the staff order stream (SSE). Events carry no order data; callers re-read through the role-checked
 * API. Returns false when EventSource is unavailable (e.g. tests); the stream closes when the caller is destroyed.
 */
export function listenToOrderStream(destroyRef: DestroyRef, onChange: () => void,
                                    onStatus: (message: string) => void): boolean {
  if (typeof EventSource === 'undefined') return false;
  const source = new EventSource('/api/admin/orders/stream');
  let timer: ReturnType<typeof setTimeout> | undefined;
  const changed = () => { clearTimeout(timer); timer = setTimeout(onChange, 500); };
  source.addEventListener('ready', () => { onStatus(''); changed(); });
  source.addEventListener('orders-changed', changed);
  source.onerror = () => onStatus(source.readyState === EventSource.CLOSED
    ? 'Live updates stopped. Reload the page to resume.'
    : 'Live updates interrupted; reconnecting...');
  destroyRef.onDestroy(() => { source.close(); clearTimeout(timer); });
  return true;
}

@Injectable({ providedIn: 'root' })
export class OrdersApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  list(query: OrderQuery, after?: string): Promise<OrderPage> {
    const params: Record<string, string> = { search: query.search, status: query.status, mine: String(query.mine) };
    if (after) params['after'] = after;
    return firstValueFrom(this.http.get<OrderPage>('/api/admin/orders', { params }));
  }
  recent(): Promise<OrderSummary[]> {
    return firstValueFrom(this.http.get<OrderSummary[]>('/api/admin/orders/recent'));
  }
  stats(): Promise<OrderStats> {
    return firstValueFrom(this.http.get<OrderStats>('/api/admin/orders/stats'));
  }
  detail(id: string): Promise<Order> {
    return firstValueFrom(this.http.get<Order>(`/api/admin/orders/${encodeURIComponent(id)}`));
  }
  reminders(after?: string): Promise<ReminderPage> {
    return firstValueFrom(this.http.get<ReminderPage>('/api/admin/order-reminders', {
      params: after ? { after } : {},
    }));
  }
  capabilities(): Promise<OrderCapabilities> {
    return firstValueFrom(this.http.get<OrderCapabilities>('/api/admin/orders/capabilities'));
  }
  assignees(): Promise<Assignee[]> {
    return firstValueFrom(this.http.get<Assignee[]>('/api/admin/orders/assignees'));
  }
  async assign(id: string, userId: string): Promise<Order> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.post<Order>(`/api/admin/orders/${encodeURIComponent(id)}/assignment`,
      { userId }, { headers }));
  }
  async paymentLink(id: string, url: string): Promise<Order> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.put<Order>(`/api/admin/orders/${encodeURIComponent(id)}/payment-link`,
      { url }, { headers }));
  }
  async transition(id: string, action: 'link-sent' | 'confirm' | 'cancel' | 'confirm-after-cancellation'): Promise<Order> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.post<Order>(
      `/api/admin/orders/${encodeURIComponent(id)}/${action}`, {}, { headers }));
  }
}
