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
  unitPrice: string;
}

export interface ProductImage { id: string; altText: string; sortOrder: number; active: boolean }
export interface Product {
  id: string;
  categoryId: string;
  sku: string;
  name: string;
  description: string;
  specifications: string;
  active: boolean;
  storefrontChannel: Visibility;
  version: number;
  prices: Price[];
  images: ProductImage[];
  inStock: boolean | null;
}
export type ProductInput = Omit<Product, 'id' | 'images' | 'inStock'>;
export interface ProductPage { items: Product[]; nextCursor: string | null }

@Injectable({ providedIn: 'root' })
export class CatalogApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  categories(admin: boolean): Promise<Category[]> {
    return firstValueFrom(this.http.get<Category[]>(admin ? '/api/admin/categories' : '/api/categories'));
  }

  products(admin: boolean, channel: Channel, search: string, categoryId: string | null, after?: string): Promise<ProductPage> {
    const params: Record<string, string> = { search };
    if (!admin) params['channel'] = channel;
    if (categoryId) params['categoryId'] = categoryId;
    if (after) params['after'] = after;
    return firstValueFrom(this.http.get<ProductPage>(admin ? '/api/admin/products' : '/api/products', { params }));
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

  async deleteImage(productId: string, imageId: string): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete(
      `/api/admin/products/${encodeURIComponent(productId)}/images/${encodeURIComponent(imageId)}`,
      { headers, responseType: 'text' }));
  }
}
