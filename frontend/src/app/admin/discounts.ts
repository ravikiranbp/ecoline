import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { CatalogApi, Category, Discount } from '../catalog/catalog-api';
import { DiscountForm } from '../catalog/discount-form';
import { DiscountList } from '../catalog/discount-list';
import { SelectOption } from '../shared/ui-select';
import { errorMessage } from './staff-api';

/** All discount rules; category-wide sales are created here, single-product discounts in the product editor. */
@Component({
  selector: 'app-discounts',
  imports: [DiscountForm, DiscountList, RouterLink],
  template: `
    <header class="head">
      <p class="eyebrow">Pricing</p>
      <h1>Discounts</h1>
      <p class="hint">A category discount applies to every product in that category and its subcategories. To discount one
        product, open it in <a routerLink="/admin/catalog">Catalog</a> → Edit. When several discounts apply, customers get the
        lowest price; list prices (MRP) are never changed and are shown struck through.</p>
    </header>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status" animate.enter="fx-rise-in">{{ notice() }}</p> }
    @if (editing(); as current) {
      @if (current === 'new') {
        <app-discount-form [categories]="categoryOptions()" (saved)="saved('Discount added.')" (cancelled)="editing.set(null)" />
      } @else {
        <app-discount-form [discount]="current" [productId]="current.productId" [categories]="categoryOptions()"
                           (saved)="saved('Discount saved.')" (cancelled)="editing.set(null)" />
      }
    } @else {
      <button type="button" class="btn btn--primary add" (click)="open('new')">Add category discount</button>
    }
    @if (loading()) { <p class="muted" role="status">Loading...</p> }
    <app-discount-list [discounts]="discounts()" (edit)="open($event)" (changed)="saved($event)"
                       emptyText="No discounts yet. Add one to start a sale." />
  `,
  styles: [`
    :host { display: grid; gap: 1rem; max-inline-size: 60rem; margin-inline: auto; padding: 1.5rem 1rem 3rem; }
    .head h1 { margin: 0; }
    .eyebrow { margin: 0; color: var(--text-secondary); font-size: .8rem; text-transform: uppercase; letter-spacing: .08em; }
    .hint, .muted { color: var(--text-secondary); }
    .add { justify-self: start; }
  `],
})
export class Discounts implements OnInit {
  private readonly api = inject(CatalogApi);
  private readonly router = inject(Router);
  readonly discounts = signal<Discount[]>([]);
  readonly categories = signal<Category[]>([]);
  readonly editing = signal<Discount | 'new' | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly categoryOptions = computed<SelectOption<string>[]>(() => categoryTree(this.categories()));

  async ngOnInit(): Promise<void> {
    try {
      this.categories.set(await this.api.categories(true));
    } catch (error) {
      await this.fail(error);
    }
    await this.load();
  }

  /** Closes any open form first so a different rule always starts from fresh values. */
  open(target: Discount | 'new'): void {
    this.editing.set(null);
    setTimeout(() => this.editing.set(target));
  }

  async saved(message: string): Promise<void> {
    this.editing.set(null);
    await this.load();
    this.notice.set(message);
  }

  private async load(): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      this.discounts.set(await this.api.discounts());
    } catch (error) {
      await this.fail(error);
    } finally {
      this.loading.set(false);
    }
  }

  private async fail(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      await this.router.navigateByUrl('/admin/login');
      return;
    }
    this.error.set(errorMessage(error));
  }
}

/** Categories as indented options ("Audio › Headphones"). */
function categoryTree(categories: Category[]): SelectOption<string>[] {
  const byParent = new Map<string | null, Category[]>();
  for (const category of categories) byParent.set(category.parentId, [...(byParent.get(category.parentId) ?? []), category]);
  const options: SelectOption<string>[] = [];
  const walk = (parent: string | null, path: string) => {
    for (const category of (byParent.get(parent) ?? []).sort((a, b) => a.sortOrder - b.sortOrder)) {
      const label = path ? `${path} › ${category.name}` : category.name;
      options.push({ value: category.id, label });
      walk(category.id, label);
    }
  };
  walk(null, '');
  return options;
}
