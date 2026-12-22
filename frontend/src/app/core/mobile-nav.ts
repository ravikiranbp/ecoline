import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive } from '@angular/router';
import { filter, map } from 'rxjs';
import { StaffApi } from '../admin/staff-api';
import { CartStore } from '../cart/cart-store';
import { CustomerSession } from '../customer/customer-session';
import { DeviceService } from './device';
import { PageTranslator } from './i18n/page-translator';
import { StaffSession } from './staff-session';

/** Phone-only chrome: compact top bar with a hamburger menu, plus a bottom tab bar on storefront pages. */
@Component({
  selector: 'app-mobile-nav',
  imports: [RouterLink, RouterLinkActive],
  templateUrl: './mobile-nav.html',
  styleUrl: './mobile-nav.scss',
})
export class MobileNav {
  readonly admin = input(false);
  protected readonly cart = inject(CartStore);
  protected readonly staff = inject(StaffSession);
  protected readonly customer = inject(CustomerSession);
  protected readonly device = inject(DeviceService);
  protected readonly translator = inject(PageTranslator);
  private readonly staffApi = inject(StaffApi);
  private readonly router = inject(Router);
  protected readonly menuOpen = signal(false);
  private readonly url = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd), map(() => this.router.url)), { initialValue: this.router.url });
  /** Title of the current staff section for the compact admin top bar. */
  protected readonly sectionTitle = computed(() => {
    const path = this.url().split('?')[0];
    return this.staff.sections().find(section => section.path === path)?.label ?? 'Staff';
  });

  constructor() {
    // Close the menu whenever the user navigates.
    effect(() => { this.url(); this.menuOpen.set(false); });
  }

  protected toggleLanguage(): void {
    this.translator.switchTo(this.translator.language === 'en' ? 'ar' : 'en');
  }

  protected async openSearch(): Promise<void> {
    this.menuOpen.set(false);
    if (this.router.url.split('?')[0] !== '/') await this.router.navigateByUrl('/');
    window.dispatchEvent(new CustomEvent('euroline:command-palette'));
  }

  protected openCart(): void {
    this.menuOpen.set(false);
    this.cart.open.set(true);
  }

  protected desktopSite(): void {
    this.menuOpen.set(false);
    this.device.setPreference('desktop');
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
