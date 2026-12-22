import { Product } from './catalog-api';
import { discounted } from './discount-form';
import { priceInfo } from './product-format';

describe('discount pricing', () => {
  it('previews percentage and fixed discounts in fils, never below zero', () => {
    expect(discounted('50.000', { kind: 'PERCENT', value: '10' })).toBe('45.000');
    expect(discounted('19.995', { kind: 'PERCENT', value: '15' })).toBe('16.996');
    expect(discounted('50.000', { kind: 'AMOUNT', value: '12.5' })).toBe('37.500');
    expect(discounted('5.000', { kind: 'AMOUNT', value: '9' })).toBe('0.000');
    expect(discounted('5.000', { kind: 'PERCENT', value: '' })).toBeNull();
  });

  it('shows list price and rounded percent off only when a discount lowers the price', () => {
    const product = {
      prices: [
        { channel: 'RETAIL', minQuantity: 1, unitPrice: '40.000', listPrice: '50.000', discountLabel: 'Eid offer' },
        { channel: 'CORPORATE', minQuantity: 1, unitPrice: '50.000', listPrice: null, discountLabel: null },
      ],
    } as Product;
    expect(priceInfo(product, 'RETAIL')).toEqual({ price: '40.000', listPrice: '50.000', percentOff: 20, label: 'Eid offer' });
    expect(priceInfo(product, 'CORPORATE')).toEqual({ price: '50.000', listPrice: null, percentOff: null, label: null });
  });
});
