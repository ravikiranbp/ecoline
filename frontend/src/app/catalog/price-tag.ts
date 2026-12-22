import { Component, input } from '@angular/core';
import { PriceInfo } from './product-format';

/** Price with the struck-through list price (MRP) and "−N%" badge when a discount applies. */
@Component({
  selector: 'app-price-tag',
  template: `
    @let p = info();
    <span class="tag" [class.tag--sm]="size() === 'sm'" [class.tag--lg]="size() === 'lg'" translate="no">
      <strong class="now u-mono" [class.now--sale]="p.listPrice">KWD {{ p.price }}</strong>
      @if (p.listPrice) {
        <s class="mrp u-mono" [attr.aria-label]="'List price KWD ' + p.listPrice">KWD {{ p.listPrice }}</s>
        @if (p.percentOff) { <span class="off">−{{ p.percentOff }}%</span> }
      }
    </span>
    @if (p.label && size() === 'lg') { <span class="label">{{ p.label }}</span> }
  `,
  styles: [`
    :host { display: inline-flex; flex-wrap: wrap; align-items: baseline; gap: .35rem .5rem; }
    .tag { display: inline-flex; flex-wrap: wrap; align-items: baseline; gap: .2rem .45rem; }
    .now { font-size: 1.05rem; color: var(--text-primary); }
    .now--sale { color: var(--accent-coral); }
    .mrp { font-size: .8rem; color: var(--text-muted); }
    .off { padding: .05rem .4rem; border-radius: 999px; background: color-mix(in srgb, var(--accent-coral) 14%, transparent);
      color: var(--accent-coral); font-size: .75rem; font-weight: 700; }
    .tag--sm .now { font-size: .9rem; }
    .tag--sm .mrp, .tag--sm .off { font-size: .7rem; }
    .tag--lg .now { font-size: 1.6rem; }
    .tag--lg .mrp { font-size: .95rem; }
    .tag--lg .off { font-size: .85rem; }
    .label { padding: .1rem .5rem; border: 1px solid var(--accent-coral); border-radius: var(--radius-sm, 6px);
      color: var(--accent-coral); font-size: .75rem; font-weight: 600; }
  `],
})
export class PriceTag {
  readonly info = input.required<PriceInfo>();
  readonly size = input<'sm' | 'md' | 'lg'>('md');
}
