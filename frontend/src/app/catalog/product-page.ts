import { DatePipe, NgOptimizedImage } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Title } from '@angular/platform-browser';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { combineLatest } from 'rxjs';
import { errorMessage } from '../admin/staff-api';
import { DeviceService } from '../core/device';
import { CartApi } from '../cart/cart-api';
import { CartStore } from '../cart/cart-store';
import { CorporateApi } from '../corporate/corporate-api';
import { CatalogApi, Category, Channel, Product } from './catalog-api';
import { priceInfo, publicImageUrl, specRows, unitPrice, visibleImages } from './product-format';
import { PriceTag } from './price-tag';
import { ProductTile } from './product-tile';
import { EligibilityView, Review, ReviewsApi, ReviewSummary } from './reviews-api';

@Component({
  selector: 'app-product-page',
  imports: [DatePipe, FormsModule, NgOptimizedImage, RouterLink, ProductTile, PriceTag],
  templateUrl: './product-page.html',
  styleUrls: ['./product-page.scss', './product-page.device.scss'],
})
export class ProductPage {
  private readonly api = inject(CatalogApi);
  private readonly reviewsApi = inject(ReviewsApi);
  private readonly cartApi = inject(CartApi);
  private readonly cartStore = inject(CartStore);
  private readonly corporateApi = inject(CorporateApi);
  private readonly router = inject(Router);
  private readonly title = inject(Title);
  protected readonly device = inject(DeviceService);
  private loadId = 0;

  readonly stars = [1, 2, 3, 4, 5];
  readonly channel = signal<Channel>('RETAIL');
  readonly product = signal<Product | null>(null);
  readonly categories = signal<Category[]>([]);
  readonly loading = signal(true);
  readonly notFound = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly saving = signal(false);
  readonly activeImageId = signal<string | null>(null);
  readonly summary = signal<ReviewSummary | null>(null);
  readonly reviews = signal<Review[]>([]);
  readonly reviewsCursor = signal<string | null>(null);
  readonly eligibility = signal<EligibilityView | null>(null);
  readonly reviewError = signal('');
  readonly similar = signal<Product[]>([]);
  readonly alsoBought = signal<Product[]>([]);
  readonly whatsappUrl = signal<string | null>(null);
  readonly hoverRating = signal(0);
  readonly swipeIndex = signal(0);
  draft = { rating: 0, title: '', body: '' };

  readonly images = computed(() => { const product = this.product(); return product ? visibleImages(product) : []; });
  readonly activeImage = computed(() =>
    this.images().find(image => image.id === this.activeImageId()) ?? this.images()[0] ?? null);
  readonly price = computed(() => { const product = this.product(); return product ? unitPrice(product, this.channel()) : null; });
  readonly priceInfo = computed(() => { const product = this.product(); return product ? priceInfo(product, this.channel()) : null; });
  readonly specs = computed(() => { const product = this.product(); return product ? specRows(product) : []; });
  readonly breadcrumb = computed(() => {
    const product = this.product();
    const chain: Category[] = [];
    let current = product ? this.categories().find(category => category.id === product.categoryId) : undefined;
    while (current && chain.length < 5) {
      chain.unshift(current);
      const parentId: string | null = current.parentId;
      current = parentId ? this.categories().find(category => category.id === parentId) : undefined;
    }
    return chain;
  });
  readonly returnUrl = computed(() => {
    const product = this.product();
    return product ? `/products/${product.id}${this.channel() === 'CORPORATE' ? '?channel=corporate' : ''}` : '/';
  });

  constructor() {
    const route = inject(ActivatedRoute);
    combineLatest([route.paramMap, route.queryParamMap]).pipe(takeUntilDestroyed()).subscribe(([params, query]) => {
      const id = params.get('id');
      if (id) void this.load(id, query.get('channel') === 'corporate' ? 'CORPORATE' : 'RETAIL');
    });
  }

  imageUrl(imageId: string): string {
    const product = this.product();
    return product ? publicImageUrl(product, imageId) : '';
  }

  /** Fill percentage (0-100) of the star row for an average such as "4.3". */
  fill(average: string | null): number {
    return average ? Math.max(0, Math.min(100, (Number(average) / 5) * 100)) : 0;
  }

  /** Current slide of the phone gallery (scroll position is negative in RTL). */
  onSwipe(event: Event): void {
    const strip = event.target as HTMLElement;
    this.swipeIndex.set(Math.round(Math.abs(strip.scrollLeft) / Math.max(strip.clientWidth, 1)));
  }

  share(count: number): number {
    const total = this.summary()?.count ?? 0;
    return total ? (count / total) * 100 : 0;
  }

  async load(id: string, channel: Channel): Promise<void> {
    const loadId = ++this.loadId;
    this.channel.set(channel);
    this.loading.set(true);
    this.notFound.set(false);
    this.error.set('');
    this.notice.set('');
    this.reviewError.set('');
    this.activeImageId.set(null);
    this.swipeIndex.set(0);
    this.similar.set([]);
    this.alsoBought.set([]);
    this.reviews.set([]);
    this.summary.set(null);
    this.eligibility.set(null);
    this.draft = { rating: 0, title: '', body: '' };
    if (typeof window !== 'undefined') window.scrollTo({ top: 0 });
    try {
      const [product, categories] = await Promise.all([
        this.api.publicProduct(id, channel),
        this.categories().length ? Promise.resolve(this.categories()) : this.api.categories(false),
      ]);
      if (loadId !== this.loadId) return;
      this.product.set(product);
      this.categories.set(categories);
      this.title.setTitle(`${product.name} · EuroLine`);
    } catch (error) {
      if (loadId !== this.loadId) return;
      this.product.set(null);
      if (error instanceof HttpErrorResponse && (error.status === 404 || error.status === 400)) this.notFound.set(true);
      else this.error.set(errorMessage(error));
      this.loading.set(false);
      return;
    }
    this.loading.set(false);
    void this.loadReviews(id, loadId);
    void this.loadEligibility(id, loadId);
    void this.loadRecommendations(id, loadId);
    if (channel === 'CORPORATE') void this.loadContact();
  }

  private async loadReviews(id: string, loadId: number, after?: string): Promise<void> {
    try {
      const page = await this.reviewsApi.list(id, after);
      if (loadId !== this.loadId) return;
      this.summary.set(page.summary);
      this.reviews.set(after ? [...this.reviews(), ...page.items] : page.items);
      this.reviewsCursor.set(page.nextCursor);
    } catch (error) {
      if (loadId === this.loadId) this.reviewError.set(errorMessage(error));
    }
  }

  async moreReviews(): Promise<void> {
    const product = this.product();
    const cursor = this.reviewsCursor();
    if (product && cursor) await this.loadReviews(product.id, this.loadId, cursor);
  }

  private async loadEligibility(id: string, loadId: number): Promise<void> {
    try {
      const eligibility = await this.reviewsApi.eligibility(id);
      if (loadId === this.loadId) this.eligibility.set(eligibility);
    } catch {
      if (loadId === this.loadId) this.eligibility.set(null);
    }
  }

  private async loadRecommendations(id: string, loadId: number): Promise<void> {
    const product = this.product();
    if (!product) return;
    const channel = this.channel();
    const [similar, alsoBought] = await Promise.allSettled([
      this.api.products(false, channel, '', product.categoryId),
      this.reviewsApi.alsoBought(id).then(ids => Promise.allSettled(ids.map(other => this.api.publicProduct(other, channel)))),
    ]);
    if (loadId !== this.loadId) return;
    const bought = alsoBought.status === 'fulfilled'
      ? alsoBought.value.flatMap(result => result.status === 'fulfilled' ? [result.value] : []).slice(0, 6) : [];
    const boughtIds = new Set(bought.map(item => item.id));
    this.alsoBought.set(bought);
    this.similar.set(similar.status === 'fulfilled'
      ? similar.value.items.filter(item => item.id !== id && !boughtIds.has(item.id)).slice(0, 8) : []);
  }

  private async loadContact(): Promise<void> {
    try { this.whatsappUrl.set((await this.corporateApi.options()).whatsappUrl); } catch { this.whatsappUrl.set(null); }
  }

  async addToCart(): Promise<void> {
    const product = this.product();
    if (!product) return;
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
      this.error.set(errorMessage(error));
    } finally {
      this.saving.set(false);
    }
  }

  /** Corporate quotes use the existing inquiry form (with its spam challenge) on the catalog page. */
  async requestQuote(): Promise<void> {
    const product = this.product();
    if (product) await this.router.navigate(['/'], { queryParams: { quote: product.id } });
  }

  async submitReview(): Promise<void> {
    const product = this.product();
    if (!product || !this.draft.rating) return;
    this.saving.set(true);
    this.reviewError.set('');
    try {
      await this.reviewsApi.submit({
        productId: product.id, rating: this.draft.rating, title: this.draft.title.trim(), body: this.draft.body.trim(),
      });
      this.draft = { rating: 0, title: '', body: '' };
      this.eligibility.set({ status: 'ALREADY_REVIEWED', reviewStatus: 'PENDING' });
    } catch (error) {
      this.reviewError.set(errorMessage(error));
    } finally {
      this.saving.set(false);
    }
  }
}
