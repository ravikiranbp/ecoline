import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Inline hairline SVG icons for catalog categories, keyed by category slug. Decorative only. */
@Component({
  selector: 'app-category-icon',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true', class: 'category-icon' },
  template: `
    <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.5"
         stroke-linecap="round" stroke-linejoin="round">
      @switch (slug()) {
        @case ('laptops') { <rect x="4" y="5" width="16" height="11" rx="1.5"/><path d="M2 19h20"/> }
        @case ('smartphones') { <rect x="7" y="2.5" width="10" height="19" rx="2"/><path d="M11 18.5h2"/> }
        @case ('monitors') { <rect x="3" y="4" width="18" height="12" rx="1.5"/><path d="M12 16v4M8 20h8"/> }
        @case ('audio') { <path d="M4 14v-2a8 8 0 0 1 16 0v2"/><rect x="3" y="14" width="4" height="6" rx="1.5"/><rect x="17" y="14" width="4" height="6" rx="1.5"/> }
        @case ('networking') { <rect x="3" y="14" width="18" height="6" rx="1.5"/><path d="M7 14l-1-6M17 14l1-6M12 14V6"/><path d="M7 17h.01M10 17h.01"/> }
        @case ('accessories') { <rect x="4" y="9" width="16" height="11" rx="2"/><path d="M9 9V6a3 3 0 0 1 6 0v3"/> }
        @default { <rect x="5" y="5" width="14" height="14" rx="3"/><path d="M9 12h6"/> }
      }
    </svg>
  `,
  styles: [`:host { display: inline-grid; place-items: center; flex: none; }`],
})
export class CategoryIcon {
  readonly slug = input<string>('');
}
