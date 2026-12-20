import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { CartApi } from '../cart/cart-api';
import { CorporateApi } from '../corporate/corporate-api';
import { Catalog } from './catalog';
import { CatalogApi, Product } from './catalog-api';

describe('Catalog', () => {
  const product: Product = {
    id: 'outside-page', categoryId: 'child', sku: 'SKU', name: 'Laptop',
    description: '', specifications: '', active: true, storefrontChannel: 'BOTH',
    version: 0, prices: [{ channel: 'RETAIL', minQuantity: 1, unitPrice: '123.450' }], images: [], inStock: true,
  };

  it('refreshes the edited product directly after hiding an image', async () => {
    const refreshed = { ...product, images: [{ id: 'hidden', altText: 'Front', sortOrder: 0, active: false }] };
    const api = {
      setImageVisibility: vi.fn().mockResolvedValue(undefined),
      product: vi.fn().mockResolvedValue(refreshed),
      products: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
    };
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [provideHttpClient(), provideRouter([]), { provide: ActivatedRoute, useValue: { snapshot: { data: { admin: true } } } },
        { provide: CatalogApi, useValue: api }],
    });
    const component = TestBed.createComponent(Catalog).componentInstance;
    component.editProduct(product);

    await component.setImageVisibility('hidden', false);

    expect(api.setImageVisibility).toHaveBeenCalledWith('outside-page', 'hidden', false);
    expect(api.product).toHaveBeenCalledWith('outside-page');
    expect(component.selected()).toEqual(refreshed);
    expect(component.visibleImage(refreshed)).toBeUndefined();
  });

  it('requires confirmation before deleting an image', async () => {
    const api = {
      deleteImage: vi.fn().mockResolvedValue(undefined),
      product: vi.fn().mockResolvedValue(product),
      products: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
    };
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [provideHttpClient(), provideRouter([]), { provide: ActivatedRoute, useValue: { snapshot: { data: { admin: true } } } },
        { provide: CatalogApi, useValue: api }],
    });
    const component = TestBed.createComponent(Catalog).componentInstance;
    component.editProduct(product);
    await component.deleteImage('image');
    expect(api.deleteImage).not.toHaveBeenCalled();
    component.imageToDelete = 'image';
    await component.deleteImage('image');
    expect(api.deleteImage).toHaveBeenCalledWith('outside-page', 'image');
    expect(component.notice()).toContain('queued');
  });

  it('retains parent categories when filtering for a child', () => {
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [provideHttpClient(), provideRouter([]), { provide: CatalogApi, useValue: {} }],
    });
    const component = TestBed.createComponent(Catalog).componentInstance;
    component.categories.set([
      { id: 'root', parentId: null, name: 'Computers', slug: 'computers', sortOrder: 0, active: true },
      { id: 'child', parentId: 'root', name: 'Gaming laptops', slug: 'gaming', sortOrder: 0, active: true },
    ]);
    component.categoryFilter.set('gaming');

    expect(component.tree().map(category => category.id)).toEqual(['root']);
    expect(component.tree()[0].children.map(category => category.id)).toEqual(['child']);
  });

  it('switches to quote-only corporate mode and submits a product inquiry', async () => {
    const corporate = { options: vi.fn().mockResolvedValue({ whatsappUrl: null }),
      send: vi.fn().mockResolvedValue(undefined) };
    const api = { categories: vi.fn().mockResolvedValue([]),
      products: vi.fn().mockResolvedValue({ items: [product], nextCursor: null }) };
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [provideHttpClient(), provideRouter([]), { provide: CatalogApi, useValue: api },
        { provide: CorporateApi, useValue: corporate }, { provide: CartApi, useValue: { add: vi.fn() } }],
    });
    const fixture = TestBed.createComponent(Catalog);
    const component = fixture.componentInstance;
    await component.ngOnInit();
    component.chooseChannel('CORPORATE');
    await vi.waitFor(() => expect(component.contactLoaded()).toBe(true));
    component.selected.set(product);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Contact us for a quote');
    expect(fixture.nativeElement.textContent).not.toContain('Add to cart');
    const honeypot = fixture.nativeElement.querySelector('#inquiry-website') as HTMLInputElement;
    expect(honeypot.tabIndex).toBe(-1);
    expect(honeypot.closest('[aria-hidden="true"]')).not.toBeNull();
    component.inquiry = { name: 'Buyer', phone: '+96512345678', email: '', message: 'Please quote', website: '' };
    await component.sendInquiry(product);
    expect(corporate.send).toHaveBeenCalledWith({
      productId: product.id, name: 'Buyer', phone: '+96512345678', email: null, message: 'Please quote', website: '',
    });
    corporate.send.mockRejectedValueOnce(new HttpErrorResponse({ status: 429 }));
    await component.sendInquiry(product);
    expect(component.error()).toContain('try again later');
  });

  it('displays a challenge and resubmits the entered answer', async () => {
    const corporate = { send: vi.fn().mockRejectedValueOnce(new HttpErrorResponse({
      status: 428, error: { challengeId: 'challenge-id', challengeImage: 'YWJjZA==' },
    })).mockResolvedValueOnce(undefined) };
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [provideHttpClient(), provideRouter([]), { provide: CatalogApi, useValue: {} },
        { provide: CorporateApi, useValue: corporate }],
    });
    const fixture = TestBed.createComponent(Catalog);
    const component = fixture.componentInstance;
    component.inquiry = { name: 'Buyer', phone: '+96512345678', email: '', message: 'Please quote', website: '' };
    component.channel.set('CORPORATE');
    component.selected.set(product);
    await component.sendInquiry(product);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('#inquiry-challenge')).not.toBeNull();
    expect(component.inquiry.message).toBe('Please quote');
    component.challengeAnswer = 'ABC23';
    await component.sendInquiry(product);
    expect(corporate.send).toHaveBeenLastCalledWith(expect.objectContaining({
      challengeId: 'challenge-id', challengeAnswer: 'ABC23',
    }));
    expect(component.inquiryChallenge()).toBeNull();
  });
});
