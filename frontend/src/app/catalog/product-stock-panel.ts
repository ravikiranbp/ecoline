import { HttpClient } from '@angular/common/http';
import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { errorMessage } from '../admin/staff-api';
import { Csrf } from '../core/csrf';

interface StockItem {
  productId: string; onHand: number; reserved: number; available: number; onlineBuffer: number;
  /** External system that owns this product's stock (e.g. "Manager.io"), or null. */
  managedBy: string | null;
}

/** Product editor: staff-only stock figures, restock/correction and the online buffer (never shown to customers). */
@Component({
  selector: 'app-product-stock-panel',
  imports: [FormsModule],
  template: `
    <h3>Stock (staff only)</h3>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status">{{ notice() }}</p> }
    @if (stock(); as s) {
      <dl class="figures">
        <div><dt>On hand</dt><dd class="u-mono">{{ s.onHand }}</dd></div>
        <div><dt>Reserved</dt><dd class="u-mono">{{ s.reserved }}</dd></div>
        <div><dt>Available</dt><dd class="u-mono">{{ s.available }}</dd></div>
        <div><dt>Sellable online</dt><dd class="u-mono">{{ online(s) }}</dd></div>
      </dl>
      @if (s.managedBy) {
        <p class="managed">Stock for this product comes from <strong>{{ s.managedBy }}</strong>. Record restocks and corrections
          there (purchase or goods receipt, write-off); the website picks up the new quantity on the next sync.</p>
      } @else {
        <form #restock="ngForm" class="row" (ngSubmit)="adjust()">
          <label>Change in quantity (+ restock, − correction)
            <input class="u-mono" name="delta" type="number" step="1" [(ngModel)]="delta" required>
          </label>
          <label class="grow">Reason
            <input name="reason" [(ngModel)]="reason" maxlength="1000" required placeholder="e.g. Supplier delivery INV-2041">
          </label>
          <button type="submit" class="btn" [disabled]="restock.invalid || !delta || busy()">Apply</button>
        </form>
        @if (delta) {
          <p class="hint" [class.bad]="s.onHand + delta < s.reserved">New on hand: <span class="u-mono">{{ s.onHand + delta }}</span>
            @if (s.onHand + delta < s.reserved) { (below reserved {{ s.reserved }}: will be rejected) }</p>
        }
      }
      <form class="row" (ngSubmit)="saveBuffer()">
        <label>Hold back from website (online buffer)
          <input class="u-mono" name="buffer" type="number" min="0" step="1" [(ngModel)]="buffer" required>
        </label>
        <button type="submit" class="btn" [disabled]="busy() || buffer === s.onlineBuffer || buffer < 0">Save buffer</button>
      </form>
    }
  `,
  styles: [`
    :host { display: grid; gap: .75rem; }
    h3 { margin-block-end: 0; }
    .figures { display: grid; grid-template-columns: repeat(auto-fit, minmax(7rem, 1fr)); gap: .5rem; margin: 0; }
    .figures div { padding: .5rem .7rem; border: 1px solid var(--border-hairline); border-radius: var(--radius-md); }
    dt { color: var(--text-secondary); font-size: .75rem; }
    dd { margin: 0; font-size: 1.2rem; font-weight: 700; }
    .row { display: flex; flex-wrap: wrap; align-items: end; gap: .5rem; }
    .row label { display: grid; gap: .3rem; font-size: .85rem; }
    .grow { flex: 1 1 14rem; }
    .managed { margin: 0; padding: .6rem .8rem; border-inline-start: 3px solid var(--accent-coral); background: var(--bg-surface); }
    .hint { margin: 0; color: var(--text-secondary); font-size: .85rem; }
    .bad { color: var(--danger, #c0392b); }
  `],
})
export class ProductStockPanel {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);
  readonly productId = input.required<string>();
  readonly stock = signal<StockItem | null>(null);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  delta = 0;
  reason = '';
  buffer = 0;

  constructor() {
    effect(() => {
      const id = this.productId();
      untracked(() => void this.load(id));
    });
  }

  online(s: StockItem): number { return Math.max(s.available - s.onlineBuffer, 0); }

  async adjust(): Promise<void> {
    await this.run(async id => {
      const headers = await this.csrf.headers();
      await firstValueFrom(this.http.post(`/api/admin/inventory/${encodeURIComponent(id)}/adjustments`,
        { delta: this.delta, reason: this.reason.trim() }, { headers }));
      const message = this.delta > 0 ? `Added ${this.delta} to stock.` : `Removed ${-this.delta} from stock.`;
      this.delta = 0;
      this.reason = '';
      return message;
    });
  }

  async saveBuffer(): Promise<void> {
    await this.run(async id => {
      const headers = await this.csrf.headers();
      await firstValueFrom(this.http.put(`/api/admin/inventory/${encodeURIComponent(id)}/online-buffer`,
        { onlineBuffer: this.buffer }, { headers }));
      return 'Online buffer saved.';
    });
  }

  private async run(action: (id: string) => Promise<string>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const message = await action(this.productId());
      await this.load(this.productId());
      this.notice.set(message);
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  private async load(id: string): Promise<void> {
    try {
      const stock = await firstValueFrom(this.http.get<StockItem>(`/api/admin/inventory/${encodeURIComponent(id)}`));
      this.stock.set(stock);
      this.buffer = stock.onlineBuffer;
    } catch (error) {
      this.error.set(errorMessage(error));
    }
  }
}
