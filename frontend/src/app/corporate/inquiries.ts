import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { CorporateApi, Inquiry } from './corporate-api';

@Component({
  selector: 'app-inquiries',
  template: `
    <p class="eyebrow">B2B</p>
    <h1>Corporate inquiries</h1>
    @if (error()) { <p class="alert alert--danger" role="alert">{{ error() }}</p> }
    @if (loading()) { <p role="status">Loading...</p> }
    @if (!loading() && !inquiries().length && !error()) { <p>No inquiries yet.</p> }
    @for (inquiry of inquiries(); track inquiry.id) {
      <article animate.enter="fx-rise-in">
        <h2>{{ inquiry.name }}</h2>
        <p>Product ID: <span class="u-mono">{{ inquiry.productId }}</span></p>
        <p>Phone: <span class="u-mono">{{ inquiry.phone }}</span></p>
        @if (inquiry.email) { <p>Email: {{ inquiry.email }}</p> }
        <p>{{ inquiry.message }}</p>
        <p>Received: {{ inquiry.createdAt }}</p>
      </article>
    }
    @if (cursor()) {
      <button type="button" class="btn" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { padding: 1rem 1.1rem; margin-block: .85rem; border: 1px solid var(--border-hairline); border-radius: .75rem;
      background: var(--bg-surface); box-shadow: var(--highlight-inset); transition: var(--transition-interactive); }
    article:hover { border-color: var(--border-strong); }
    article p { margin-block: .3rem; color: var(--text-secondary); }
    article a { color: var(--accent-coral); }
    h2 { margin-block: 0 .4rem; font-size: 1.05rem; }
    .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; margin-block: 1rem; }
    select, input { min-block-size: 2.5rem; padding-inline: .75rem; border: 1px solid var(--border-strong); border-radius: .35rem;
      background: var(--bg-base, var(--bg-surface)); color: var(--text-primary); font: inherit; }
    form { display: grid; gap: .4rem; max-inline-size: 32rem; margin-block-start: .75rem; }
    label { color: var(--text-secondary); font-size: .85rem; }`],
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
