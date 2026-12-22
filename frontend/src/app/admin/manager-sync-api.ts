import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export interface ManagerMapping {
  productId: string;
  sku: string;
  name: string;
  active: boolean;
  managerItemKey: string | null;
}

export type OutboxStatus = 'PENDING' | 'IN_PROGRESS' | 'RETRY' | 'SUCCEEDED' | 'DEAD_LETTER';
export interface OutboxEntry {
  id: string; sourceId: string; reference: string | null; status: OutboxStatus; attempts: number;
  nextAttemptAt: string; lastHttpStatus: number | null; lastError: string | null; createdAt: string;
}
export type StockStatus = 'IN_SYNC' | 'SUSPECTED' | 'DRIFT' | 'MISSING_IN_MANAGER' | 'SKIPPED_PENDING_SYNC'
  | 'RESERVED_EXCEEDS_MANAGER';
/** stockMaster: Manager.io owns stock and confirmed differences update this store every intervalMinutes. */
export interface SyncStatus { enabled: boolean; stockMaster: boolean; intervalMinutes: number }
export interface StockEntry {
  productId: string; managerItemKey: string; managerQty: string | number | null; localQty: number;
  status: StockStatus; consecutiveMismatches: number; firstMismatchAt: string | null; lastCheckedAt: string;
}
export interface Page<T> { items: T[]; nextCursor: string | null }

@Injectable({ providedIn: 'root' })
export class ManagerSyncApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  list(after?: string): Promise<{ items: ManagerMapping[]; nextCursor: string | null }> {
    return firstValueFrom(this.http.get<{ items: ManagerMapping[]; nextCursor: string | null }>(
      '/api/admin/manager-sync/mappings', { params: after ? { after } : {} }));
  }

  async save(productId: string, managerItemKey: string, expectedManagerItemKey: string | null,
             reason: string): Promise<ManagerMapping> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.put<ManagerMapping>(
      `/api/admin/manager-sync/mappings/${encodeURIComponent(productId)}`,
      { managerItemKey, expectedManagerItemKey, reason }, { headers }));
  }

  async remove(productId: string, expectedManagerItemKey: string, reason: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete<void>(
      `/api/admin/manager-sync/mappings/${encodeURIComponent(productId)}`,
      { headers, body: { expectedManagerItemKey, reason } }));
  }

  status(): Promise<SyncStatus> {
    return firstValueFrom(this.http.get<SyncStatus>('/api/admin/manager-sync/status'));
  }

  outbox(status?: OutboxStatus): Promise<Page<OutboxEntry>> {
    return firstValueFrom(this.http.get<Page<OutboxEntry>>('/api/admin/manager-sync/outbox',
      { params: status ? { status } : {} }));
  }

  reconciliation(status?: StockStatus): Promise<Page<StockEntry>> {
    return firstValueFrom(this.http.get<Page<StockEntry>>('/api/admin/manager-sync/reconciliation',
      { params: status ? { status } : {} }));
  }

  async requeue(id: string, reason: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.post<void>(
      `/api/admin/manager-sync/outbox/${encodeURIComponent(id)}/requeue`, { reason }, { headers }));
  }
}
