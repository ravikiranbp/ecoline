import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { CartApi } from '../cart/cart-api';
import { CustomerApi } from './customer-api';

@Component({
  imports: [FormsModule],
  template: `
    <h1>Customer sign in</h1>
    <p>New account registration and password recovery are not available until verification is configured.</p>
    <button type="button" [disabled]="busy()" (click)="continueAsGuest()">Continue as a guest</button>
    <form #form="ngForm" (ngSubmit)="submit()">
      <label for="customer-identifier">Email or mobile number</label>
      <input id="customer-identifier" name="identifier" [(ngModel)]="identifier"
             autocomplete="username" required maxlength="254">
      <label for="customer-password">Password</label>
      <input id="customer-password" name="password" [(ngModel)]="password" type="password"
             autocomplete="current-password" required maxlength="72">
      @if (error()) { <p role="alert">{{ error() }}</p> }
      <button type="submit" [disabled]="form.invalid || busy()">Sign in</button>
    </form>
  `,
  styles: [`form { display: grid; gap: .5rem; max-inline-size: 30rem; }`],
})
export class CustomerLogin {
  private readonly api = inject(CustomerApi);
  private readonly carts = inject(CartApi);
  private readonly router = inject(Router);
  readonly busy = signal(false);
  readonly error = signal('');
  identifier = '';
  password = '';

  async submit(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.login(this.identifier, this.password);
      this.password = '';
      await this.carts.prepare();
      await this.router.navigateByUrl('/cart');
    } catch (error) {
      this.error.set(error instanceof HttpErrorResponse && error.status === 401
        ? 'Email, phone or password is incorrect.' : errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }

  async continueAsGuest(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.logout();
      await this.router.navigateByUrl('/cart');
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally { this.busy.set(false); }
  }
}
