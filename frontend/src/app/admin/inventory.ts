import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Subject, debounceTime, distinctUntilChanged, firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';
import { StaffSession } from '../core/staff-session';
import { SelectOption, UiSelect } from '../shared/ui-select';
import { errorMessage } from './staff-api';

export type StockLevel = 'OUT' | 'LOW' | 'IN';
export type StockFilter = 'ALL' | 'OUT' | 'LOW' | 'IN' | 'RESERVED' | 'HELD_BACK' | 'INACTIVE';
export type StockSort = 'CATEGORY' | 'NAME' | 'SELLABLE_ASC' | 'SELLABLE_DESC' | 'UPDATED';
export interface StockItem {
  productId: string; sku: string; name: string; active: boolean; categoryId: string; categoryName: string;
  onHand: number; reserved: number; available: number; onlineBuffer: number; sellable: number;
  lowStockThreshold: number; customThreshold: number | null; level: StockLevel; updatedAt: string | null;
  /** External system that owns this product's stock (e.g. "Manager.io"); local adjustments are blocked. */
  managedBy: string | null;
}
interface StockPage { items: StockItem[]; total: number; nextCursor: string | null }
interface Counts { all: number; out: number; low: number; in: number; reserved: number; heldBack: number; inactive: number }
interface CategoryCount { id: string; parentId: string | null; name: string; path: string; count: number }
interface Summary { counts: Counts; categories: CategoryCount[]; defaultLowStockThreshold: number }
interface Row { kind: 'group'; name: string; key: string } 

const FILTERS: { value: StockFilter; label: string; count: keyof Counts; tone: string }[] = [
  { value: 'ALL', label: 'All', count: 'all', tone: '' },
  { value: 'OUT', label: 'Out of stock', count: 'out', tone: 'danger' },
  { value: 'LOW', label: 'Low stock', count: 'low', tone: 'warn' },
  { value: 'IN', label: 'In stock', count: 'in', tone: 'ok' },
  { value: 'RESERVED', label: 'Reserved for orders', count: 'reserved', tone: '' },
  { value: 'HELD_BACK', label: 'Held back from website', count: 'heldBack', tone: '' },
  { value: 'INACTIVE', label: 'Inactive products', count: 'inactive', tone: '' },
];

/** Staff stock list: search, category, stock filters with counts, sorting, grouping by category and quick edits. */
@Component({
  selector: 'app-inventory',
  imports: [FormsModule, UiSelect, RouterLink, DatePipe],
  templateUrl: './inventory.html',
  styleUrls: ['./admin-table.scss', './admin-table.device.scss', './admin-filters.scss', './inventory.scss'],
})
export class Inventory implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly searches = new Subject<string>();
  readonly filters = FILTERS;
  readonly items = signal<StockItem[]>([]);
  readonly total = signal(0);
  readonly summary = signal<Summary | null>(null);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly loading = signal(false);
  readonly editing = signal<string | null>(null);
  readonly flashed = signal<string | null>(null);
  readonly canManage = inject(StaffSession).hasAny(['ADMIN', 'MANAGER']);
  readonly canEditCatalog = inject(StaffSession).hasAny(['ADMIN']);

  search = '';
  readonly categoryId = signal<string | null>(null);
  readonly filter = signal<StockFilter>('ALL');
  readonly sort = signal<StockSort>('CATEGORY');
  delta: number | null = null;
  reason = '';
  buffer: number | null = 0;
  threshold: number | null = null;

  readonly sortOptions: SelectOption<StockSort>[] = [
    { value: 'CATEGORY', label: 'Category, then name' },
    { value: 'NAME', label: 'Name A–Z' },
    { value: 'SELLABLE_ASC', label: 'Fewest units first' },
    { value: 'SELLABLE_DESC', label: 'Most units first' },
    { value: 'UPDATED', label: 'Recently changed' },
  ];
  readonly categoryOptions = computed<SelectOption<string | null>[]>(() => [
    { value: null, label: `All categories (${this.summary()?.counts.all ?? 0})` },
    ...(this.summary()?.categories ?? []).map(category => ({ value: category.id, label: `${category.path} (${category.count})` })),
  ]);
  /** Rows with a category heading before each category's first product (only when sorted by category). */
  readonly rows = computed<(Row | StockItem)[]>(() => {
    if (this.sort() !== 'CATEGORY') return this.items();
    const rows: (Row | StockItem)[] = [];
    let current = '';
    for (const item of this.items()) {
      if (item.categoryId !== current) {
        current = item.categoryId;
        rows.push({ kind: 'group', name: item.categoryName, key: 'group-' + item.categoryId });
      }
      rows.push(item);
    }
    return rows;
  });
  readonly filtered = computed(() => this.search.trim() !== '' || this.categoryId() !== null || this.filter() !== 'ALL');

  ngOnInit(): void {
    const params = this.route.snapshot.queryParamMap;
    this.search = params.get('q') ?? '';
    this.categoryId.set(params.get('category'));
    const filter = params.get('filter') as StockFilter | null;
    if (filter && FILTERS.some(option => option.value === filter)) this.filter.set(filter);
    const sort = params.get('sort') as StockSort | null;
    if (sort && this.sortOptions.some(option => option.value === sort)) this.sort.set(sort);
    this.searches.pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef))
      .subscribe(() => void this.reload());
    void this.reload();
  }

  isGroup(row: Row | StockItem): row is Row { return 'kind' in row; }
  rowKey(row: Row | StockItem): string { return this.isGroup(row) ? row.key : row.productId; }
  asItem(row: Row | StockItem): StockItem { return row as StockItem; }
  count(key: keyof Counts): number { return this.summary()?.counts[key] ?? 0; }

  onSearch(value: string): void {
    this.search = value;
    this.searches.next(value.trim());
  }

  setFilter(filter: StockFilter): void {
    this.filter.set(filter);
    void this.reload(false);
  }

  setCategory(categoryId: string | null): void {
    this.categoryId.set(categoryId);
    void this.reload();
  }

  setSort(sort: StockSort): void {
    this.sort.set(sort);
    void this.reload(false);
  }

  clearFilters(): void {
    this.search = '';
    this.categoryId.set(null);
    this.filter.set('ALL');
    void this.reload();
  }

  share(part: number, whole: number): number {
    return whole > 0 ? Math.max(0, Math.min(100, (part / whole) * 100)) : 0;
  }

  step(change: number): void { this.delta = (this.delta ?? 0) + change; }

  start(item: StockItem): void {
    if (this.editing() === item.productId) {
      this.editing.set(null);
      return;
    }
    this.editing.set(item.productId);
    this.delta = null;
    this.reason = '';
    this.buffer = item.onlineBuffer;
    this.threshold = item.customThreshold;
    this.error.set('');
    this.notice.set('');
  }

  async reload(withSummary = true): Promise<void> {
    this.syncUrl();
    this.editing.set(null);
    await Promise.all([this.load(), withSummary ? this.loadSummary() : Promise.resolve()]);
  }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const params: Record<string, string> = { search: this.search.trim(), filter: this.filter(), sort: this.sort() };
      const category = this.categoryId();
      if (category) params['categoryId'] = category;
      if (after) params['after'] = after;
      const page = await firstValueFrom(this.http.get<StockPage>('/api/admin/inventory', { params }));
      this.items.set(after ? [...this.items(), ...page.items] : page.items);
      this.total.set(page.total);
      this.cursor.set(page.nextCursor);
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  async adjust(item: StockItem): Promise<void> {
    if (this.delta === null || !Number.isSafeInteger(this.delta) || this.delta === 0 || !this.reason.trim()) {
      this.error.set('Enter a non-zero whole number and a reason.');
      return;
    }
    const delta = this.delta;
    await this.save(item, async headers => {
      await firstValueFrom(this.http.post(`/api/admin/inventory/${encodeURIComponent(item.productId)}/adjustments`,
        { delta, reason: this.reason.trim() }, { headers }));
      return delta > 0 ? `Added ${delta} unit(s) to ${item.name}.` : `Removed ${-delta} unit(s) from ${item.name}.`;
    });
  }

  async saveBuffer(item: StockItem): Promise<void> {
    if (this.buffer === null || !Number.isSafeInteger(this.buffer) || this.buffer < 0) {
      this.error.set('Enter a whole number of units (0 or more).');
      return;
    }
    const buffer = this.buffer;
    await this.save(item, async headers => {
      await firstValueFrom(this.http.put(`/api/admin/inventory/${encodeURIComponent(item.productId)}/online-buffer`,
        { onlineBuffer: buffer }, { headers }));
      return buffer ? `Website now holds back ${buffer} unit(s) of this product.` : 'Website can sell all available units of this product.';
    });
  }

  async saveThreshold(item: StockItem, value: number | null): Promise<void> {
    if (value !== null && (!Number.isSafeInteger(value) || value < 0)) {
      this.error.set('Enter a whole number of units (0 or more), or use the default.');
      return;
    }
    await this.save(item, async headers => {
      await firstValueFrom(this.http.put(`/api/admin/inventory/${encodeURIComponent(item.productId)}/low-stock-threshold`,
        { lowStockThreshold: value }, { headers }));
      return value === null ? 'This product now uses the store-wide low-stock level.' : `Low-stock warning set at ${value} unit(s).`;
    });
  }

  private async save(item: StockItem, action: (headers: Awaited<ReturnType<Csrf['headers']>>) => Promise<string>): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const message = await action(await this.csrf.headers());
      const fresh = await firstValueFrom(this.http.get<StockItem>(`/api/admin/inventory/${encodeURIComponent(item.productId)}`));
      this.items.update(items => items.map(row => row.productId === item.productId ? fresh : row));
      this.editing.set(null);
      this.notice.set(message);
      this.flashed.set(item.productId);
      setTimeout(() => { if (this.flashed() === item.productId) this.flashed.set(null); }, 1600);
      void this.loadSummary();
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  private async loadSummary(): Promise<void> {
    try {
      const params: Record<string, string> = { search: this.search.trim() };
      const category = this.categoryId();
      if (category) params['categoryId'] = category;
      this.summary.set(await firstValueFrom(this.http.get<Summary>('/api/admin/inventory/summary', { params })));
    } catch (error) {
      await this.showError(error);
    }
  }

  private syncUrl(): void {
    void this.router.navigate([], {
      relativeTo: this.route, replaceUrl: true,
      queryParams: {
        q: this.search.trim() || null, category: this.categoryId(),
        filter: this.filter() === 'ALL' ? null : this.filter(), sort: this.sort() === 'CATEGORY' ? null : this.sort(),
      },
    });
  }

  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) await this.router.navigateByUrl('/admin/login');
    else this.error.set(errorMessage(error));
  }
}
