import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ManagerSync } from './manager-sync';
import { ManagerMapping, ManagerSyncApi } from './manager-sync-api';

describe('Manager.io mappings', () => {
  it('saves the expected mapping and removes it without claiming a sync', async () => {
    const item: ManagerMapping = {
      productId: 'product', sku: 'SKU', name: 'Product', active: true, managerItemKey: null,
    };
    const key = '01234567-89ab-cdef-0123-456789abcdef';
    const api = {
      list: vi.fn().mockResolvedValue({ items: [item], nextCursor: null }),
      save: vi.fn().mockResolvedValue({ ...item, managerItemKey: key }),
      remove: vi.fn().mockResolvedValue(undefined),
    };
    TestBed.configureTestingModule({
      imports: [ManagerSync],
      providers: [provideRouter([]), { provide: ManagerSyncApi, useValue: api }],
    });
    const component = TestBed.createComponent(ManagerSync).componentInstance;
    await component.load();
    component.keys['product'] = key;
    component.reasons['product'] = ' Confirmed ';
    await component.save(item);
    expect(api.save).toHaveBeenCalledWith('product', key, null, 'Confirmed');
    expect(component.items()[0].managerItemKey).toBe(key);
    component.reasons['product'] = 'Correction';
    await component.remove(component.items()[0]);
    expect(api.remove).toHaveBeenCalledWith('product', key, 'Correction');
    expect(component.items()[0].managerItemKey).toBeNull();
    expect(component.notice()).toContain('not resent automatically');
  });

  it('requeues a dead-letter invoice with a reason and reloads sync state', async () => {
    const dead = { id: 'outbox', sourceId: 'order', reference: 'ORD-1', status: 'DEAD_LETTER', attempts: 10,
      nextAttemptAt: '', lastHttpStatus: 503, lastError: 'HTTP 503 (retries exhausted)', createdAt: '' };
    const api = {
      list: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
      status: vi.fn().mockResolvedValue({ enabled: true }),
      outbox: vi.fn().mockResolvedValueOnce({ items: [dead], nextCursor: null })
        .mockResolvedValue({ items: [], nextCursor: null }),
      reconciliation: vi.fn().mockResolvedValue({ items: [], nextCursor: null }),
      requeue: vi.fn().mockResolvedValue(undefined),
    };
    TestBed.configureTestingModule({
      imports: [ManagerSync],
      providers: [provideRouter([]), { provide: ManagerSyncApi, useValue: api }],
    });
    const component = TestBed.createComponent(ManagerSync).componentInstance;
    await component.loadSync();
    expect(component.enabled()).toBe(true);
    expect(component.deadLetters().length).toBe(1);
    component.requeueReasons['outbox'] = ' Fixed mapping ';
    await component.requeue(component.deadLetters()[0]);
    expect(api.requeue).toHaveBeenCalledWith('outbox', 'Fixed mapping');
    expect(component.deadLetters().length).toBe(0);
  });
});
