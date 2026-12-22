import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { StaffSession } from '../core/staff-session';
import { Inventory, StockItem } from './inventory';

function item(id: string, categoryId: string, categoryName: string, sellable: number): StockItem {
  return { productId: id, sku: 'SKU-' + id, name: 'Product ' + id, active: true, categoryId, categoryName, onHand: sellable,
    reserved: 0, available: sellable, onlineBuffer: 0, sellable, lowStockThreshold: 3, customThreshold: null,
    level: sellable === 0 ? 'OUT' : sellable <= 3 ? 'LOW' : 'IN', updatedAt: null, managedBy: null };
}

describe('Inventory', () => {
  function setup(query: Record<string, string>) {
    TestBed.configureTestingModule({
      imports: [Inventory],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { snapshot: { queryParamMap: convertToParamMap(query) } } },
        { provide: StaffSession, useValue: { hasAny: () => true } }],
    });
    const fixture = TestBed.createComponent(Inventory);
    fixture.detectChanges();
    return { component: fixture.componentInstance, http: TestBed.inject(HttpTestingController) };
  }

  it('reads search, filter and sort from the URL and groups rows by category', async () => {
    const { component, http } = setup({ q: 'cable', filter: 'LOW' });
    const list = http.expectOne(request => request.url === '/api/admin/inventory');
    expect(list.request.params.get('search')).toBe('cable');
    expect(list.request.params.get('filter')).toBe('LOW');
    expect(list.request.params.get('sort')).toBe('CATEGORY');
    list.flush({ items: [item('a', 'c1', 'Audio', 2), item('b', 'c1', 'Audio', 1), item('c', 'c2', 'Cables', 3)], total: 3, nextCursor: null });
    http.expectOne(request => request.url === '/api/admin/inventory/summary').flush({
      counts: { all: 9, out: 1, low: 3, in: 5, reserved: 0, heldBack: 0, inactive: 0 },
      categories: [{ id: 'c1', parentId: null, name: 'Audio', path: 'Audio', count: 2 }], defaultLowStockThreshold: 3,
    });
    await Promise.resolve();
    await Promise.resolve();

    const rows = component.rows();
    expect(rows.filter(row => component.isGroup(row)).length).toBe(2);
    expect(component.isGroup(rows[0]) && rows[0].name).toBe('Audio');
    expect(component.count('low')).toBe(3);
    expect(component.categoryOptions()[1].label).toBe('Audio (2)');
    expect(component.filtered()).toBe(true);

    component.setSort('NAME');
    http.expectOne(request => request.url === '/api/admin/inventory' && request.params.get('sort') === 'NAME')
      .flush({ items: [item('a', 'c1', 'Audio', 2)], total: 1, nextCursor: null });
    await Promise.resolve();
    expect(component.rows().some(row => component.isGroup(row))).toBe(false);
    http.verify();
  });
});
