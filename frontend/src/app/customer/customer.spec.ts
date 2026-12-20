import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CartApi } from '../cart/cart-api';
import { CustomerAccount } from './account';
import { CustomerApi } from './customer-api';
import { CustomerLogin } from './login';

describe('Customer account', () => {
  it('prepares the cart after sign-in and lets customers continue as guests', async () => {
    const api = { login: vi.fn().mockResolvedValue(undefined), logout: vi.fn().mockResolvedValue(undefined) };
    const carts = { prepare: vi.fn().mockResolvedValue({ id: 'cart', mergeWarning: null }) };
    TestBed.configureTestingModule({
      imports: [CustomerLogin],
      providers: [provideRouter([]), { provide: CustomerApi, useValue: api }, { provide: CartApi, useValue: carts }],
    });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const component = TestBed.createComponent(CustomerLogin).componentInstance;
    component.identifier = 'customer@example.test';
    component.password = 'password';
    await component.submit();
    expect(api.login).toHaveBeenCalledWith('customer@example.test', 'password');
    expect(carts.prepare).toHaveBeenCalledOnce();
    expect(component.password).toBe('');
    await component.continueAsGuest();
    expect(api.logout).toHaveBeenCalledOnce();
    expect(navigate).toHaveBeenCalledWith('/cart');
  });

  it('loads account orders and signs out after a password change', async () => {
    const order = { id: 'order', orderNumber: 'EL-1', status: 'CANCELLED', total: '12.000', createdAt: '2026-01-01' };
    const api = {
      me: vi.fn().mockResolvedValue({ id: 'customer', displayName: 'Customer', email: null, phone: null }),
      orders: vi.fn().mockResolvedValue({ items: [order], nextCursor: null }),
      changePassword: vi.fn().mockResolvedValue(undefined),
    };
    TestBed.configureTestingModule({
      imports: [CustomerAccount],
      providers: [provideRouter([]), { provide: CustomerApi, useValue: api }],
    });
    const component = TestBed.createComponent(CustomerAccount).componentInstance;
    await component.ngOnInit();
    expect(component.orders()).toEqual([order]);
    component.currentPassword = 'old-password';
    component.newPassword = 'new-password-long';
    await component.changePassword();
    expect(api.changePassword).toHaveBeenCalledWith('old-password', 'new-password-long');
    expect(component.profile()).toBeNull();
    expect(component.orders()).toEqual([]);
    expect(component.signedOut()).toBe(true);
  });

  it('clears private account data when the session expires', async () => {
    const api = { order: vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 401 })) };
    TestBed.configureTestingModule({
      imports: [CustomerAccount],
      providers: [provideRouter([]), { provide: CustomerApi, useValue: api }],
    });
    const component = TestBed.createComponent(CustomerAccount).componentInstance;
    component.profile.set({ id: 'customer', displayName: 'Customer', email: null, phone: null });
    await component.open('order');
    expect(component.profile()).toBeNull();
    expect(component.signedOut()).toBe(true);
  });
});
