import { Component, ElementRef, OnInit, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { OrderReminders } from './admin/order-reminders';
import { StaffApi } from './admin/staff-api';
import { CartDrawer } from './cart/cart-drawer';
import { CartStore } from './cart/cart-store';
import { StaffSession } from './core/staff-session';
import { PageTranslator } from './core/i18n/page-translator';
import { ToastHost } from './core/toast';
import { DeviceService } from './core/device';
import { MobileNav } from './core/mobile-nav';
import { ConfirmHost } from './shared/confirm-dialog';
import { CustomerSession } from './customer/customer-session';

@Component({
  imports: [RouterLink, RouterLinkActive, RouterOutlet, OrderReminders, CartDrawer, ToastHost, MobileNav, ConfirmHost],
  selector: 'app-root',
  styleUrl: './app.scss',
  templateUrl: './app.html',
})
export class App implements OnInit {
  protected readonly router = inject(Router);
  protected readonly cart = inject(CartStore);
  protected readonly staff = inject(StaffSession);
  protected readonly device = inject(DeviceService);
  private readonly customer = inject(CustomerSession);
  private readonly staffApi = inject(StaffApi);
  protected readonly translator = inject(PageTranslator);
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly url = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd), map(() => this.router.url)), { initialValue: this.router.url });
  protected readonly isAdmin = computed(() => {
    const url = this.url();
    return url.startsWith('/admin') && !url.startsWith('/admin/login');
  });

  ngOnInit(): void {
    void this.cart.refresh().catch(() => undefined);
    void this.customer.refresh();
    this.translator.start(this.host.nativeElement.ownerDocument.body);
  }

  protected toggleLanguage(): void {
    this.translator.switchTo(this.translator.language === 'en' ? 'ar' : 'en');
  }

  /** Opens the catalog command palette, navigating to the storefront first when needed. */
  protected async openSearch(): Promise<void> {
    if (this.router.url.split('?')[0] !== '/') await this.router.navigateByUrl('/');
    window.dispatchEvent(new CustomEvent('euroline:command-palette'));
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
