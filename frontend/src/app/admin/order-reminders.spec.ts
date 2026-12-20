import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { OrderReminders } from './order-reminders';
import { OrdersApi } from './orders-api';

describe('Order reminders', () => {
  it('shows actionable orders and loads further reminders', async () => {
    const reminder = {
      orderId: 'order-1', orderNumber: 'EL-1', status: 'AWAITING_PAYMENT_LINK',
      reminderAt: '2026-12-18T12:00:00Z', reservationExpiresAt: '2026-12-18T12:30:00Z',
    };
    const api = { reminders: vi.fn().mockResolvedValueOnce({ items: [reminder], nextCursor: 'order-1' })
      .mockResolvedValueOnce({ items: [{ ...reminder, orderId: 'order-2', orderNumber: 'EL-2',
        status: 'PAYMENT_LINK_SENT' }], nextCursor: null }) };
    TestBed.configureTestingModule({
      imports: [OrderReminders], providers: [provideRouter([]), { provide: OrdersApi, useValue: api }],
    });
    const fixture = TestBed.createComponent(OrderReminders);
    fixture.detectChanges();
    await vi.waitFor(() => expect(fixture.componentInstance.reminders()).toHaveLength(1));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('arrange a payment link');
    expect(fixture.nativeElement.querySelector('a').getAttribute('href')).toContain('open=order-1');
    fixture.componentInstance.loadMore();
    await vi.waitFor(() => expect(fixture.componentInstance.reminders()).toHaveLength(2));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('check payment and update the order');
    expect(api.reminders).toHaveBeenLastCalledWith('order-1');
  });

  it('shows an error rather than hiding a reminder fetch failure', async () => {
    const api = { reminders: vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 0 })) };
    TestBed.configureTestingModule({
      imports: [OrderReminders], providers: [provideRouter([]), { provide: OrdersApi, useValue: api }],
    });
    const fixture = TestBed.createComponent(OrderReminders);
    fixture.detectChanges();
    await vi.waitFor(() => expect(fixture.componentInstance.error()).toContain('Cannot reach'));
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role=alert]').textContent).toContain('Cannot reach');
  });
});
