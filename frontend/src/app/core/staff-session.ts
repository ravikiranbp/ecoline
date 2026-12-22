import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';

export type StaffRole = 'ADMIN' | 'MANAGER' | 'ASSOCIATE';
export interface CurrentStaff { email: string; displayName: string; roles: StaffRole[] }

export interface AdminSection { path: string; label: string; roles: StaffRole[] }

/** Mirrors the backend @PreAuthorize rules for navigation only; the server remains authoritative. */
export const ADMIN_SECTIONS: AdminSection[] = [
  { path: '/admin', label: 'Dashboard', roles: ['ADMIN', 'MANAGER', 'ASSOCIATE'] },
  { path: '/admin/orders', label: 'Orders', roles: ['ADMIN', 'MANAGER', 'ASSOCIATE'] },
  { path: '/admin/inventory', label: 'Inventory', roles: ['ADMIN', 'MANAGER', 'ASSOCIATE'] },
  { path: '/admin/inquiries', label: 'Corporate inquiries', roles: ['ADMIN', 'MANAGER', 'ASSOCIATE'] },
  { path: '/admin/notifications', label: 'Notifications', roles: ['ADMIN', 'MANAGER'] },
  { path: '/admin/reviews', label: 'Reviews', roles: ['ADMIN', 'MANAGER'] },
  { path: '/admin/catalog', label: 'Catalog', roles: ['ADMIN'] },
  { path: '/admin/discounts', label: 'Discounts', roles: ['ADMIN'] },
  { path: '/admin/manager-sync', label: 'Manager.io sync', roles: ['ADMIN'] },
  { path: '/admin/staff', label: 'Staff', roles: ['ADMIN'] },
];

@Injectable({ providedIn: 'root' })
export class StaffSession {
  private readonly http = inject(HttpClient);
  private pending: Promise<CurrentStaff | null> | null = null;
  readonly current = signal<CurrentStaff | null>(null);
  readonly sections = computed(() => {
    const staff = this.current();
    return staff ? ADMIN_SECTIONS.filter(section => section.roles.some(role => staff.roles.includes(role))) : [];
  });

  /** Loads the signed-in staff member once; null when not signed in as staff. */
  load(): Promise<CurrentStaff | null> {
    this.pending ??= firstValueFrom(this.http.get<CurrentStaff>('/api/admin/me')).then(
      staff => { this.current.set(staff); return staff; },
      error => {
        this.pending = null;
        if (error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)) {
          this.current.set(null);
          return null;
        }
        throw error;
      });
    return this.pending;
  }

  /** Call after login, logout or account changes. */
  reset(): void {
    this.pending = null;
    this.current.set(null);
  }

  hasAny(roles: StaffRole[]): boolean {
    const staff = this.current();
    return !!staff && roles.some(role => staff.roles.includes(role));
  }
}

export function staffGuard(...roles: StaffRole[]): CanActivateFn {
  return async (_route, state) => {
    const session = inject(StaffSession);
    const router = inject(Router);
    let staff: CurrentStaff | null;
    try {
      staff = await session.load();
    } catch {
      return router.createUrlTree(['/admin/login']);
    }
    if (!staff) return router.createUrlTree(['/admin/login'], { queryParams: { returnUrl: state.url } });
    if (roles.length && !roles.some(role => staff.roles.includes(role))) {
      return router.createUrlTree(['/admin'], { queryParams: { denied: state.url } });
    }
    return true;
  };
}
