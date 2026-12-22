import {
  ChangeDetectionStrategy, Component, DestroyRef, ElementRef, computed, effect, inject, input, output, signal, viewChild,
} from '@angular/core';
import { CatalogApi, Category, Channel, Product } from './catalog-api';
import { CategoryIcon } from './category-icon';

type Result =
  | { kind: 'term'; id: string; term: string; typed: boolean }
  | { kind: 'category'; id: string; category: Category }
  | { kind: 'product'; id: string; product: Product };

/**
 * Frosted command palette (Ctrl+K / Cmd+K). Searches categories locally and products through the existing
 * catalog search API; arrow keys move, Enter opens, Escape closes. Focus returns to the previous element.
 */
@Component({
  selector: 'app-command-palette',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CategoryIcon],
  template: `
    @if (open()) {
      <div class="scrim" (click)="close()" aria-hidden="true" animate.leave="fx-fade-out"></div>
      <section class="palette" animate.leave="fx-pop-out" role="dialog" aria-modal="true" aria-label="Search the catalog" (keydown)="onKey($event)">
        <div class="field">
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
            <circle cx="11" cy="11" r="6.5"/><path d="m16 16 4 4"/>
          </svg>
          <input #query type="search" role="combobox" aria-autocomplete="list" aria-controls="palette-results"
                 [attr.aria-activedescendant]="results().length ? 'palette-option-' + active() : null"
                 [value]="text()" (input)="type($any($event.target).value)"
                 placeholder="Search products, categories and SKUs" maxlength="100" autocomplete="off">
          <kbd>Esc</kbd>
          <button type="button" class="cancel" (click)="close()">Cancel</button>
        </div>
        <ul id="palette-results" role="listbox" aria-label="Results">
          @for (result of results(); track result.kind + result.id; let i = $index) {
            <li role="option" [id]="'palette-option-' + i" [attr.aria-selected]="i === active()"
                [class.active]="i === active()" (mouseenter)="active.set(i)" (click)="choose(result)">
              @if (result.kind === 'term') {
                <svg class="term-icon" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                  <circle cx="11" cy="11" r="6.5"/><path d="m16 16 4 4"/>
                </svg>
                <span class="label">
                  @if (result.typed) { <span>Search for “{{ result.term }}”</span> }
                  @else { <span data-mt>{{ result.term }}</span> }
                </span>
              } @else if (result.kind === 'category') {
                <app-category-icon [slug]="result.category.slug" />
                <span class="label" data-mt>{{ result.category.name }}</span>
                <span class="chip">Category</span>
              } @else {
                <span class="dot" [class.out]="result.product.inStock === false" aria-hidden="true"></span>
                <span class="label">
                  <span data-mt>{{ result.product.name }}</span>
                  <span class="u-mono sku" translate="no">{{ result.product.sku }}</span>
                </span>
                @if (priceOf(result.product); as price) { <span class="chip u-mono">KWD {{ price }}</span> }
                @if (result.product.inStock !== null) {
                  <span class="chip" [class.ok]="result.product.inStock" [class.out]="!result.product.inStock">
                    {{ result.product.inStock ? 'In stock' : 'Out of stock' }}</span>
                }
              }
            </li>
          }
        </ul>
        @if (loading()) { <p class="hint" role="status">Searching...</p> }
        @else if (text().trim() && !results().length) { <p class="hint">No matches.</p> }
        @else if (!text().trim()) { <p class="hint">Type to search the catalog.</p> }
        <footer><span><kbd>↑</kbd><kbd>↓</kbd> Navigate</span><span><kbd>Enter</kbd> Open</span></footer>
      </section>
    }
  `,
  styleUrl: './command-palette.scss',
})
export class CommandPalette {
  private readonly api = inject(CatalogApi);
  readonly categories = input<Category[]>([]);
  readonly channel = input<Channel>('RETAIL');
  readonly admin = input(false);
  readonly pickProduct = output<Product>();
  readonly pickCategory = output<string>();
  /** A search term chosen from suggestions (or the typed text): the catalog runs a full, filterable search. */
  readonly pickSearch = output<string>();
  readonly terms = signal<string[]>([]);

  readonly open = signal(false);
  readonly text = signal('');
  readonly products = signal<Product[]>([]);
  readonly loading = signal(false);
  readonly active = signal(0);
  private readonly query = viewChild<ElementRef<HTMLInputElement>>('query');
  private returnFocus: HTMLElement | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private requestId = 0;

  readonly results = computed<Result[]>(() => {
    const term = this.text().trim().toLowerCase();
    if (!term) return [];
    const categories = this.categories().filter(category => category.name.toLowerCase().includes(term)).slice(0, 4)
      .map(category => ({ kind: 'category' as const, id: category.id, category }));
    const products = this.products().slice(0, 8).map(product => ({ kind: 'product' as const, id: product.id, product }));
    if (this.admin()) return [...categories, ...products];
    const typed = this.text().trim();
    const categoryNames = new Set(categories.map(item => item.category.name.toLowerCase()));
    const productNames = new Set(products.map(item => item.product.name.toLowerCase()));
    const terms = this.terms().filter(item => item.toLowerCase() !== term && !categoryNames.has(item.toLowerCase())
        && !productNames.has(item.toLowerCase())).slice(0, 4)
      .map(item => ({ kind: 'term' as const, id: 'term:' + item, term: item, typed: false }));
    return [{ kind: 'term' as const, id: 'typed', term: typed, typed: true }, ...terms, ...categories, ...products];
  });

  constructor() {
    const onShortcut = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        this.show();
      }
    };
    const onRequest = () => this.show();
    document.addEventListener('keydown', onShortcut);
    window.addEventListener('euroline:command-palette', onRequest);
    inject(DestroyRef).onDestroy(() => {
      document.removeEventListener('keydown', onShortcut);
      window.removeEventListener('euroline:command-palette', onRequest);
      clearTimeout(this.timer);
    });
    effect(() => {
      if (this.open()) queueMicrotask(() => this.query()?.nativeElement.focus());
    });
  }

  show(): void {
    if (this.open()) return;
    this.returnFocus = document.activeElement as HTMLElement | null;
    this.open.set(true);
  }

  close(): void {
    this.open.set(false);
    this.text.set('');
    this.products.set([]);
    this.terms.set([]);
    this.active.set(0);
    this.returnFocus?.focus?.();
  }

  type(value: string): void {
    this.text.set(value);
    this.active.set(0);
    clearTimeout(this.timer);
    if (!value.trim()) {
      this.products.set([]);
      this.terms.set([]);
      this.loading.set(false);
      return;
    }
    this.timer = setTimeout(() => void this.search(value.trim()), 200);
  }

  onKey(event: KeyboardEvent): void {
    const count = this.results().length;
    if (event.key === 'Escape') {
      event.preventDefault();
      this.close();
    } else if (event.key === 'ArrowDown' && count) {
      event.preventDefault();
      this.active.update(index => (index + 1) % count);
    } else if (event.key === 'ArrowUp' && count) {
      event.preventDefault();
      this.active.update(index => (index - 1 + count) % count);
    } else if (event.key === 'Enter' && count) {
      event.preventDefault();
      this.choose(this.results()[this.active()]);
    }
  }

  choose(result: Result): void {
    if (result.kind === 'term') this.pickSearch.emit(result.term);
    else if (result.kind === 'category') this.pickCategory.emit(result.id);
    else this.pickProduct.emit(result.product);
    this.returnFocus = null;
    this.close();
  }

  priceOf(product: Product): string | null {
    return product.prices.find(price => price.channel === this.channel() && price.minQuantity === 1)?.unitPrice ?? null;
  }

  private async search(term: string): Promise<void> {
    const requestId = ++this.requestId;
    this.loading.set(true);
    try {
      const [page, terms] = await Promise.all([this.api.products(this.admin(), this.channel(), term, null),
        this.admin() ? Promise.resolve([]) : this.api.suggestions(this.channel(), term).catch(() => [])]);
      if (requestId === this.requestId) {
        this.products.set(page.items);
        this.terms.set(terms);
      }
    } catch {
      if (requestId === this.requestId) { this.products.set([]); this.terms.set([]); }
    } finally {
      if (requestId === this.requestId) this.loading.set(false);
    }
  }
}
