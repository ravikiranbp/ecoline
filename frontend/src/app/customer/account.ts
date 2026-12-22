import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { CustomerApi, CustomerOrder, CustomerOrderSummary, CustomerProfile } from './customer-api';
import { CustomerSession } from './customer-session';
import { addressView } from '../shared/address-text';

@Component({
  imports: [DatePipe, FormsModule, RouterLink],
  template: `
    <h1>My account</h1>
    @if (error()) { <p role="alert">{{ error() }}</p> }
    @if (notice()) { <p role="status">{{ notice() }}</p> }
    @if (signedOut()) {
      <p><a routerLink="/account/login">Sign in or continue as a guest</a>.</p>
    }
    @if (profile(); as user) {
      <p>Signed in as {{ user.displayName }}</p>
      <button type="button" [disabled]="busy()" (click)="logout()">Sign out</button>
      <h2>My orders</h2>
      @if (!orders().length) { <p>No account orders yet. Guest orders are not linked to your account.</p> }
      @for (order of orders(); track order.id) {
        <p>{{ order.orderNumber }} · {{ order.status }} · KWD {{ order.total }}
          <button type="button" [disabled]="busy()" (click)="open(order.id)">View</button></p>
      }
      @if (cursor()) {
        <button type="button" [disabled]="busy()" (click)="loadMore()">Load more</button>
      }
      @if (selected(); as order) {
        <section>
          <h3>{{ order.orderNumber }}</h3>
          <p>{{ order.status }} · {{ order.createdAt | date:'medium' }} · KWD {{ order.total }}</p>
          <p>{{ order.customerName }} · {{ order.customerPhone }}</p>
          <p class="addr">@let addr = addressView(order.address); @for (line of addr.lines; track $index) { <span class="addr-line">{{ line }}</span> } @if (addr.mapUrl) { <a class="addr-map" [href]="addr.mapUrl" target="_blank" rel="noopener noreferrer">Open location in Google Maps</a> }</p>
          @if (order.notes) { <p>{{ order.notes }}</p> }
          <ul>@for (item of order.items; track item.productId) {
            <li>{{ item.name }} ({{ item.sku }}) × {{ item.quantity }} — KWD {{ item.lineTotal }}</li>
          }</ul>
        </section>
      }
      <h2>Change password</h2>
      <p>Changing your password signs out all customer sessions, not staff sessions.</p>
      <form #passwordForm="ngForm" (ngSubmit)="changePassword()">
        <label for="current-password">Current password</label>
        <input id="current-password" name="current" type="password" autocomplete="current-password"
               [(ngModel)]="currentPassword" required maxlength="72">
        <label for="new-password">New password (at least 12 characters)</label>
        <input id="new-password" name="new" type="password" autocomplete="new-password"
               [(ngModel)]="newPassword" required minlength="12" maxlength="72">
        <button type="submit" [disabled]="busy() || passwordForm.invalid">Change password</button>
      </form>
    }
  `,
  styles: [`section { border: 1px solid var(--border-hairline); background: var(--bg-surface); padding: 1rem; margin-block: 1rem; }
    form { display: grid; gap: .5rem; max-inline-size: 30rem; }`],
})
export class CustomerAccount implements OnInit {
  protected readonly addressView = addressView;
  private readonly api = inject(CustomerApi);
  private readonly session = inject(CustomerSession);
  readonly profile = signal<CustomerProfile | null>(null);
  readonly orders = signal<CustomerOrderSummary[]>([]);
  readonly cursor = signal<string | null>(null);
  readonly selected = signal<CustomerOrder | null>(null);
  readonly signedOut = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  currentPassword = '';
  newPassword = '';

  async ngOnInit(): Promise<void> {
    this.busy.set(true);
    try {
      this.profile.set(await this.api.me());
      await this.readPage();
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        this.profile.set(null);
        this.signedOut.set(true);
      } else this.error.set(errorMessage(error));
    } finally { this.busy.set(false); }
  }

  async loadMore(): Promise<void> {
    const cursor = this.cursor();
    if (!cursor) return;
    await this.run(() => this.readPage(cursor));
  }
  async open(id: string): Promise<void> {
    await this.run(async () => this.selected.set(await this.api.order(id)));
  }
  async logout(): Promise<void> {
    await this.run(async () => {
      await this.api.logout();
      this.session.clear();
      this.profile.set(null);
      this.orders.set([]);
      this.selected.set(null);
      this.signedOut.set(true);
    });
  }
  async changePassword(): Promise<void> {
    if (new TextEncoder().encode(this.newPassword).length > 72) {
      this.error.set('Password must not exceed 72 UTF-8 bytes.');
      return;
    }
    await this.run(async () => {
      await this.api.changePassword(this.currentPassword, this.newPassword);
      this.currentPassword = this.newPassword = '';
      this.profile.set(null);
      this.orders.set([]);
      this.selected.set(null);
      this.signedOut.set(true);
      this.notice.set('Password changed. Sign in again.');
    });
  }
  private async readPage(after?: string): Promise<void> {
    const page = await this.api.orders(after);
    this.orders.set(after ? [...this.orders(), ...page.items] : page.items);
    this.cursor.set(page.nextCursor);
  }
  private async run(request: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try { await request(); }
    catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        this.profile.set(null);
        this.orders.set([]);
        this.selected.set(null);
        this.signedOut.set(true);
      }
      this.error.set(errorMessage(error));
    }
    finally { this.busy.set(false); }
  }
}
