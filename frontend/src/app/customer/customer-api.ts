import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export interface CustomerProfile { id: string; displayName: string; email: string | null; phone: string | null }
export interface CustomerOrderSummary {
  id: string; orderNumber: string; status: string; total: string; createdAt: string;
}
export interface CustomerOrderPage { items: CustomerOrderSummary[]; nextCursor: string | null }
export interface CustomerOrder extends CustomerOrderSummary {
  customerName: string; customerPhone: string; customerEmail: string | null; address: string; notes: string;
  reservationExpiresAt: string | null;
  items: { productId: string; sku: string; name: string; quantity: number; unitPrice: string; lineTotal: string }[];
}

@Injectable({ providedIn: 'root' })
export class CustomerApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  me(): Promise<CustomerProfile> {
    return firstValueFrom(this.http.get<CustomerProfile>('/api/customer/me'));
  }
  async login(identifier: string, password: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.post<void>('/api/customer/session', { identifier, password }, { headers }));
  }
  async logout(): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete<void>('/api/customer/session', { headers }));
  }
  async changePassword(currentPassword: string, newPassword: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.put<void>('/api/customer/password', { currentPassword, newPassword }, { headers }));
  }
  orders(after?: string): Promise<CustomerOrderPage> {
    return firstValueFrom(this.http.get<CustomerOrderPage>('/api/customer/orders', {
      params: after ? { after } : {},
    }));
  }
  order(id: string): Promise<CustomerOrder> {
    return firstValueFrom(this.http.get<CustomerOrder>(`/api/customer/orders/${encodeURIComponent(id)}`));
  }
}
