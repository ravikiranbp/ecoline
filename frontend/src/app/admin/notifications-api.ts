import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export type NotificationStatus =
  'PENDING' | 'IN_PROGRESS' | 'RETRY' | 'DELIVERED' | 'DEAD_LETTER' | 'UNCERTAIN' | 'CANCELLED';

export interface Notification {
  id: string;
  orderId: string;
  orderNumber: string;
  recipientKind: 'CUSTOMER' | 'STAFF';
  eventType: string;
  status: NotificationStatus;
  attempts: number;
  nextRetryAt: string | null;
  createdAt: string;
}

@Injectable({ providedIn: 'root' })
export class NotificationsApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  list(status: NotificationStatus | '', after?: string): Promise<{ items: Notification[]; nextCursor: string | null }> {
    const params: Record<string, string> = {};
    if (status) params['status'] = status;
    if (after) params['after'] = after;
    return firstValueFrom(this.http.get<{ items: Notification[]; nextCursor: string | null }>(
      '/api/admin/notifications', { params }));
  }

  async cancel(id: string, reason: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.post<void>(
      `/api/admin/notifications/${encodeURIComponent(id)}/cancel`, { reason }, { headers }));
  }
}
