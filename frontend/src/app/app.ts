import { Component, OnInit, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { OrderReminders } from './admin/order-reminders';
import { StaffApi } from './admin/staff-api';
import { CartDrawer } from './cart/cart-drawer';
import { CartStore } from './cart/cart-store';
import { StaffSession } from './core/staff-session';

@Component({
  imports: [RouterLink, RouterLinkActive, RouterOutlet, OrderReminders, CartDrawer],
  selector: 'app-root',
  styleUrl: './app.scss',
  templateUrl: './app.html',
})
export class App implements OnInit {
  protected readonly router = inject(Router);
  protected readonly cart = inject(CartStore);
  protected readonly staff = inject(StaffSession);
  private readonly staffApi = inject(StaffApi);
  private readonly url = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd), map(() => this.router.url)), { initialValue: this.router.url });
  protected readonly isAdmin = computed(() => {
    const url = this.url();
    return url.startsWith('/admin') && !url.startsWith('/admin/login');
  });

  ngOnInit(): void {
    void this.cart.refresh().catch(() => undefined);
  }

  protected async signOut(): Promise<void> {
    try {
      await this.staffApi.logout();
    } finally {
      this.staff.reset();
      await this.router.navigateByUrl('/admin/login');
    }
  }
}
