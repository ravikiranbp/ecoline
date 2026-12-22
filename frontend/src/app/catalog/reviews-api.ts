import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export type ReviewStatus = 'PENDING' | 'APPROVED' | 'REJECTED';
export type ReviewEligibility = 'SIGN_IN_REQUIRED' | 'NOT_PURCHASED' | 'CAN_REVIEW' | 'ALREADY_REVIEWED';
export interface StarCount { stars: number; count: number }
export interface ReviewSummary { count: number; average: string | null; distribution: StarCount[] }
export interface Review { id: string; rating: number; title: string; body: string; authorName: string; createdAt: string }
export interface ProductReviews { summary: ReviewSummary; items: Review[]; nextCursor: string | null }
export interface EligibilityView { status: ReviewEligibility; reviewStatus: ReviewStatus | null }
export interface NewReview { productId: string; rating: number; title: string; body: string }
export interface QueueItem {
  id: string; productId: string; productName: string; rating: number; title: string; body: string;
  authorName: string; status: ReviewStatus; createdAt: string;
}
export interface QueuePage { items: QueueItem[]; nextCursor: string | null }

@Injectable({ providedIn: 'root' })
export class ReviewsApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  list(productId: string, after?: string): Promise<ProductReviews> {
    return firstValueFrom(this.http.get<ProductReviews>(`/api/products/${encodeURIComponent(productId)}/reviews`,
      { params: after ? { after } : {} }));
  }
  eligibility(productId: string): Promise<EligibilityView> {
    return firstValueFrom(this.http.get<EligibilityView>('/api/customer/reviews/eligibility', { params: { productId } }));
  }
  async submit(review: NewReview): Promise<{ id: string; status: ReviewStatus }> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.post<{ id: string; status: ReviewStatus }>('/api/customer/reviews', review, { headers }));
  }
  alsoBought(productId: string): Promise<string[]> {
    return firstValueFrom(this.http.get<string[]>(`/api/products/${encodeURIComponent(productId)}/also-bought`));
  }
  queue(status: ReviewStatus, after?: string): Promise<QueuePage> {
    return firstValueFrom(this.http.get<QueuePage>('/api/admin/reviews', { params: after ? { status, after } : { status } }));
  }
  async moderate(id: string, decision: 'approve' | 'reject'): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.post(`/api/admin/reviews/${encodeURIComponent(id)}/${decision}`, {},
      { headers, responseType: 'text' }));
  }
}
