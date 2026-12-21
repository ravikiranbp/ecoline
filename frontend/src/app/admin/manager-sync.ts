import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ManagerMapping, ManagerSyncApi, OutboxEntry, StockEntry } from './manager-sync-api';
import { errorMessage } from './staff-api';

@Component({
  imports: [FormsModule],
  template: `
    <h1>Manager.io synchronization</h1>
    <p>Administrator access only.
      @if (enabled() === true) { Sync is <strong>enabled</strong>: confirmed orders are sent as sales invoices. }
      @else if (enabled() === false) { Sync is <strong>disabled</strong>; nothing is sent to Manager.io. }
    </p>
    <p>Stock reconciliation only reports differences; it never changes stock in this store.</p>

    <section aria-labelledby="dead-letter-heading">
      <h2 id="dead-letter-heading">Failed invoices (dead letter)</h2>
      @if (!deadLetters().length) { <p>None.</p> }
      @for (entry of deadLetters(); track entry.id) {
        <article>
          <p><strong>{{ entry.reference ?? entry.sourceId }}</strong> · {{ entry.attempts }} attempt(s)
            @if (entry.lastHttpStatus) { · HTTP {{ entry.lastHttpStatus }} }</p>
          @if (entry.lastError) { <p>{{ entry.lastError }}</p> }
          <label [for]="'requeue-' + entry.id">Reason for retrying</label>
          <input [id]="'requeue-' + entry.id" [(ngModel)]="requeueReasons[entry.id]" maxlength="300">
          <button type="button" [disabled]="loading() || !requeueReasons[entry.id]?.trim()"
                  (click)="requeue(entry)">Retry</button>
        </article>
      }
    </section>

    <section aria-labelledby="drift-heading">
      <h2 id="drift-heading">Stock differences</h2>
      @if (!drift().length) { <p>None reported.</p> }
      @for (entry of drift(); track entry.productId) {
        <article>
          <p><strong>{{ skuFor(entry.productId) }}</strong> · {{ entry.status === 'DRIFT' ? 'Different' : 'Missing in Manager.io' }}</p>
          <p>Manager.io: {{ entry.managerQty ?? '—' }} · This store: {{ entry.localQty }}
            · since {{ entry.firstMismatchAt }}</p>
        </article>
      }
    </section>

    <h2>Item mappings</h2>
    <p>Keys are not verified with Manager.io. Confirm each item key against the client’s system before saving.</p>
    <button type="button" [disabled]="loading()" (click)="load()">Refresh</button>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (notice()) { <p role="status">{{ notice() }}</p> }
    @if (loading()) { <p role="status">Working...</p> }
    @if (!loading() && !items().length && !error()) { <p>No products found.</p> }
    @for (item of items(); track item.productId) {
      <article>
        <h2>{{ item.name }}</h2>
        <p>SKU: {{ item.sku }} @if (!item.active) { · Inactive }</p>
        <p>Current Manager.io key: {{ item.managerItemKey ?? 'Not mapped' }}</p>
        <form #mappingForm="ngForm" (ngSubmit)="save(item)">
          <label [for]="'manager-key-' + item.productId">Manager.io item key (UUID)</label>
          <input [id]="'manager-key-' + item.productId" name="key" [(ngModel)]="keys[item.productId]"
                 required maxlength="36" pattern="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}">
          <label [for]="'mapping-reason-' + item.productId">Reason for change</label>
          <input [id]="'mapping-reason-' + item.productId" name="reason" [(ngModel)]="reasons[item.productId]"
                 required maxlength="300">
          <button type="submit" [disabled]="loading() || mappingForm.invalid || !reasons[item.productId]?.trim()">
            Save mapping
          </button>
          @if (item.managerItemKey) {
            <button type="button" [disabled]="loading() || !reasons[item.productId]?.trim()"
                    (click)="remove(item)">Remove mapping</button>
          }
        </form>
      </article>
    }
    @if (cursor()) {
      <button type="button" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    section { margin-block-end: 1.5rem; }
    form { display: grid; gap: .5rem; max-inline-size: 35rem; }`],
})
export class ManagerSync implements OnInit {
  private readonly api = inject(ManagerSyncApi);
  private readonly router = inject(Router);
  readonly items = signal<ManagerMapping[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly enabled = signal<boolean | null>(null);
  readonly deadLetters = signal<OutboxEntry[]>([]);
  readonly drift = signal<StockEntry[]>([]);
  keys: Record<string, string> = {};
  reasons: Record<string, string> = {};
  requeueReasons: Record<string, string> = {};

  ngOnInit(): void {
    void this.load();
    void this.loadSync();
  }

  skuFor(productId: string): string {
    return this.items().find(item => item.productId === productId)?.sku ?? productId;
  }

  async loadSync(): Promise<void> {
    try {
      const [status, dead, drifted, missing] = await Promise.all([
        this.api.status(), this.api.outbox('DEAD_LETTER'),
        this.api.reconciliation('DRIFT'), this.api.reconciliation('MISSING_IN_MANAGER'),
      ]);
      this.enabled.set(status.enabled);
      this.deadLetters.set(dead.items);
      this.drift.set([...drifted.items, ...missing.items]);
    } catch (error) {
      await this.showError(error);
    }
  }

  async requeue(entry: OutboxEntry): Promise<void> {
    const reason = this.requeueReasons[entry.id]?.trim();
    if (!reason) return;
    this.loading.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await this.api.requeue(entry.id, reason);
      delete this.requeueReasons[entry.id];
      this.notice.set('Invoice queued for another attempt. Retrying sends the same invoice key, not a duplicate.');
      await this.loadSync();
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await this.api.list(after);
      this.items.set(after ? [...this.items(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
      for (const item of page.items) this.keys[item.productId] = item.managerItemKey ?? '';
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  async save(item: ManagerMapping): Promise<void> {
    const reason = this.reasons[item.productId]?.trim();
    const key = this.keys[item.productId]?.trim();
    if (!reason || !key) return;
    await this.change(item.productId, async () => {
      const saved = await this.api.save(item.productId, key, item.managerItemKey, reason);
      this.items.update(items => items.map(row => row.productId === item.productId ? saved : row));
      this.keys[item.productId] = saved.managerItemKey ?? '';
    });
  }

  async remove(item: ManagerMapping): Promise<void> {
    const reason = this.reasons[item.productId]?.trim();
    if (!reason || !item.managerItemKey) return;
    const expectedKey = item.managerItemKey;
    await this.change(item.productId, async () => {
      await this.api.remove(item.productId, expectedKey, reason);
      this.items.update(items => items.map(row =>
        row.productId === item.productId ? { ...row, managerItemKey: null } : row));
      this.keys[item.productId] = '';
    });
  }

  private async change(productId: string, request: () => Promise<void>): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await request();
      delete this.reasons[productId];
      this.notice.set('Mapping updated. Existing invoices are not resent automatically.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      await this.router.navigateByUrl('/admin/login');
    } else {
      this.error.set(errorMessage(error));
    }
  }
}
