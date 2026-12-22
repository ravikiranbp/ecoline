import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { LowercaseInput } from '../shared/lowercase-input';
import { Router } from '@angular/router';
import { StaffApi, StaffRole, StaffUser, errorMessage } from './staff-api';
import { StaffSession } from '../core/staff-session';

@Component({
  selector: 'app-staff',
  imports: [FormsModule, LowercaseInput],
  templateUrl: './staff.html',
  styleUrl: './staff.scss',
})
export class Staff implements OnInit {
  private readonly api = inject(StaffApi);
  private readonly router = inject(Router);
  private readonly session = inject(StaffSession);
  readonly users = signal<StaffUser[]>([]);
  readonly current = signal<StaffUser | null>(null);
  readonly cursor = signal<string | null>(null);
  readonly error = signal('');
  readonly notice = signal('');
  readonly busy = signal(false);
  readonly ready = signal(false);
  editing: StaffUser | null = null;
  email = '';
  displayName = '';
  password = '';
  enabled = true;
  admin = false;
  manager = false;
  associate = false;

  async ngOnInit(): Promise<void> {
    this.busy.set(true);
    try {
      this.current.set(await this.api.me());
      await this.loadPage();
      this.ready.set(true);
    } catch (error) {
      await this.showError(error);
    } finally {
      this.busy.set(false);
    }
  }

  async loadMore(): Promise<void> {
    const cursor = this.cursor();
    if (!cursor) return;
    this.busy.set(true);
    try {
      await this.loadPage(cursor);
    } catch (error) {
      await this.showError(error);
    } finally {
      this.busy.set(false);
    }
  }

  edit(user: StaffUser): void {
    this.editing = user;
    this.email = user.email;
    this.displayName = user.displayName;
    this.enabled = user.enabled;
    this.admin = user.roles.includes('ADMIN');
    this.manager = user.roles.includes('MANAGER');
    this.associate = user.roles.includes('ASSOCIATE');
    this.password = '';
    this.notice.set('');
    this.error.set('');
  }

  reset(): void {
    this.editing = null;
    this.email = '';
    this.displayName = '';
    this.password = '';
    this.enabled = true;
    this.admin = this.manager = this.associate = false;
  }

  async save(): Promise<void> {
    const roles: StaffRole[] = [];
    if (this.admin) roles.push('ADMIN');
    if (this.manager) roles.push('MANAGER');
    if (this.associate) roles.push('ASSOCIATE');
    if (!roles.length) {
      this.error.set('Select at least one role.');
      return;
    }
    if (this.password && new TextEncoder().encode(this.password).length > 72) {
      this.error.set('Password must not exceed 72 UTF-8 bytes.');
      return;
    }
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    try {
      const target = this.editing;
      if (target) {
        await this.api.update(target.id, {
          displayName: this.displayName.trim(), enabled: this.enabled, roles,
          password: this.password || null,
        });
        if (target.id === this.current()?.id) {
          this.password = '';
          this.session.reset();
          await this.router.navigate(['/admin/login'], { queryParams: { updated: '1' } });
          return;
        }
      } else {
        await this.api.create({
          email: this.email.trim(), displayName: this.displayName.trim(),
          password: this.password, roles,
        });
      }
      this.reset();
      await this.loadPage();
      this.notice.set('Staff account saved.');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.busy.set(false);
    }
  }

  async logout(): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.logout();
      this.session.reset();
      await this.router.navigateByUrl('/admin/login');
    } catch (error) {
      await this.showError(error);
    } finally {
      this.busy.set(false);
    }
  }

  private async loadPage(after?: string): Promise<void> {
    const page = await this.api.list(after);
    this.users.set(after ? [...this.users(), ...page.items] : page.items);
    this.cursor.set(page.nextCursor);
  }

  private async showError(error: unknown): Promise<void> {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      this.session.reset();
      await this.router.navigateByUrl('/admin/login');
      return;
    }
    this.error.set(errorMessage(error));
  }
}
