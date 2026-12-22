import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ManagerMapping, ManagerSyncApi, OutboxEntry, StockEntry } from './manager-sync-api';
import { errorMessage } from './staff-api';

@Component({
  imports: [FormsModule],
  template: `
    <header class="head">
      <div>
        <p class="eyebrow">Administrator access only.</p>
        <h1>Manager.io synchronization</h1>
        @if (stockMaster()) {
          <p class="hint">Manager.io is the stock master: stock differences confirmed by two checks
            (every {{ intervalMinutes() }} min) update this store's stock automatically and are recorded in the audit log.</p>
        } @else {
          <p class="hint">Stock reconciliation only reports differences; it never changes stock in this store.</p>
        }
      </div>
      @if (enabled() !== null) {
        <span class="status" [attr.data-status]="enabled() ? 'ENABLED' : 'DISABLED'">
          {{ enabled() ? 'Sync enabled' : 'Sync disabled' }}</span>
      }
    </header>
    @if (enabled() === true) {
      <p class="hint">Confirmed orders are sent as sales invoices.
        <span class="status" [attr.data-status]="stockMaster() ? 'ENABLED' : 'PENDING'">
          {{ stockMaster() ? 'Stock: Manager.io is master' : 'Stock: report only' }}</span></p>
    }
    @else if (enabled() === false) { <p class="hint">Nothing is sent to Manager.io.</p> }
    @if (error()) { <p class="alert alert--danger" role="alert" animate.enter="fx-rise-in">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status" animate.enter="fx-rise-in">{{ notice() }}</p> }

    <div class="grid">
      <section class="panel" aria-labelledby="dead-letter-heading">
        <h2 id="dead-letter-heading">Failed invoices (dead letter) <span class="count u-mono">{{ deadLetters().length }}</span></h2>
        @if (!deadLetters().length) { <p class="muted">None.</p> }
        @for (entry of deadLetters(); track entry.id) {
          <article class="entry" animate.enter="fx-fade-in" animate.leave="fx-fade-out">
            <div>
              <strong class="u-mono">{{ entry.reference ?? entry.sourceId }}</strong>
              <p class="muted">{{ entry.attempts }} attempt(s) @if (entry.lastHttpStatus) { · HTTP {{ entry.lastHttpStatus }} }</p>
              @if (entry.lastError) { <p class="error-text u-mono">{{ entry.lastError }}</p> }
            </div>
            <button type="button" class="btn" [disabled]="loading()" (click)="retrying.set(entry)">Retry…</button>
          </article>
        }
      </section>

      <section class="panel" aria-labelledby="drift-heading">
        <h2 id="drift-heading">Stock differences <span class="count u-mono">{{ drift().length }}</span></h2>
        @if (!drift().length) { <p class="muted">None reported.</p> }
        @for (entry of drift(); track entry.productId) {
          <article class="entry">
            <div>
              <strong class="u-mono">{{ skuFor(entry.productId) }}</strong>
              <span class="status" [attr.data-status]="entry.status === 'DRIFT' ? 'DRIFT' : 'FAILED'">
                {{ entry.status === 'DRIFT' ? 'Different' : entry.status === 'RESERVED_EXCEEDS_MANAGER'
                  ? 'Reserved exceeds Manager.io' : 'Missing in Manager.io' }}</span>
              @if (entry.status === 'RESERVED_EXCEEDS_MANAGER') {
                <p class="error-text">Manager.io has fewer units than are reserved for unpaid website orders. Check the
                  shop stock and contact the affected customers before sending payment links.</p>
              }
              <p class="muted">Manager.io: <span class="u-mono">{{ entry.managerQty ?? '—' }}</span> · This store:
                <span class="u-mono">{{ entry.localQty }}</span> · since {{ entry.firstMismatchAt }}</p>
            </div>
          </article>
        }
      </section>
    </div>

    <section aria-labelledby="mapping-heading">
      <div class="mapping-head">
        <h2 id="mapping-heading">Item mappings</h2>
        <button type="button" class="btn btn--ghost" [disabled]="loading()" (click)="load()">Refresh</button>
      </div>
      <p class="hint">Keys are not verified with Manager.io. Confirm each item key against the client’s system before saving.</p>
      @if (loading()) { <p class="muted" role="status">Working...</p> }
      @if (!loading() && !items().length && !error()) { <p class="muted">No products found.</p> }
      @for (item of items(); track item.productId) {
        <article class="panel mapping">
          <div class="mapping-title">
            <h3 data-mt>{{ item.name }}</h3>
            <span class="muted u-mono">SKU: {{ item.sku }} @if (!item.active) { · Inactive }</span>
            <span class="status" [attr.data-status]="item.managerItemKey ? 'MATCH' : 'PENDING'">
              {{ item.managerItemKey ? 'Mapped' : 'Not mapped' }}</span>
          </div>
          <p class="muted">Current Manager.io key: <span class="u-mono">{{ item.managerItemKey ?? 'Not mapped' }}</span></p>
          <form #mappingForm="ngForm" (ngSubmit)="save(item)">
            <label [for]="'manager-key-' + item.productId">Manager.io item key (UUID)</label>
            <input class="u-mono" [id]="'manager-key-' + item.productId" name="key" [(ngModel)]="keys[item.productId]"
                   required maxlength="36" pattern="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}">
            <label [for]="'mapping-reason-' + item.productId">Reason for change</label>
            <input [id]="'mapping-reason-' + item.productId" name="reason" [(ngModel)]="reasons[item.productId]"
                   required maxlength="300">
            <div class="actions">
              <button type="submit" class="btn btn--primary" [disabled]="loading() || mappingForm.invalid || !reasons[item.productId]?.trim()">
                Save mapping
              </button>
              @if (item.managerItemKey) {
                <button type="button" class="btn btn--ghost" [disabled]="loading() || !reasons[item.productId]?.trim()"
                        (click)="remove(item)">Remove mapping</button>
              }
            </div>
          </form>
        </article>
      }
      @if (cursor()) {
        <button type="button" class="btn" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
      }
    </section>

    @if (retrying(); as entry) {
      <div class="backdrop" (click)="retrying.set(null)" aria-hidden="true" animate.enter="fx-fade-in" animate.leave="fx-fade-out"></div>
      <aside class="slide-over" role="dialog" aria-modal="true" aria-labelledby="retry-heading"
             animate.enter="slide-in" animate.leave="slide-out" (keydown.escape)="retrying.set(null)">
        <header>
          <h2 id="retry-heading">Retry invoice <span class="u-mono">{{ entry.reference ?? entry.sourceId }}</span></h2>
          <button type="button" class="close" (click)="retrying.set(null)" aria-label="Close">✕</button>
        </header>
        <dl>
          <div><dt>Attempts</dt><dd class="u-mono">{{ entry.attempts }}</dd></div>
          @if (entry.lastHttpStatus) { <div><dt>Last HTTP status</dt><dd class="u-mono">{{ entry.lastHttpStatus }}</dd></div> }
          @if (entry.lastError) { <div><dt>Last error</dt><dd class="u-mono error-text">{{ entry.lastError }}</dd></div> }
        </dl>
        <p class="hint">Retrying sends the same invoice key, not a duplicate.</p>
        <label [for]="'requeue-' + entry.id">Reason for retrying</label>
        <textarea [id]="'requeue-' + entry.id" rows="3" [(ngModel)]="requeueReasons[entry.id]" maxlength="300"></textarea>
        <div class="actions">
          <button type="button" class="btn btn--primary" [disabled]="loading() || !requeueReasons[entry.id]?.trim()"
                  (click)="requeue(entry)">Retry</button>
          <button type="button" class="btn btn--ghost" (click)="retrying.set(null)">Cancel</button>
        </div>
      </aside>
    }
  `,
  styleUrl: './manager-sync.scss',
})export class ManagerSync implements OnInit {
  private readonly api = inject(ManagerSyncApi);
  private readonly router = inject(Router);
  readonly items = signal<ManagerMapping[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly enabled = signal<boolean | null>(null);
  readonly stockMaster = signal(false);
  readonly intervalMinutes = signal(5);
  readonly deadLetters = signal<OutboxEntry[]>([]);
  readonly drift = signal<StockEntry[]>([]);
  readonly retrying = signal<OutboxEntry | null>(null);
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
      const [status, dead, drifted, missing, shortages] = await Promise.all([
        this.api.status(), this.api.outbox('DEAD_LETTER'),
        this.api.reconciliation('DRIFT'), this.api.reconciliation('MISSING_IN_MANAGER'),
        this.api.reconciliation('RESERVED_EXCEEDS_MANAGER'),
      ]);
      this.enabled.set(status.enabled);
      this.stockMaster.set(!!status.stockMaster);
      if (status.intervalMinutes) this.intervalMinutes.set(status.intervalMinutes);
      this.deadLetters.set(dead.items);
      this.drift.set([...shortages.items, ...drifted.items, ...missing.items]);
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
      if (this.retrying()?.id === entry.id) this.retrying.set(null);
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
