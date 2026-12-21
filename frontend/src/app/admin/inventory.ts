import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';
import { errorMessage } from './staff-api';

interface StockItem {
  productId: string; sku: string; name: string; active: boolean;
  onHand: number; reserved: number; available: number;
}
interface StockPage { items: StockItem[]; nextCursor: string | null }

@Component({
  selector: 'app-inventory',
  imports: [FormsModule],
  template: `
    <h1>Inventory</h1>
    <p>Adjust stock using a positive or negative delta and a reason. Reserved stock cannot be removed.</p>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (notice()) { <p role="status">{{ notice() }}</p> }
    @if (loading()) { <p role="status">Loading...</p> }
    @for (item of items(); track item.productId) {
      <article>
        <h2>{{ item.name }} @if (!item.active) { (inactive) }</h2>
        <p>SKU {{ item.sku }} | On hand: {{ item.onHand }} | Reserved: {{ item.reserved }} | Available: {{ item.available }}</p>
        @if (editing() === item.productId) {
          <form #adjustment="ngForm" (ngSubmit)="adjust(item.productId)">
            <span class="stepper">
              <button type="button" (click)="step(-1)" aria-label="Decrease adjustment">−</button>
              <label>Change in quantity
                <input name="delta" type="number" step="1" [(ngModel)]="delta" required>
              </label>
              <button type="button" (click)="step(1)" aria-label="Increase adjustment">+</button>
            </span>
            @if (delta) {
              <p>New on hand: {{ item.onHand + delta }}
                @if (item.onHand + delta < item.reserved) { (below reserved {{ item.reserved }}: will be rejected) }</p>
            }
            <label>Reason
              <input name="reason" [(ngModel)]="reason" maxlength="1000" required>
            </label>
            <button type="submit" [disabled]="adjustment.invalid || loading()">Apply adjustment</button>
            <button type="button" (click)="editing.set(null)" [disabled]="loading()">Cancel</button>
          </form>
        } @else {
          <button type="button" (click)="start(item.productId)">Adjust</button>
        }
      </article>
    }
    @if (cursor()) {
      <button type="button" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styles: [`article { background: var(--bg-surface); border: 1px solid var(--border-hairline); padding: 1rem; margin-block: 1rem; }
    label { display: block; margin-block: .5rem; } input, button { margin-inline: .5rem; }
    .stepper { display: flex; align-items: center; } .stepper button { min-inline-size: 2rem; }`],
})
export class Inventory implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);
  private readonly router = inject(Router);
  readonly items = signal<StockItem[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly loading = signal(false);
  readonly editing = signal<string | null>(null);
  delta: number | null = null;
  reason = '';

  ngOnInit(): void { void this.load(); }

  step(change: number): void {
    this.delta = (this.delta ?? 0) + change;
  }

  start(productId: string): void {
    this.editing.set(productId);
    this.delta = null;
    this.reason = '';
    this.error.set('');
    this.notice.set('');
  }

  async load(after?: string): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await firstValueFrom(this.http.get<StockPage>('/api/admin/inventory',
        { params: after ? { after } : {} }));
      this.items.set(after ? [...this.items(), ...page.items] : page.items);
      this.cursor.set(page.nextCursor);
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  async adjust(productId: string): Promise<void> {
    if (this.delta === null || !Number.isSafeInteger(this.delta) || this.delta === 0 || !this.reason.trim()) {
      this.error.set('Enter a non-zero whole number and a reason.');
      return;
    }
    this.loading.set(true);
    this.error.set('');
    try {
      const headers = await this.csrf.headers();
      const stock = await firstValueFrom(this.http.post<{ onHand: number; reserved: number; available: number }>(
        `/api/admin/inventory/${encodeURIComponent(productId)}/adjustments`,
        { delta: this.delta, reason: this.reason.trim() }, { headers }));
      this.items.update(items => items.map(item => item.productId === productId ? { ...item, ...stock } : item));
      this.editing.set(null);
      this.notice.set('Inventory adjusted and recorded.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.loading.set(false);
    }
  }

  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) await this.router.navigateByUrl('/admin/login');
    else this.error.set(errorMessage(error));
  }
}
