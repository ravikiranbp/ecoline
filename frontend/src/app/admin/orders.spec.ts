import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Order, OrdersApi } from './orders-api';
import { Orders } from './orders';
import { ConfirmService } from '../shared/confirm-dialog';

describe('Order management', () => {
  it('lets authorized staff confirm a paid order after cancellation', async () => {
    const order: Order = {
      id: 'order-1', orderNumber: 'EL-1', status: 'CANCELLED', assignedUserId: null,
      total: '1.000', createdAt: '2026-12-18T12:00:00Z', customerName: 'Buyer',
      customerPhone: '12345678', customerEmail: null, address: 'Kuwait', notes: '',
      paymentLinkUrl: null, reservationExpiresAt: null, cancellationReason: 'EXPIRED', items: [],
      customerWhatsappUrl: null,
    };
    const api = {
      capabilities: vi.fn().mockResolvedValue({ role: 'MANAGER', canAssignAndCancel: true, canConfirm: true }),
      assignees: vi.fn().mockResolvedValue([]),
      list: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
      transition: vi.fn().mockResolvedValue({ ...order, status: 'ORDER_CONFIRMED', cancellationReason: null }),
    };
    const confirm = { ask: vi.fn().mockResolvedValue(true) };
    TestBed.configureTestingModule({
      imports: [Orders], providers: [provideRouter([]), { provide: OrdersApi, useValue: api },
        { provide: ConfirmService, useValue: confirm }],
    });
    const fixture = TestBed.createComponent(Orders);
    fixture.detectChanges();
    await vi.waitFor(() => expect(fixture.componentInstance.busy()).toBe(false));
    fixture.componentInstance.selected.set(order);
    fixture.detectChanges();
    const button = [...fixture.nativeElement.querySelectorAll('button')]
      .find((item: HTMLButtonElement) => item.textContent?.includes('Confirm payment after cancellation'));
    expect(button).toBeDefined();
    button.click();
    await vi.waitFor(() => expect(api.transition).toHaveBeenCalledWith('order-1', 'confirm-after-cancellation'));
    expect(confirm.ask).toHaveBeenCalledWith(expect.objectContaining({ title: 'Confirm payment after cancellation?' }));
  });
});
