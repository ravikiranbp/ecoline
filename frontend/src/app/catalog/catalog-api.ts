import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export type Channel = 'RETAIL' | 'CORPORATE';
export type Visibility = Channel | 'BOTH';

export interface Category {
  id: string;
  parentId: string | null;
  slug: string;
  name: string;
  sortOrder: number;
  active: boolean;
}
export type CategoryInput = Omit<Category, 'id'>;

export interface Price {
  channel: Channel;
  minQuantity: number;
  /** Price charged (after the best running discount on the storefront; the list price in the editor). */
  unitPrice: string;
  /** List price (MRP), set only when a discount lowers the storefront price. */
  listPrice?: string | null;
  discountLabel?: string | null;
}

export type DiscountScope = 'PRODUCT' | 'CATEGORY';
export type DiscountKind = 'PERCENT' | 'AMOUNT';
export type DiscountStatus = 'RUNNING' | 'SCHEDULED' | 'ENDED' | 'PAUSED';
export interface DiscountInput {
  scope: DiscountScope;
  productId: string | null;
  categoryId: string | null;
  channel: Visibility;
  kind: DiscountKind;
  value: string;
  label: string | null;
  startsAt: string | null;
  endsAt: string | null;
  active: boolean;
  version?: number;
}
export interface Discount extends DiscountInput {
  id: string;
  productName: string | null;
  categoryName: string | null;
  status: DiscountStatus;
  version: number;
}
export interface TierPrice { channel: Channel; minQuantity: number; listPrice: string; unitPrice: string; discountLabel: string | null }

export interface ProductImage { id: string; altText: string; sortOrder: number; active: boolean }
export interface Product {
  id: string;
  categoryId: string;
  sku: string;
  name: string;
  brand?: string | null;
  description: string;
  specifications: string;
  active: boolean;
  storefrontChannel: Visibility;
  version: number;
  prices: Price[];
  images: ProductImage[];
  inStock: boolean | null;
  /** Average approved rating ("4.3"), or null when there are no reviews. */
  rating?: string | null;
  bestSeller?: boolean;
  /** Rounded-down "N+ bought in past month" threshold from real confirmed orders, or null. */
  boughtLastMonth?: number | null;
}
export type ProductInput = Omit<Product, 'id' | 'images' | 'inStock' | 'rating' | 'bestSeller' | 'boughtLastMonth'>;
export interface ProductPage { items: Product[]; nextCursor: string | null }

export type ProductSort = 'FEATURED' | 'RELEVANCE' | 'PRICE_ASC' | 'PRICE_DESC' | 'RATING' | 'NEWEST' | 'BEST_SELLING';
export interface ProductFilters {
  minPrice: string | null;
  maxPrice: string | null;
  brands: string[];
  minRating: number | null;
  inStock: boolean;
  /** Attribute name -> selected values (OR within a name, AND across names). */
  attributes: Record<string, string[]>;
}
export const NO_FILTERS: ProductFilters = { minPrice: null, maxPrice: null, brands: [], minRating: null, inStock: false, attributes: {} };
export interface FacetCount { value: string; count: number }
export interface Facets {
  total: number;
  minPrice: string | null;
  maxPrice: string | null;
  brands: FacetCount[];
  ratings: { minRating: number; count: number }[];
  inStock: number | null;
  attributes: { name: string; values: FacetCount[] }[];
}

@Injectable({ providedIn: 'root' })
export class CatalogApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  categories(admin: boolean): Promise<Category[]> {
    return firstValueFrom(this.http.get<Category[]>(admin ? '/api/admin/categories' : '/api/categories'));
  }

  products(admin: boolean, channel: Channel, search: string, categoryId: string | null, after?: string,
           sort: ProductSort = 'FEATURED', filters: ProductFilters = NO_FILTERS): Promise<ProductPage> {
    const params: Record<string, string | string[]> = { search };
    if (!admin) {
      params['channel'] = channel;
      if (sort !== 'FEATURED') params['sort'] = sort;
      Object.assign(params, filterParams(filters));
    }
    if (categoryId) params['categoryId'] = categoryId;
    if (after) params['after'] = after;
    return firstValueFrom(this.http.get<ProductPage>(admin ? '/api/admin/products' : '/api/products', { params }));
  }

  facets(channel: Channel, search: string, categoryId: string | null): Promise<Facets> {
    const params: Record<string, string> = { channel, search };
    if (categoryId) params['categoryId'] = categoryId;
    return firstValueFrom(this.http.get<Facets>('/api/products/facets', { params }));
  }

  suggestions(channel: Channel, q: string): Promise<string[]> {
    return firstValueFrom(this.http.get<string[]>('/api/products/suggestions', { params: { channel, q } }));
  }

  product(id: string): Promise<Product> {
    return firstValueFrom(this.http.get<Product>(`/api/admin/products/${encodeURIComponent(id)}`));
  }

  /** Storefront product as visible in the given channel (404 when hidden or inactive). */
  publicProduct(id: string, channel: Channel): Promise<Product> {
    return firstValueFrom(this.http.get<Product>(`/api/products/${encodeURIComponent(id)}`, { params: { channel } }));
  }

  async saveCategory(id: string | null, category: CategoryInput): Promise<Category> {
    const headers = await this.csrf.headers();
    return firstValueFrom(id
      ? this.http.put<Category>(`/api/admin/categories/${encodeURIComponent(id)}`, category, { headers })
      : this.http.post<Category>('/api/admin/categories', category, { headers }));
  }

  async saveProduct(id: string | null, product: ProductInput): Promise<Product> {
    const headers = await this.csrf.headers();
    return firstValueFrom(id
      ? this.http.put<Product>(`/api/admin/products/${encodeURIComponent(id)}`, product, { headers })
      : this.http.post<Product>('/api/admin/products', product, { headers }));
  }

  async upload(productId: string, file: File, altText: string): Promise<ProductImage> {
    const headers = await this.csrf.headers();
    const body = new FormData();
    body.set('file', file);
    body.set('altText', altText);
    return firstValueFrom(this.http.post<ProductImage>(
      `/api/admin/products/${encodeURIComponent(productId)}/images`, body, { headers }));
  }

  async setImageVisibility(productId: string, imageId: string, active: boolean): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.put(
      `/api/admin/products/${encodeURIComponent(productId)}/images/${encodeURIComponent(imageId)}/visibility`,
      { active }, { headers, responseType: 'text' }));
  }

  /** Saves the gallery order; the first image is the main picture. */
  async reorderImages(productId: string, imageIds: string[]): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.put(`/api/admin/products/${encodeURIComponent(productId)}/images/order`,
      { imageIds }, { headers, responseType: 'text' }));
  }

  discounts(appliesTo?: string): Promise<Discount[]> {
    const params: Record<string, string> = appliesTo ? { appliesTo } : {};
    return firstValueFrom(this.http.get<Discount[]>('/api/admin/discounts', { params }));
  }

  async saveDiscount(id: string | null, discount: DiscountInput): Promise<Discount> {
    const headers = await this.csrf.headers();
    return firstValueFrom(id
      ? this.http.put<Discount>(`/api/admin/discounts/${encodeURIComponent(id)}`, discount, { headers })
      : this.http.post<Discount>('/api/admin/discounts', discount, { headers }));
  }

  async deleteDiscount(id: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete(`/api/admin/discounts/${encodeURIComponent(id)}`, { headers, responseType: 'text' }));
  }

  /** List and current (discounted) price per tier, for the product editor. */
  pricing(productId: string): Promise<TierPrice[]> {
    return firstValueFrom(this.http.get<TierPrice[]>(`/api/admin/products/${encodeURIComponent(productId)}/pricing`));
  }

  async deleteImage(productId: string, imageId: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete(
      `/api/admin/products/${encodeURIComponent(productId)}/images/${encodeURIComponent(imageId)}`,
      { headers, responseType: 'text' }));
  }
}

/** Query parameters for the storefront product filters (empty values are omitted). */
export function filterParams(filters: ProductFilters): Record<string, string | string[]> {
  const params: Record<string, string | string[]> = {};
  if (filters.minPrice) params['minPrice'] = filters.minPrice;
  if (filters.maxPrice) params['maxPrice'] = filters.maxPrice;
  if (filters.brands.length) params['brand'] = filters.brands;
  if (filters.minRating) params['minRating'] = String(filters.minRating);
  if (filters.inStock) params['inStock'] = 'true';
  const attrs = Object.entries(filters.attributes).flatMap(([name, values]) => values.map(value => name + ':' + value));
  if (attrs.length) params['attr'] = attrs;
  return params;
}

/** Number of active filter selections (for badges such as "Filters (3)"). */
export function activeFilterCount(filters: ProductFilters): number {
  return (filters.minPrice || filters.maxPrice ? 1 : 0) + filters.brands.length + (filters.minRating ? 1 : 0)
    + (filters.inStock ? 1 : 0) + Object.values(filters.attributes).reduce((sum, values) => sum + values.length, 0);
}
