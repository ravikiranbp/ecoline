import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { LowercaseInput } from '../shared/lowercase-input';
import { ActivatedRoute, Router } from '@angular/router';
import { StaffApi, errorMessage } from './staff-api';
import { StaffSession } from '../core/staff-session';

@Component({
  selector: 'app-login',
  imports: [FormsModule, LowercaseInput],
  template: `
    <section class="panel">
      <h1>Staff sign in</h1>
      <p>Sign in with your staff account.</p>
      @if (accountUpdated) { <p role="status">Your account changed. Please sign in again.</p> }
      <form (ngSubmit)="submit()" #loginForm="ngForm">
        <label for="email">Email</label>
        <input id="email" name="email" type="email" autocomplete="username" required email
               [(ngModel)]="email">
        <label for="password">Password</label>
        <input id="password" name="password" type="password" autocomplete="current-password" required
               [(ngModel)]="password">
        @if (error()) { <p class="error" role="alert">{{ error() }}</p> }
        <button type="submit" [disabled]="loginForm.invalid || busy()">Sign in</button>
      </form>
    </section>
  `,
  styleUrl: './staff.scss',
})
export class Login {
  private readonly api = inject(StaffApi);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly session = inject(StaffSession);
  readonly accountUpdated = this.route.snapshot.queryParamMap.get('updated') === '1';
  readonly busy = signal(false);
  readonly error = signal('');
  email = '';
  password = '';

  async submit(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.login(this.email, this.password);
      this.password = '';
      this.session.reset();
      const returnUrl = this.route.snapshot.queryParamMap.get('returnUrl');
      await this.router.navigateByUrl(returnUrl?.startsWith('/admin') ? returnUrl : '/admin');
    } catch (error) {
      this.error.set(error instanceof HttpErrorResponse && error.status === 401
        ? 'Email or password is incorrect.' : errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
