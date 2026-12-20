import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { CartDrawer } from '../cart/cart-drawer';
import { CartApi } from '../cart/cart-api';
import { CartStore } from '../cart/cart-store';
import { StaffSession, staffGuard } from './staff-session';

describe('StaffSession and staffGuard', () => {
  function setup() {
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
    return { http: TestBed.inject(HttpTestingController), session: TestBed.inject(StaffSession) };
  }
  const run = (guard: ReturnType<typeof staffGuard>, url: string) => TestBed.runInInjectionContext(
    () => guard({} as ActivatedRouteSnapshot, { url } as RouterStateSnapshot)) as Promise<boolean | UrlTree>;

  it('shows only sections allowed for the role and redirects forbidden routes to the dashboard', async () => {
    const { http, session } = setup();
    const result = run(staffGuard('ADMIN'), '/admin/staff');
    http.expectOne('/api/admin/me').flush({ email: 'a@x.test', displayName: 'Associate', roles: ['ASSOCIATE'] });
    const tree = await result as UrlTree;
    expect(tree.toString()).toBe('/admin?denied=%2Fadmin%2Fstaff');
    expect(session.sections().map(section => section.path)).toEqual(
      ['/admin', '/admin/orders', '/admin/inventory', '/admin/inquiries']);
    expect(await run(staffGuard('ADMIN', 'MANAGER', 'ASSOCIATE'), '/admin/orders')).toBe(true);
  });

  it('sends signed-out users to login with a return URL', async () => {
    const { http } = setup();
    const result = run(staffGuard(), '/admin/orders');
    http.expectOne('/api/admin/me').flush(null, { status: 401, statusText: 'Unauthorized' });
    expect((await result as UrlTree).toString()).toBe('/admin/login?returnUrl=%2Fadmin%2Forders');
    expect(new HttpErrorResponse({ status: 401 }).status).toBe(401);
  });
});

describe('CartDrawer', () => {
  it('limits the increase button to available stock', async () => {
    const cart = { id: 'cart', total: '20.000', quote: 'q', mergeWarning: null, items: [
      { productId: 'p', sku: 'S', name: 'Router', quantity: 2, unitPrice: '10.000', lineTotal: '20.000',
        available: 2, purchasable: true }] };
    const api = { current: vi.fn().mockResolvedValue(cart), update: vi.fn() };
    TestBed.configureTestingModule({ imports: [CartDrawer], providers: [provideRouter([]), { provide: CartApi, useValue: api }] });
    const fixture = TestBed.createComponent(CartDrawer);
    TestBed.inject(CartStore).open.set(true);
    fixture.detectChanges();
    await vi.waitFor(() => expect(TestBed.inject(CartStore).cart()).not.toBeNull());
    fixture.detectChanges();
    const increase = fixture.nativeElement.querySelector('[aria-label="Increase quantity of Router"]') as HTMLButtonElement;
    const decrease = fixture.nativeElement.querySelector('[aria-label="Decrease quantity of Router"]') as HTMLButtonElement;
    expect(increase.disabled).toBe(true);
    expect(decrease.disabled).toBe(false);
  });
});
