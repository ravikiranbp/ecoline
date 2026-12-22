import { Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { errorMessage } from '../admin/staff-api';
import { SelectOption, UiSelect } from '../shared/ui-select';
import { CatalogApi, Discount, DiscountInput, DiscountKind, Visibility } from './catalog-api';

/** Create or edit one discount rule, with a live "price after discount" preview. */
@Component({
  selector: 'app-discount-form',
  imports: [FormsModule, UiSelect],
  template: `
    <form #form="ngForm" class="discount-form" (ngSubmit)="save()">
      @if (!productId()) {
        <label>Category (includes its subcategories)
          <app-select name="category" [(ngModel)]="draft.categoryId" [options]="categories()" placeholder="Select a category" required />
        </label>
      }
      <div class="row">
        <label>Type
          <app-select name="kind" [(ngModel)]="draft.kind" [options]="kindOptions" ariaLabel="Discount type" />
        </label>
        <label>{{ draft.kind === 'PERCENT' ? 'Percent off' : 'KWD off per unit' }}
          <input class="u-mono" name="value" [(ngModel)]="draft.value" required inputmode="decimal"
                 pattern="(0|[1-9][0-9]{0,8})(\\.[0-9]{1,3})?">
        </label>
        <label>Channel
          <app-select name="channel" [(ngModel)]="draft.channel" [options]="channelOptions" ariaLabel="Channel" />
        </label>
      </div>
      <label>Label shown to customers (optional)
        <input name="label" [(ngModel)]="draft.label" maxlength="60" placeholder="e.g. Eid offer">
      </label>
      <div class="row">
        <label>Starts (optional)
          <input type="datetime-local" name="startsAt" [(ngModel)]="startsAt">
        </label>
        <label>Ends (optional)
          <input type="datetime-local" name="endsAt" [(ngModel)]="endsAt">
        </label>
      </div>
      <label class="check"><input type="checkbox" name="active" [(ngModel)]="draft.active"> Active</label>
      @if (previews().length) {
        <ul class="preview" aria-live="polite">
          @for (row of previews(); track row.label) {
            <li><span>{{ row.label }}</span> <s class="u-mono">KWD {{ row.list }}</s> → <strong class="u-mono">KWD {{ row.after }}</strong></li>
          }
        </ul>
        <p class="hint">If several discounts apply, customers get the lowest price.</p>
      }
      @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
      <div class="actions">
        <button type="submit" class="btn btn--primary" [disabled]="form.invalid || saving()">
          {{ discount() ? 'Save discount' : 'Add discount' }}</button>
        <button type="button" class="btn btn--ghost" (click)="cancelled.emit()" [disabled]="saving()">Cancel</button>
      </div>
    </form>
  `,
  styles: [`
    .discount-form { display: grid; gap: .75rem; padding: 1rem; border: 1px solid var(--border-hairline);
      border-radius: var(--radius-lg); background: var(--bg-surface); }
    label { display: grid; gap: .3rem; font-size: .85rem; }
    .check { display: flex; align-items: center; gap: .5rem; }
    .row { display: grid; grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr)); gap: .75rem; }
    .preview { margin: 0; padding-inline-start: 1.1rem; font-size: .9rem; }
    .preview s { color: var(--text-muted); }
    .preview strong { color: var(--accent-coral); }
    .hint { margin: 0; color: var(--text-secondary); font-size: .8rem; }
    .actions { display: flex; flex-wrap: wrap; gap: .5rem; }
  `],
})
export class DiscountForm implements OnInit {
  private readonly api = inject(CatalogApi);
  /** Fixes the rule to one product (product editor); otherwise the rule applies to a category. */
  readonly productId = input<string | null>(null);
  readonly categories = input<SelectOption<string>[]>([]);
  readonly discount = input<Discount | null>(null);
  /** List prices to preview, e.g. [{ label: 'Retail', price: '50.000' }]. */
  readonly listPrices = input<{ channel: 'RETAIL' | 'CORPORATE'; label: string; price: string }[]>([]);
  readonly saved = output<Discount>();
  readonly cancelled = output<void>();
  readonly saving = signal(false);
  readonly error = signal('');

  readonly kindOptions: SelectOption<DiscountKind>[] = [
    { value: 'PERCENT', label: 'Percentage' }, { value: 'AMOUNT', label: 'Fixed amount (KWD)' }];
  readonly channelOptions: SelectOption<Visibility>[] = [
    { value: 'RETAIL', label: 'Retail website' }, { value: 'CORPORATE', label: 'Corporate prices' },
    { value: 'BOTH', label: 'Retail and corporate' }];

  draft: DiscountInput = {
    scope: 'CATEGORY', productId: null, categoryId: null, channel: 'RETAIL', kind: 'PERCENT', value: '',
    label: null, startsAt: null, endsAt: null, active: true,
  };
  startsAt = '';
  endsAt = '';

  previews(): { label: string; list: string; after: string }[] {
    return this.listPrices().filter(row => this.draft.channel === 'BOTH' || row.channel === this.draft.channel).map(row => ({ label: row.label, list: row.price, after: discounted(row.price, this.draft) }))
      .filter((row): row is { label: string; list: string; after: string } => row.after !== null);
  }

  ngOnInit(): void {
    const existing = this.discount();
    if (existing) {
      this.draft = { scope: existing.scope, productId: existing.productId, categoryId: existing.categoryId,
        channel: existing.channel, kind: existing.kind, value: existing.value, label: existing.label,
        startsAt: existing.startsAt, endsAt: existing.endsAt, active: existing.active, version: existing.version };
      this.startsAt = toLocalInput(existing.startsAt);
      this.endsAt = toLocalInput(existing.endsAt);
    }
    if (this.productId()) {
      this.draft.scope = 'PRODUCT';
      this.draft.productId = this.productId();
    }
  }

  async save(): Promise<void> {
    this.saving.set(true);
    this.error.set('');
    try {
      const body: DiscountInput = {
        ...this.draft,
        productId: this.draft.scope === 'PRODUCT' ? this.draft.productId : null,
        categoryId: this.draft.scope === 'CATEGORY' ? this.draft.categoryId : null,
        label: this.draft.label?.trim() || null,
        startsAt: fromLocalInput(this.startsAt),
        endsAt: fromLocalInput(this.endsAt),
      };
      this.saved.emit(await this.api.saveDiscount(this.discount()?.id ?? null, body));
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally {
      this.saving.set(false);
    }
  }
}

/** Price after one discount rule, mirroring the server (percent rounded to fils; never below zero). */
export function discounted(list: string, rule: Pick<DiscountInput, 'kind' | 'value'>): string | null {
  const price = Math.round(Number(list) * 1000);
  const value = Number(rule.value);
  if (!Number.isFinite(price) || !rule.value || !Number.isFinite(value) || value <= 0) return null;
  const fils = rule.kind === 'PERCENT'
    ? Math.round(price * (100 - Math.min(value, 100)) / 100)
    : Math.max(price - Math.round(value * 1000), 0);
  return (fils / 1000).toFixed(3);
}

function toLocalInput(iso: string | null): string {
  if (!iso) return '';
  const date = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function fromLocalInput(value: string): string | null {
  return value ? new Date(value).toISOString() : null;
}
