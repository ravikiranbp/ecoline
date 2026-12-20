import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export interface InquiryInput {
  productId: string; name: string; phone: string; email: string | null; message: string;
  website: string;
  challengeId?: string;
  challengeAnswer?: string;
}
export interface Inquiry extends Omit<InquiryInput, 'website'> { id: string; createdAt: string }
export interface InquiryPage { items: Inquiry[]; nextCursor: string | null }

@Injectable({ providedIn: 'root' })
export class CorporateApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  options(): Promise<{ whatsappUrl: string | null }> {
    return firstValueFrom(this.http.get<{ whatsappUrl: string | null }>('/api/corporate/contact-options'));
  }

  async send(inquiry: InquiryInput): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.post('/api/corporate/inquiries', inquiry, { headers }));
  }

  inquiries(after?: string): Promise<InquiryPage> {
    return firstValueFrom(this.http.get<InquiryPage>('/api/admin/corporate/inquiries',
      { params: after ? { after } : {} }));
  }
}
