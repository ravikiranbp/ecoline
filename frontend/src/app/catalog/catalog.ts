import { HttpErrorResponse } from '@angular/common/http';
import { NgOptimizedImage, NgTemplateOutlet } from '@angular/common';
import { ApplicationRef, Component, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { debounceTime, distinctUntilChanged, Subject } from 'rxjs';
import { errorMessage } from '../admin/staff-api';
import { CartApi } from '../cart/cart-api';
import { CartStore } from '../cart/cart-store';
import { CorporateApi } from '../corporate/corporate-api';
import { SpotlightBorder } from '../shared/spotlight-border';
import { CategoryIcon } from './category-icon';
import { CommandPalette } from './command-palette';
import { CatalogApi, Category, CategoryInput, Channel, Product, ProductImage, ProductInput } from './catalog-api';
import { productLink, specRows } from './product-format';

interface CategoryNode extends Category { children: CategoryNode[] }

@Component({
  selector: 'app-catalog',
  imports: [FormsModule, NgTemplateOutlet, NgOptimizedImage, RouterLink, SpotlightBorder, CategoryIcon, CommandPalette],
  templateUrl: './catalog.html',
  styleUrls: ['./catalog.scss', './catalog.device.scss'],
})
export class Catalog implements OnInit {
  private readonly api = inject(CatalogApi);
  private readonly cartApi = inject(CartApi);
  private readonly cartStore = inject(CartStore);
  private readonly corporateApi = inject(CorporateApi);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly appRef = inject(ApplicationRef);
  private readonly searches = new Subject<string>();
  private requestId = 0;
  readonly admin = this.route.snapshot.data['admin'] === true;
  readonly categories = signal<Category[]>([]);
  readonly products = signal<Product[]>([]);
  readonly channel = signal<Channel>('RETAIL');
  readonly categoryId = signal<string | null>(null);
  readonly categoryFilter = signal('');
  readonly cursor = signal<string | null>(null);
  readonly selected = signal<Product | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly whatsappUrl = signal<string | null>(null);
  readonly contactLoaded = signal(false);
  readonly inquiryChallenge = signal<{ id: string; image: string } | null>(null);
  challengeAnswer = '';
  inquiry = { name: '', phone: '', email: '', message: '', website: '' };
  readonly tree = computed(() => {
    const filter = this.categoryFilter().trim().toLowerCase();
    const categories = this.categories();
    const build = (parentId: string | null): CategoryNode[] => categories
      .filter(category => category.parentId === parentId)
      .map(category => ({ ...category, children: build(category.id) }))
      .filter(category => !filter || category.name.toLowerCase().includes(filter) || category.children.length > 0);
    return build(null);
  });
  searchText = '';
  private search = '';
  productDraft: ProductInput | null = null;
  productId: string | null = null;
  categoryDraft: CategoryInput | null = null;
  editingCategoryId: string | null = null;
  imageFile: File | null = null;
  imageAlt = '';
  imageToDelete: string | null = null;

  constructor() {
    this.searches.pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe(value => {
        this.search = value;
        void this.loadProducts();
      });
  }

  async ngOnInit(): Promise<void> {
    try {
      this.categories.set(await this.api.categories(this.admin));
      const quote = this.admin ? null : this.route.snapshot.queryParamMap.get('quote');
      if (quote) await this.openQuote(quote);
      else await this.loadProducts();
    } catch (error) {
      await this.showError(error);
    }
  }

  /** Storefront: open the full product page. Admin: keep the in-place details/edit dialog. */
  openProduct(product: Product): void {
    if (this.admin) {
      this.selected.set(product);
      return;
    }
    const target = productLink(product, this.channel());
    void this.router.navigate(target.link, { queryParams: target.query });
  }

  /** Arriving from a product page's "Request a quote": open that product's corporate inquiry form. */
  private async openQuote(productId: string): Promise<void> {
    this.chooseChannel('CORPORATE');
    try {
      this.selected.set(await this.api.publicProduct(productId, 'CORPORATE'));
    } catch (error) {
      await this.showError(error);
    }
  }

  searchChanged(value: string): void { this.searches.next(value); }

  // Presentation helpers (Phase B). They only call existing methods; no new state logic.
  readonly railOpen = signal(false);
  readonly topCategories = computed(() => this.categories().filter(category => category.parentId === null));
  readonly marqueeItems = computed(() => [
    ...this.topCategories().map(category => ({ text: category.name, translate: true, mono: false })),
    { text: 'Retail & Corporate', translate: false, mono: false },
    { text: 'Prices in KWD', translate: false, mono: true },
    { text: 'Pay via secure link', translate: false, mono: false },
  ]);

  switchChannel(channel: Channel): void {
    if (channel === this.channel()) return;
    const doc = document as Document & { startViewTransition?: (update: () => void) => unknown };
    if (doc.startViewTransition) {
      doc.startViewTransition(() => {
        this.chooseChannel(channel);
        this.appRef.tick();
      });
    } else {
      this.chooseChannel(channel);
    }
  }

  pickCategory(id: string | null): void {
    this.railOpen.set(false);
    this.chooseCategory(id);
  }

  openPalette(): void {
    window.dispatchEvent(new CustomEvent('euroline:command-palette'));
  }

  scrollToProducts(event?: Event): void {
    event?.preventDefault();
    document.getElementById('products-heading')?.scrollIntoView({
      behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start',
    });
  }

  specPreview(product: Product): string[] {
    return product.specifications.split('\n').map(line => line.trim()).filter(Boolean).slice(0, 3);
  }

  /** "Key: value" specification lines as rows; empty when any line has no key (shown as plain text instead). */
  specRows(product: Product): { key: string; value: string }[] {
    return specRows(product);
  }
  chooseCategory(id: string | null): void {
    this.categoryId.set(id);
    void this.loadProducts();
  }
  chooseChannel(channel: Channel): void {
    this.channel.set(channel);
    this.selected.set(null);
    this.notice.set('');
    if (channel === 'CORPORATE' && !this.contactLoaded()) void this.loadContactOptions();
    void this.loadProducts();
  }

  private async loadContactOptions(): Promise<void> {
    try {
      this.whatsappUrl.set((await this.corporateApi.options()).whatsappUrl);
      this.contactLoaded.set(true);
    } catch (error) {
      await this.showError(error);
    }
  }

  async addToCart(product: Product): Promise<void> {
    this.saving.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const cart = await this.cartApi.add(product.id);
      const { mergeWarning, ...current } = cart;
      this.cartStore.set({ ...current, mergeWarning: null });
      this.cartStore.open.set(true);
      this.notice.set(mergeWarning ?? 'Added to your retail cart. Stock is not reserved.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  async sendInquiry(product: Product): Promise<void> {
    this.saving.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await this.corporateApi.send({
        productId: product.id, ...this.inquiry, email: this.inquiry.email.trim() || null,
        ...(this.inquiryChallenge() ? {
          challengeId: this.inquiryChallenge()?.id, challengeAnswer: this.challengeAnswer,
        } : {}),
      });
      this.inquiry = { name: '', phone: '', email: '', message: '', website: '' };
      this.inquiryChallenge.set(null);
      this.challengeAnswer = '';
      this.notice.set('Your inquiry was submitted for staff follow-up.');
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 428
          && typeof error.error?.challengeId === 'string'
          && typeof error.error?.challengeImage === 'string'
          && /^[A-Za-z0-9+/=]+$/.test(error.error.challengeImage)) {
        this.inquiryChallenge.set({ id: error.error.challengeId, image: error.error.challengeImage });
        this.challengeAnswer = '';
        this.error.set('Please enter the characters shown, then submit again.');
      } else {
        await this.showError(error);
      }
    } finally {
      this.saving.set(false);
    }
  }
  async loadProducts(after?: string): Promise<boolean> {
    const requestId = ++this.requestId;
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await this.api.products(this.admin, this.channel(), this.search, this.categoryId(), after);
      if (requestId !== this.requestId) return false;
      this.products.set(after ? [...this.products(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
      return true;
    } catch (error) {
      if (requestId === this.requestId) await this.showError(error);
      return false;
    } finally {
      if (requestId === this.requestId) this.loading.set(false);
    }
  }

  price(product: Product): string | null {
    return product.prices.find(price => price.channel === this.channel() && price.minQuantity === 1)?.unitPrice ?? null;
  }

  categoryName(id: string): string {
    return this.categories().find(category => category.id === id)?.name ?? 'Category';
  }

  imageUrl(product: Product, imageId: string): string {
    return `${this.admin ? '/api/admin' : '/api'}/products/${encodeURIComponent(product.id)}/images/${encodeURIComponent(imageId)}`;
  }

  visibleImage(product: Product): ProductImage | undefined {
    return product.images.find(image => image.active);
  }

  newProduct(): void {
    this.error.set('');
    this.notice.set('');
    this.productId = null;
    this.productDraft = {
      categoryId: this.categoryId() ?? this.categories()[0]?.id ?? '', sku: '', name: '',
      description: '', specifications: '', active: false, storefrontChannel: 'BOTH',
      version: 0, prices: [
        { channel: 'RETAIL', minQuantity: 1, unitPrice: '0.000' },
        { channel: 'CORPORATE', minQuantity: 1, unitPrice: '0.000' },
      ],
    };
    this.selected.set(null);
  }

  editProduct(product: Product): void {
    this.error.set('');
    this.notice.set('');
    this.productId = product.id;
    this.productDraft = {
      categoryId: product.categoryId, sku: product.sku, name: product.name,
      description: product.description, specifications: product.specifications, active: product.active,
      storefrontChannel: product.storefrontChannel, version: product.version,
      prices: product.prices.map(price => ({ ...price })),
    };
    this.selected.set(product);
    this.imageFile = null;
    this.imageAlt = '';
    this.imageToDelete = null;
  }

  addTier(): void {
    this.productDraft?.prices.push({ channel: 'CORPORATE', minQuantity: 1, unitPrice: '0.000' });
  }

  removeTier(index: number): void { this.productDraft?.prices.splice(index, 1); }

  async saveProduct(): Promise<void> {
    if (!this.productDraft) return;
    this.saving.set(true);
    this.error.set('');
    try {
      const product = await this.api.saveProduct(this.productId, this.productDraft);
      this.editProduct(product);
      if (await this.loadProducts()) this.notice.set('Product saved. You can now manage its images.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  chooseFile(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.imageFile = input.files?.item(0) ?? null;
  }

  async upload(): Promise<void> {
    if (!this.productId || !this.imageFile || !this.imageAlt.trim()) return;
    this.saving.set(true);
    try {
      await this.api.upload(this.productId, this.imageFile, this.imageAlt.trim());
      this.imageFile = null;
      this.imageAlt = '';
      if (await this.refreshSelected()) this.notice.set('Image uploaded.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  async setImageVisibility(id: string, active: boolean): Promise<void> {
    if (!this.productId) return;
    this.saving.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await this.api.setImageVisibility(this.productId, id, active);
      if (await this.refreshSelected()) this.notice.set(active ? 'Image shown on the storefront.' : 'Image hidden from the storefront.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  async deleteImage(id: string): Promise<void> {
    if (!this.productId || this.imageToDelete !== id) return;
    this.saving.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      await this.api.deleteImage(this.productId, id);
      this.imageToDelete = null;
      if (await this.refreshSelected()) this.notice.set('Image removed; permanent storage deletion is queued.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  newCategory(): void {
    this.error.set('');
    this.notice.set('');
    this.editingCategoryId = null;
    this.categoryDraft = { parentId: this.categoryId(), slug: '', name: '', sortOrder: 0, active: true };
  }
  editCategory(category: Category): void {
    this.error.set('');
    this.notice.set('');
    this.editingCategoryId = category.id;
    this.categoryDraft = {
      parentId: category.parentId, slug: category.slug, name: category.name,
      sortOrder: category.sortOrder, active: category.active,
    };
  }
  async saveCategory(): Promise<void> {
    if (!this.categoryDraft) return;
    this.saving.set(true);
    try {
      await this.api.saveCategory(this.editingCategoryId, this.categoryDraft);
      this.categories.set(await this.api.categories(true));
      this.categoryDraft = null;
      if (await this.loadProducts()) this.notice.set('Category saved.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.saving.set(false);
    }
  }

  private async refreshSelected(): Promise<boolean> {
    if (!this.productId) return false;
    this.selected.set(await this.api.product(this.productId));
    return this.loadProducts();
  }

  private async showError(error: unknown): Promise<void> {
    if (this.admin && error instanceof HttpErrorResponse && error.status === 401) {
      await this.router.navigateByUrl('/admin/login');
      return;
    }
    this.error.set(errorMessage(error));
  }
}
