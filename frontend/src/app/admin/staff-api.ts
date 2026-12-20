import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Csrf } from '../core/csrf';

export type StaffRole = 'ADMIN' | 'MANAGER' | 'ASSOCIATE';

export interface StaffUser {
  id: string;
  email: string;
  displayName: string;
  enabled: boolean;
  roles: StaffRole[];
}

export interface StaffPage {
  items: StaffUser[];
  nextCursor: string | null;
}

export interface StaffUpdate {
  displayName: string;
  enabled: boolean;
  roles: StaffRole[];
  password: string | null;
}

@Injectable({ providedIn: 'root' })
export class StaffApi {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(Csrf);

  async login(email: string, password: string): Promise<void> {
    const headers = await this.csrf.headers();
    const body = new URLSearchParams({ username: email, password });
    await firstValueFrom(this.http.post('/api/admin/session', body.toString(), {
      headers: headers.set('Content-Type', 'application/x-www-form-urlencoded'),
      responseType: 'text',
    }));
  }

  async logout(): Promise<void> {
    const headers = await this.csrf.headers();
    await firstValueFrom(this.http.delete('/api/admin/session', { headers, responseType: 'text' }));
  }

  me(): Promise<StaffUser> {
    return firstValueFrom(this.http.get<StaffUser>('/api/admin/users/me'));
  }

  list(after?: string): Promise<StaffPage> {
    return firstValueFrom(this.http.get<StaffPage>('/api/admin/users', {
      params: after ? { after } : {},
    }));
  }

  async create(input: { email: string; displayName: string; password: string; roles: StaffRole[] }): Promise<StaffUser> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.post<StaffUser>('/api/admin/users', input, { headers }));
  }

  async update(id: string, input: StaffUpdate): Promise<StaffUser> {
    const headers = await this.csrf.headers();
    return firstValueFrom(this.http.put<StaffUser>(`/api/admin/users/${encodeURIComponent(id)}`, input, { headers }));
  }

}

export function errorMessage(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0) return 'Cannot reach the server. Please try again.';
    if (error.status === 401) return 'Your session has expired. Please sign in again.';
    if (error.status === 403) return 'You do not have permission to perform this action.';
    if (typeof error.error?.detail === 'string') return error.error.detail;
    if (error.status === 400) return 'Please check the information entered.';
    if (error.status === 429) return 'Too many attempts. Please try again later.';
  }
  return 'The request could not be completed. Please try again.';
}
