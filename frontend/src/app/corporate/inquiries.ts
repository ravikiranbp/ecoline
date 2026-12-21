import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { CorporateApi, Inquiry } from './corporate-api';

@Component({
  selector: 'app-inquiries',
  template: `
    <h1>Corporate inquiries</h1>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (loading()) { <p role="status">Loading...</p> }
    @if (!loading() && !inquiries().length && !error()) { <p>No inquiries yet.</p> }
    @for (inquiry of inquiries(); track inquiry.id) {
      <article>
        <h2>{{ inquiry.name }}</h2>
        <p>Product ID: {{ inquiry.productId }}</p>
        <p>Phone: {{ inquiry.phone }}</p>
        @if (inquiry.email) { <p>Email: {{ inquiry.email }}</p> }
        <p>{{ inquiry.message }}</p>
        <p>Received: {{ inquiry.createdAt }}</p>
      </article>
    }
    @if (cursor()) {
      <button type="button" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }`],
})
export class Inquiries implements OnInit {
  private readonly api = inject(CorporateApi);
  private readonly router = inject(Router);
  readonly inquiries = signal<Inquiry[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly loading = signal(false);

  ngOnInit(): void { void this.load(); }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await this.api.inquiries(after);
      this.inquiries.set(after ? [...this.inquiries(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        await this.router.navigateByUrl('/admin/login');
      } else {
        this.error.set(errorMessage(error));
      }
    } finally {
      this.loading.set(false);
    }
  }
}
