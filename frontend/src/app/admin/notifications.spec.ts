import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Notifications } from './notifications';
import { NotificationsApi } from './notifications-api';

describe('Notification queue', () => {
  it('cancels a notification with a reason and refreshes the queue', async () => {
    const api = {
      cancel: vi.fn().mockResolvedValue(undefined),
      list: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
    };
    TestBed.configureTestingModule({
      imports: [Notifications],
      providers: [provideRouter([]), { provide: NotificationsApi, useValue: api }],
    });
    const component = TestBed.createComponent(Notifications).componentInstance;
    component.reasons['one'] = ' Sent manually ';
    await component.cancel('one');
    expect(api.cancel).toHaveBeenCalledWith('one', 'Sent manually');
    expect(api.list).toHaveBeenCalledOnce();
  });

  it('filters and paginates queue entries', async () => {
    const api = { list: vi.fn().mockResolvedValueOnce({
      items: [{ id: 'one', orderId: 'order', status: 'PENDING' }], nextCursor: 'one',
    }).mockResolvedValueOnce({
      items: [{ id: 'two', orderId: 'order', status: 'PENDING' }], nextCursor: null,
    }) };
    TestBed.configureTestingModule({
      imports: [Notifications],
      providers: [provideRouter([]), { provide: NotificationsApi, useValue: api }],
    });
    const component = TestBed.createComponent(Notifications).componentInstance;
    component.status = 'PENDING';
    await component.load();
    await component.load('one');
    expect(api.list).toHaveBeenLastCalledWith('PENDING', 'one');
    expect(component.items().map(item => item.id)).toEqual(['one', 'two']);
    expect(component.cursor()).toBeNull();
  });

  it('redirects an expired staff session to login', async () => {
    const api = { list: vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 401 })) };
    TestBed.configureTestingModule({
      imports: [Notifications],
      providers: [provideRouter([]), { provide: NotificationsApi, useValue: api }],
    });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    await TestBed.createComponent(Notifications).componentInstance.load();
    expect(navigate).toHaveBeenCalledWith('/admin/login');
  });
});
