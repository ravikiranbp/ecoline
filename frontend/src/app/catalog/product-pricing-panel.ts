import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { errorMessage } from '../admin/staff-api';
import { CatalogApi, Discount, Price, TierPrice } from './catalog-api';
import { DiscountForm } from './discount-form';
import { DiscountList } from './discount-list';

/** Product editor: current price after discounts per tier, and this product's discounts. */
@Component({
  selector: 'app-product-pricing-panel',
  imports: [DiscountForm, DiscountList],
  template: `
    <h3>Discounts and price after discount</h3>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status">{{ notice() }}</p> }
    @if (tiers().length) {
      <table class="tiers">
        <thead><tr><th scope="col">Tier</th><th scope="col">List price (MRP)</th><th scope="col">Customers pay now</th></tr></thead>
        <tbody>
          @for (tier of tiers(); track tier.channel + tier.minQuantity) {
            <tr>
              <td>{{ tier.channel === 'RETAIL' ? 'Retail' : 'Corporate' }} · {{ tier.minQuantity }}+</td>
              <td class="u-mono">KWD {{ tier.listPrice }}</td>
              <td class="u-mono" [class.sale]="tier.unitPrice !== tier.listPrice">KWD {{ tier.unitPrice }}
                @if (tier.discountLabel) { <span class="muted">({{ tier.discountLabel }})</span> }</td>
            </tr>
          }
        </tbody>
      </table>
      <p class="hint">Shows saved prices. Save the product first if you changed the list prices above.</p>
    }
    @if (editing(); as current) {
      <app-discount-form [productId]="productId()" [discount]="current === 'new' ? null : current"
                         [listPrices]="previewPrices()" (saved)="done('Discount saved.')" (cancelled)="editing.set(null)" />
    } @else {
      <button type="button" class="btn" (click)="open('new')">Add discount for this product</button>
    }
    <app-discount-list [discounts]="discounts()" [productOnlyEdit]="true" (edit)="open($event)" (changed)="done($event)"
                       emptyText="No discounts apply to this product. Category-wide sales are managed on the Discounts page." />
  `,
  styles: [`
    :host { display: grid; gap: .75rem; }
    h3 { margin-block-end: 0; }
    .tiers { inline-size: 100%; border-collapse: collapse; font-size: .9rem; }
    .tiers th, .tiers td { padding: .4rem .5rem; border-block-end: 1px solid var(--border-hairline); text-align: start; }
    .sale { color: var(--accent-coral); font-weight: 700; }
    .muted, .hint { color: var(--text-secondary); font-weight: 400; }
    .hint { margin: 0; font-size: .8rem; }
    .btn { justify-self: start; }
  `],
})
export class ProductPricingPanel {
  private readonly api = inject(CatalogApi);
  readonly productId = input.required<string>();
  /** The editor's current list prices, for the live preview while creating a discount. */
  readonly prices = input<Price[]>([]);
  /** Changes whenever the product is saved, to reload current prices. */
  readonly version = input(0);
  readonly tiers = signal<TierPrice[]>([]);
  readonly discounts = signal<Discount[]>([]);
  readonly editing = signal<Discount | 'new' | null>(null);
  readonly error = signal('');
  readonly notice = signal('');

  constructor() {
    effect(() => {
      this.productId();
      this.version();
      untracked(() => void this.load());
    });
  }

  previewPrices(): { channel: Price['channel']; label: string; price: string }[] {
    return this.prices().filter(price => /^\d+\.\d{3}$/.test(price.unitPrice))
      .map(price => ({ channel: price.channel, label: `${price.channel === 'RETAIL' ? 'Retail' : 'Corporate'} ${price.minQuantity}+`, price: price.unitPrice }));
  }

  open(target: Discount | 'new'): void {
    this.editing.set(null);
    setTimeout(() => this.editing.set(target));
  }

  async done(message: string): Promise<void> {
    this.editing.set(null);
    await this.load();
    this.notice.set(message);
  }

  private async load(): Promise<void> {
    this.error.set('');
    this.notice.set('');
    try {
      const id = this.productId();
      const [tiers, discounts] = await Promise.all([this.api.pricing(id), this.api.discounts(id)]);
      this.tiers.set(tiers);
      this.discounts.set(discounts);
    } catch (error) {
      this.error.set(errorMessage(error));
    }
  }
}
