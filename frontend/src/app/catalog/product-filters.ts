import { Component, computed, effect, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Channel, Facets, NO_FILTERS, ProductFilters, activeFilterCount } from './catalog-api';

/** Storefront filter controls. Emits a new filter object on every change; the catalog reloads results. */
@Component({
  selector: 'app-product-filters',
  imports: [FormsModule],
  template: `
    <div class="filters">
      <div class="filters-head">
        <h2>Filters</h2>
        @if (activeCount()) { <button type="button" class="link" (click)="change.emit(none)">Clear all</button> }
      </div>

      @if (channel() === 'RETAIL') {
        <fieldset>
          <legend>Price (KWD)</legend>
          <form class="price" (ngSubmit)="applyPrice()">
            <label class="sr-only" for="filter-min-price">Minimum price</label>
            <input id="filter-min-price" name="min" inputmode="decimal" [(ngModel)]="minPrice"
                   [placeholder]="facets()?.minPrice ?? 'Min'" maxlength="13">
            <span aria-hidden="true">–</span>
            <label class="sr-only" for="filter-max-price">Maximum price</label>
            <input id="filter-max-price" name="max" inputmode="decimal" [(ngModel)]="maxPrice"
                   [placeholder]="facets()?.maxPrice ?? 'Max'" maxlength="13">
            <button type="submit" class="btn">Go</button>
          </form>
          @if (priceError()) { <p class="error" role="alert">{{ priceError() }}</p> }
        </fieldset>
      }

      @if (facets()?.ratings?.length) {
        <fieldset>
          <legend>Customer rating</legend>
          @for (option of facets()!.ratings; track option.minRating) {
            <button type="button" class="rating-option" [class.selected]="value().minRating === option.minRating"
                    [attr.aria-pressed]="value().minRating === option.minRating"
                    (click)="update({ minRating: value().minRating === option.minRating ? null : option.minRating })">
              <span class="stars" aria-hidden="true">{{ '★'.repeat(option.minRating) }}<span class="dim">{{ '★'.repeat(5 - option.minRating) }}</span></span>
              <span>{{ option.minRating }}★ &amp; up</span>
            </button>
          }
        </fieldset>
      }

      @if (channel() === 'RETAIL' && facets()?.inStock !== null && facets()?.inStock !== undefined) {
        <fieldset>
          <legend>Availability</legend>
          <label class="check">
            <input type="checkbox" [checked]="value().inStock" (change)="update({ inStock: !value().inStock })">
            In stock only
          </label>
        </fieldset>
      }

      @if (facets()?.brands?.length) {
        <fieldset>
          <legend>Brand</legend>
          @for (brand of facets()!.brands; track brand.value) {
            <label class="check">
              <input type="checkbox" [checked]="value().brands.includes(brand.value)" (change)="toggleBrand(brand.value)">
              <span>{{ brand.value }}</span><span class="count">{{ brand.count }}</span>
            </label>
          }
        </fieldset>
      }

      @for (facet of facets()?.attributes ?? []; track facet.name) {
        <fieldset>
          <legend data-mt>{{ facet.name }}</legend>
          @for (option of expanded().has(facet.name) ? facet.values : facet.values.slice(0, 5); track option.value) {
            <label class="check">
              <input type="checkbox" [checked]="isSelected(facet.name, option.value)" (change)="toggleAttribute(facet.name, option.value)">
              <span data-mt>{{ option.value }}</span><span class="count">{{ option.count }}</span>
            </label>
          }
          @if (facet.values.length > 5) {
            <button type="button" class="link" (click)="toggleExpanded(facet.name)">
              {{ expanded().has(facet.name) ? 'Show less' : 'Show more' }}</button>
          }
        </fieldset>
      }
    </div>
  `,
  styles: [`
    .filters { display: grid; gap: 0.25rem; }
    .filters-head { display: flex; justify-content: space-between; align-items: center; margin-block-end: 0.25rem; }
    h2 { margin: 0; font-size: 0.8rem; letter-spacing: 0.12em; text-transform: uppercase; color: var(--text-muted); }
    fieldset { display: grid; gap: 0.2rem; min-inline-size: 0; margin: 0; padding-block: 0.75rem; padding-inline: 0; border: 0;
      border-block-start: 1px solid var(--border-hairline); }
    legend { padding: 0 0 0.35rem; color: var(--text-primary); font-size: 0.85rem; font-weight: 600; }
    .price { display: flex; align-items: center; gap: 0.4rem; }
    .price input { flex: 1 1 0; inline-size: 0; min-inline-size: 0; padding: 0.45rem 0.55rem; border: 1px solid var(--border-strong);
      border-radius: var(--radius-sm); background: var(--bg-void); color: var(--text-primary); font: inherit; }
    .price .btn { flex: none; min-block-size: 2.2rem; padding-inline: 0.75rem; }
    .check { display: flex; align-items: center; gap: 0.55rem; min-block-size: 2rem; color: var(--text-secondary);
      font-size: 0.88rem; cursor: pointer; }
    .check:hover { color: var(--text-primary); }
    .check input { flex: none; inline-size: 1rem; block-size: 1rem; margin: 0; accent-color: var(--accent-coral); }
    .check span:not(.count) { min-inline-size: 0; overflow-wrap: anywhere; }
    .count { flex: none; margin-inline-start: auto; color: var(--text-muted); font-size: 0.75rem; }
    .rating-option { display: flex; align-items: center; gap: 0.5rem; min-block-size: 2rem; padding-inline: 0.4rem;
      border: 1px solid transparent; border-radius: var(--radius-sm); background: none; color: var(--text-secondary);
      font: inherit; font-size: 0.85rem; text-align: start; cursor: pointer; transition: var(--transition-interactive); }
    .rating-option:hover { color: var(--text-primary); background: var(--bg-surface-elevated); }
    .rating-option.selected { color: var(--text-primary); border-color: var(--accent-coral); background: var(--accent-coral-subtle); }
    .stars { color: var(--accent-coral); letter-spacing: 0.05em; }
    .dim { color: var(--border-strong); }
    .link { justify-self: start; padding: 0.2rem 0; border: 0; background: none; color: var(--accent-coral);
      font: inherit; font-size: 0.8rem; text-decoration: underline; cursor: pointer; }
    .error { margin: 0.25rem 0 0; color: var(--status-danger); font-size: 0.8rem; }
    :host-context([data-device='phone']) .check, :host-context([data-device='phone']) .rating-option,
    :host-context([data-device='tablet']) .check, :host-context([data-device='tablet']) .rating-option { min-block-size: 44px; }
    :host-context([data-device='phone']) .price input { font-size: 16px; padding-block: 0.6rem; }
  `],
})
export class ProductFiltersPanel {
  readonly facets = input<Facets | null>(null);
  readonly value = input<ProductFilters>(NO_FILTERS);
  readonly channel = input<Channel>('RETAIL');
  readonly change = output<ProductFilters>();
  readonly none = NO_FILTERS;
  readonly activeCount = computed(() => activeFilterCount(this.value()));
  readonly expanded = signal(new Set<string>());
  readonly priceError = signal('');
  minPrice = '';
  maxPrice = '';

  constructor() {
    // Keep the price inputs in sync when filters change elsewhere (chips, "Clear all", URL).
    effect(() => {
      const value = this.value();
      this.minPrice = value.minPrice ?? '';
      this.maxPrice = value.maxPrice ?? '';
    });
  }

  update(patch: Partial<ProductFilters>): void {
    this.change.emit({ ...this.value(), ...patch });
  }

  toggleBrand(brand: string): void {
    const brands = this.value().brands;
    this.update({ brands: brands.includes(brand) ? brands.filter(item => item !== brand) : [...brands, brand] });
  }

  isSelected(name: string, value: string): boolean {
    return this.value().attributes[name]?.includes(value) ?? false;
  }

  toggleAttribute(name: string, value: string): void {
    const current = this.value().attributes[name] ?? [];
    const next = current.includes(value) ? current.filter(item => item !== value) : [...current, value];
    const attributes = { ...this.value().attributes };
    if (next.length) attributes[name] = next; else delete attributes[name];
    this.update({ attributes });
  }

  toggleExpanded(name: string): void {
    this.expanded.update(set => {
      const next = new Set(set);
      if (next.has(name)) next.delete(name); else next.add(name);
      return next;
    });
  }

  applyPrice(): void {
    const parse = (text: string): string | null | undefined => {
      const value = text.trim();
      if (!value) return null;
      return /^\d{1,9}(\.\d{1,3})?$/.test(value) ? Number(value).toFixed(3) : undefined;
    };
    const min = parse(this.minPrice);
    const max = parse(this.maxPrice);
    if (min === undefined || max === undefined) { this.priceError.set('Enter prices such as 25 or 25.500.'); return; }
    if (min && max && Number(min) > Number(max)) { this.priceError.set('Minimum price is above the maximum.'); return; }
    this.priceError.set('');
    this.update({ minPrice: min, maxPrice: max });
  }
}
