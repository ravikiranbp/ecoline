import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CartPage } from './cart';
import { CartApi } from './cart-api';
import { CustomerApi } from '../customer/customer-api';

const guestCustomer = { me: vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 401 })) };

describe('Retail cart', () => {
  it('shows a merge conflict while keeping the account cart available', async () => {
    const api = {
      prepare: vi.fn().mockResolvedValue({ id: 'account-cart', mergeWarning: 'Guest cart could not be merged.' }),
      current: vi.fn().mockResolvedValue({ id: 'account-cart', items: [], total: '0.000', quote: null }),
    };
    TestBed.configureTestingModule({
      imports: [CartPage],
      providers: [provideRouter([]), { provide: CartApi, useValue: api },
        { provide: CustomerApi, useValue: { me: vi.fn().mockResolvedValue({ id: 'customer' }) } }],
    });
    const component = TestBed.createComponent(CartPage).componentInstance;
    await component.ngOnInit();
    expect(component.mergeWarning()).toContain('could not be merged');
    expect(component.cart()?.id).toBe('account-cart');
  });

  it('rejects invalid quantities and displays stock conflicts', async () => {
    const api = { update: vi.fn().mockRejectedValue(new HttpErrorResponse({
      status: 409, error: { detail: 'Requested quantity is not available' },
    })) };
    TestBed.configureTestingModule({
      imports: [CartPage],
      providers: [provideRouter([]), { provide: CartApi, useValue: api }, { provide: CustomerApi, useValue: guestCustomer }],
    });
    const component = TestBed.createComponent(CartPage).componentInstance;
    await component.update('cart', 'product', 0);
    expect(api.update).not.toHaveBeenCalled();
    expect(component.error()).toContain('whole quantity');
    await component.update('cart', 'product', 5);
    expect(component.error()).toBe('Requested quantity is not available');
  });

  it('reuses the checkout key after a network failure', async () => {
    const api = { checkout: vi.fn().mockRejectedValueOnce(new HttpErrorResponse({ status: 0 }))
      .mockResolvedValueOnce({ id: 'order', orderNumber: 'EL-1', status: 'AWAITING_PAYMENT_LINK' }) };
    TestBed.configureTestingModule({
      imports: [CartPage],
      providers: [provideRouter([]), { provide: CartApi, useValue: api }, { provide: CustomerApi, useValue: guestCustomer }],
    });
    const component = TestBed.createComponent(CartPage).componentInstance;
    const details = {
      name: 'Buyer', phone: '+96512345678', email: null, notes: '', whatsappConsent: true,
      delivery: { area: 'Salmiya', block: '10', street: '5', avenue: '', house: '12', floor: '', flat: '', directions: '',
        latitude: null, longitude: null },
    };
    sessionStorage.removeItem('euroline-checkout-cart-retry');
    await component.checkout('cart-retry', '123.450', 'quote', details);
    expect(component.error()).toContain('Cannot reach');
    await component.checkout('cart-retry', '123.450', 'quote', details);
    expect(api.checkout.mock.calls[0][1]).toBe(api.checkout.mock.calls[1][1]);
    expect(component.receipt()?.orderNumber).toBe('EL-1');
    expect(sessionStorage.getItem('euroline-checkout-cart-retry')).toBeNull();
  });

  it('recovers a completed checkout after reloading the cart', async () => {
    const cartId = crypto.randomUUID();
    const key = crypto.randomUUID();
    const api = { receipt: vi.fn().mockResolvedValue({
      id: 'order', orderNumber: 'EL-2', status: 'AWAITING_PAYMENT_LINK',
    }), current: vi.fn() };
    TestBed.configureTestingModule({
      imports: [CartPage],
      providers: [provideRouter([]), { provide: CartApi, useValue: api }, { provide: CustomerApi, useValue: guestCustomer }],
    });
    const component = TestBed.createComponent(CartPage).componentInstance;
    sessionStorage.setItem('euroline-pending-checkout', JSON.stringify({ cartId, key }));
    sessionStorage.setItem(`euroline-checkout-${cartId}`, key);
    await component.ngOnInit();
    expect(api.receipt).toHaveBeenCalledWith(cartId, key);
    expect(api.current).not.toHaveBeenCalled();
    expect(component.receipt()?.orderNumber).toBe('EL-2');
    expect(sessionStorage.getItem('euroline-pending-checkout')).toBeNull();
  });

  it('displays the current reservation deadline and no longer promises a link for cancelled orders', async () => {
    const api = { current: vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 404 })) };
    TestBed.configureTestingModule({
      imports: [CartPage],
      providers: [provideRouter([]), { provide: CartApi, useValue: api }, { provide: CustomerApi, useValue: guestCustomer }],
    });
    const fixture = TestBed.createComponent(CartPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.componentInstance.receipt.set({
      id: 'order', orderNumber: 'EL-3', status: 'AWAITING_PAYMENT_LINK',
      reservationExpiresAt: '2026-12-18T12:00:00Z', whatsappUrl: 'https://wa.me/96512345678?text=EL-3',
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Stock is reserved until');
    expect((fixture.nativeElement.querySelector('a.whatsapp') as HTMLAnchorElement).href)
      .toBe('https://wa.me/96512345678?text=EL-3');
    fixture.componentInstance.receipt.set({
      id: 'order', orderNumber: 'EL-3', status: 'CANCELLED', reservationExpiresAt: null, whatsappUrl: null,
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('a.whatsapp')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('CANCELLED');
    expect(fixture.nativeElement.textContent).not.toContain('Stock is reserved until');
  });
});
