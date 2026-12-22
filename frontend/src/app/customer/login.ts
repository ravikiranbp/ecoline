import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { LowercaseInput } from '../shared/lowercase-input';
import { AsciiDigitsInput } from '../shared/ascii-digits';
import { ActivatedRoute, Router } from '@angular/router';
import { errorMessage } from '../admin/staff-api';
import { CartApi } from '../cart/cart-api';
import { CustomerApi } from './customer-api';
import { CustomerSession } from './customer-session';

@Component({
  imports: [FormsModule, LowercaseInput, AsciiDigitsInput],
  template: `
    <h1>Customer sign in</h1>
    <p>New account registration and password recovery are not available until verification is configured.</p>
    <button type="button" [disabled]="busy()" (click)="continueAsGuest()">Continue as a guest</button>
    <form #form="ngForm" (ngSubmit)="submit()">
      <label for="customer-identifier">Email or mobile number</label>
      <input id="customer-identifier" name="identifier" appLowercase appAsciiDigits dir="ltr" [(ngModel)]="identifier"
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
  private readonly session = inject(CustomerSession);
  // Only same-site product pages are accepted, so the parameter cannot become an open redirect.
  private readonly returnUrl = (() => {
    const url = inject(ActivatedRoute).snapshot.queryParamMap.get('returnUrl') ?? '';
    return /^\/products\/[0-9a-f-]{36}(\?channel=corporate)?(#reviews)?$/.test(url) ? url : '/cart';
  })();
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
      void this.session.refresh();
      await this.router.navigateByUrl(this.returnUrl);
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
      this.session.clear();
      await this.router.navigateByUrl('/cart');
    } catch (error) {
      this.error.set(errorMessage(error));
    } finally { this.busy.set(false); }
  }
}
