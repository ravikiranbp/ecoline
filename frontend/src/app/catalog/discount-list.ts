import { DatePipe } from '@angular/common';
import { Component, inject, input, output, signal } from '@angular/core';
import { errorMessage } from '../admin/staff-api';
import { ConfirmService } from '../shared/confirm-dialog';
import { CatalogApi, Discount } from './catalog-api';

const CHANNEL: Record<Discount['channel'], string> = { RETAIL: 'Retail', CORPORATE: 'Corporate', BOTH: 'Retail + corporate' };
const STATUS: Record<Discount['status'], string> = { RUNNING: 'Running', SCHEDULED: 'Scheduled', ENDED: 'Ended', PAUSED: 'Paused' };

/** Discount rules with pause/resume, edit and delete actions. */
@Component({
  selector: 'app-discount-list',
  imports: [DatePipe],
  template: `
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (!discounts().length) { <p class="muted">{{ emptyText() }}</p> }
    <ul class="list">
      @for (d of discounts(); track d.id) {
        <li class="item" [attr.data-status]="d.status">
          <div class="main">
            <strong class="u-mono">{{ d.kind === 'PERCENT' ? percent(d) + '% off' : 'KWD ' + d.value + ' off' }}</strong>
            <span class="status">{{ status(d) }}</span>
            @if (d.label) { <span class="label">{{ d.label }}</span> }
          </div>
          <div class="meta">
            <span data-mt>{{ d.scope === 'PRODUCT' ? (d.productName ?? 'Product') : 'Category: ' + (d.categoryName ?? '') }}</span>
            <span>{{ channel(d) }}</span>
            @if (d.startsAt || d.endsAt) {
              <span>{{ d.startsAt ? (d.startsAt | date: 'd MMM y, HH:mm') : 'Now' }} → {{ d.endsAt ? (d.endsAt | date: 'd MMM y, HH:mm') : 'No end' }}</span>
            }
          </div>
          <div class="actions">
            @if (canEdit(d)) { <button type="button" class="btn btn--ghost" (click)="edit.emit(d)" [disabled]="busy()">Edit</button> }
            <button type="button" class="btn btn--ghost" (click)="toggle(d)" [disabled]="busy()">{{ d.active ? 'Pause' : 'Resume' }}</button>
            <button type="button" class="btn btn--ghost danger" (click)="remove(d)" [disabled]="busy()">Delete</button>
          </div>
        </li>
      }
    </ul>
  `,
  styles: [`
    .list { display: grid; gap: .5rem; margin: 0; padding: 0; list-style: none; }
    .item { display: grid; gap: .3rem; padding: .7rem .85rem; border: 1px solid var(--border-hairline);
      border-radius: var(--radius-md); background: var(--bg-surface); }
    .item[data-status='ENDED'], .item[data-status='PAUSED'] { opacity: .65; }
    .main { display: flex; flex-wrap: wrap; align-items: baseline; gap: .5rem; }
    .status { padding: .05rem .45rem; border-radius: 999px; background: var(--bg-muted, rgba(127,127,127,.12)); font-size: .72rem; font-weight: 600; }
    .item[data-status='RUNNING'] .status { background: color-mix(in srgb, var(--accent-coral) 16%, transparent); color: var(--accent-coral); }
    .label { color: var(--text-secondary); font-size: .85rem; }
    .meta { display: flex; flex-wrap: wrap; gap: .25rem 1rem; color: var(--text-secondary); font-size: .8rem; }
    .actions { display: flex; flex-wrap: wrap; gap: .35rem; }
    .danger { color: var(--danger, #c0392b); }
    .muted { color: var(--text-secondary); }
  `],
})
export class DiscountList {
  private readonly api = inject(CatalogApi);
  private readonly confirm = inject(ConfirmService);
  readonly discounts = input<Discount[]>([]);
  /** Category rules are edited on the Discounts page, not inside one product. */
  readonly productOnlyEdit = input(false);
  readonly emptyText = input('No discounts yet.');
  readonly edit = output<Discount>();
  readonly changed = output<string>();
  readonly busy = signal(false);
  readonly error = signal('');

  status(d: Discount): string { return STATUS[d.status]; }
  percent(d: Discount): string { return String(Number(d.value)); }
  channel(d: Discount): string { return CHANNEL[d.channel]; }
  canEdit(d: Discount): boolean { return !this.productOnlyEdit() || d.scope === 'PRODUCT'; }

  async toggle(d: Discount): Promise<void> {
    await this.run(async () => {
      const { id, productName, categoryName, status, ...input } = d;
      await this.api.saveDiscount(id, { ...input, active: !d.active });
      return d.active ? 'Discount paused.' : 'Discount resumed.';
    });
  }

  async remove(d: Discount): Promise<void> {
    const ok = await this.confirm.ask({ title: 'Delete this discount?', message: 'Prices return to normal straight away. This is recorded in the audit log.',
      confirmLabel: 'Delete', tone: 'danger' });
    if (!ok) return;
    await this.run(async () => { await this.api.deleteDiscount(d.id); return 'Discount deleted.'; });
  }

  private async run(action: () => Promise<string>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      this.changed.emit(await action());
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
