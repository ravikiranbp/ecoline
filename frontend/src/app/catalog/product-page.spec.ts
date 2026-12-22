import { provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { CatalogApi, Product } from './catalog-api';
import { ProductPage } from './product-page';
import { EligibilityView, ReviewsApi } from './reviews-api';

describe('ProductPage', () => {
  const product: Product = {
    id: 'p1', categoryId: 'c1', sku: 'SKU-1', name: 'Laptop', description: 'Fast', specifications: 'CPU: 8 cores',
    active: true, storefrontChannel: 'BOTH', version: 0,
    prices: [{ channel: 'RETAIL', minQuantity: 1, unitPrice: '199.000' }], images: [], inStock: true,
  };

  async function render(eligibility: EligibilityView) {
    const reviews = {
      list: vi.fn().mockResolvedValue({
        summary: { count: 1, average: '4.0', distribution: [5, 4, 3, 2, 1].map(stars => ({ stars, count: stars === 4 ? 1 : 0 })) },
        items: [{ id: 'r1', rating: 4, title: 'Solid', body: 'Works well', authorName: 'Ravi K.', createdAt: '2026-01-01T00:00:00Z' }],
        nextCursor: null,
      }),
      eligibility: vi.fn().mockResolvedValue(eligibility),
      alsoBought: vi.fn().mockResolvedValue([]),
      submit: vi.fn().mockResolvedValue({ id: 'r2', status: 'PENDING' }),
    };
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideRouter([{ path: 'products/:id', component: ProductPage }]),
        { provide: ReviewsApi, useValue: reviews },
        { provide: CatalogApi, useValue: {
          publicProduct: vi.fn().mockResolvedValue(product),
          categories: vi.fn().mockResolvedValue([{ id: 'c1', parentId: null, slug: 'laptops', name: 'Laptops', sortOrder: 0, active: true }]),
          products: vi.fn().mockResolvedValue({ items: [product], nextCursor: null }),
        } }],
    });
    const harness = await RouterTestingHarness.create();
    const page = await harness.navigateByUrl('/products/p1', ProductPage);
    await vi.waitFor(() => expect(page.eligibility()).not.toBeNull());
    harness.detectChanges();
    return { page, element: harness.routeNativeElement as HTMLElement, reviews };
  }

  it('shows approved reviews and lets an eligible buyer submit a review for approval', async () => {
    const { page, element, reviews } = await render({ status: 'CAN_REVIEW', reviewStatus: null });
    expect(element.textContent).toContain('Works well');
    expect(element.textContent).toContain('Verified purchase');
    expect(element.querySelector('#review-title')).not.toBeNull();

    page.draft = { rating: 5, title: ' Great ', body: ' Love it ' };
    await page.submitReview();
    expect(reviews.submit).toHaveBeenCalledWith({ productId: 'p1', rating: 5, title: 'Great', body: 'Love it' });
    expect(page.eligibility()).toEqual({ status: 'ALREADY_REVIEWED', reviewStatus: 'PENDING' });
  });

  it('explains why a shopper who has not bought the product cannot review it', async () => {
    const { element } = await render({ status: 'NOT_PURCHASED', reviewStatus: null });
    expect(element.querySelector('#review-title')).toBeNull();
    expect(element.textContent).toContain('Only customers with a confirmed order');
  });
});
