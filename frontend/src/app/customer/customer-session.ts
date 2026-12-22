import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { CustomerApi, CustomerProfile } from './customer-api';

/** Signed-in customer for app chrome (e.g. the phone tab bar). `undefined` until the first check completes. */
@Injectable({ providedIn: 'root' })
export class CustomerSession {
  private readonly api = inject(CustomerApi);
  readonly profile = signal<CustomerProfile | null | undefined>(undefined);

  async refresh(): Promise<void> {
    try {
      this.profile.set(await this.api.me());
    } catch (error) {
      if (error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)) this.profile.set(null);
    }
  }

  clear(): void { this.profile.set(null); }
}
