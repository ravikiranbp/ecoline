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
    <header class="head">
      <p class="eyebrow">Stock</p>
      <h1>Inventory</h1>
      <p class="hint">Adjust stock using a positive or negative delta and a reason. Reserved stock cannot be removed.</p>
    </header>
    @if (error()) { <p class="alert alert--danger" role="alert" animate.enter="fx-rise-in">{{ error() }}</p> }
    @if (notice()) { <p class="alert alert--ok" role="status" animate.enter="fx-rise-in">{{ notice() }}</p> }
    @if (loading()) { <p class="muted" role="status">Loading...</p> }
    <div class="table-wrap">
      <table>
        <thead><tr><th scope="col">Product</th><th scope="col" class="num">On hand</th><th scope="col" class="num">Reserved</th>
          <th scope="col" class="num">Available</th><th scope="col"><span class="sr-only">Actions</span></th></tr></thead>
        <tbody>
          @for (item of items(); track item.productId) {
            <tr [class.flash]="flashed() === item.productId" [class.inactive]="!item.active">
              <td>
                <strong data-mt>{{ item.name }}</strong> @if (!item.active) { <span class="status">(inactive)</span> }
                <div class="muted u-mono">SKU {{ item.sku }}</div>
                <div class="avail-bar" aria-hidden="true">
                  <span class="reserved" [style.inline-size.%]="share(item.reserved, item.onHand)"></span>
                  <span class="available" [style.inline-size.%]="share(item.available, item.onHand)"></span>
                </div>
              </td>
              <td class="num u-mono" data-label="On hand">{{ item.onHand }}</td>
              <td class="num u-mono" data-label="Reserved">{{ item.reserved }}</td>
              <td class="num u-mono" data-label="Available" [class.low]="item.available <= 2">{{ item.available }}</td>
              <td class="end">
                @if (editing() !== item.productId) {
                  <button type="button" class="btn btn--ghost" (click)="start(item.productId)">Adjust</button>
                }
              </td>
            </tr>
            @if (editing() === item.productId) {
              <tr class="editor"><td colspan="5">
                <form #adjustment="ngForm" (ngSubmit)="adjust(item.productId)" animate.enter="fx-rise-in">
                  <span class="stepper">
                    <button type="button" class="btn" (click)="step(-1)" aria-label="Decrease adjustment">−</button>
                    <label>Change in quantity
                      <input class="u-mono" name="delta" type="number" step="1" [(ngModel)]="delta" required>
                    </label>
                    <button type="button" class="btn" (click)="step(1)" aria-label="Increase adjustment">+</button>
                  </span>
                  <label class="grow">Reason
                    <input name="reason" [(ngModel)]="reason" maxlength="1000" required>
                  </label>
                  <button type="submit" class="btn btn--primary" [disabled]="adjustment.invalid || loading()">Apply adjustment</button>
                  <button type="button" class="btn btn--ghost" (click)="editing.set(null)" [disabled]="loading()">Cancel</button>
                  @if (delta) {
                    <p class="preview" [class.bad]="item.onHand + delta < item.reserved">New on hand: <span class="u-mono">{{ item.onHand + delta }}</span>
                      @if (item.onHand + delta < item.reserved) { (below reserved {{ item.reserved }}: will be rejected) }</p>
                  }
                </form>
              </td></tr>
            }
          }
        </tbody>
      </table>
    </div>
    @if (cursor()) {
      <button type="button" class="btn more" [disabled]="loading()" (click)="load(cursor() ?? undefined)">Load more</button>
    }
  `,
  styleUrls: ['./admin-table.scss', './admin-table.device.scss'],
})export class Inventory implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);
  private readonly router = inject(Router);
  readonly items = signal<StockItem[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly loading = signal(false);
  readonly editing = signal<string | null>(null);
  readonly flashed = signal<string | null>(null);
  delta: number | null = null;
  reason = '';

  ngOnInit(): void { void this.load(); }

  share(part: number, whole: number): number {
    return whole > 0 ? Math.max(0, Math.min(100, (part / whole) * 100)) : 0;
  }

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
      this.flashed.set(productId);
      setTimeout(() => { if (this.flashed() === productId) this.flashed.set(null); }, 1600);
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
