import { TestBed } from '@angular/core/testing';
import { PageTranslator } from './page-translator';

describe('PageTranslator', () => {
  it('translates exact phrases and patterns, including known values, and ignores unknown text', () => {
    const translator = TestBed.inject(PageTranslator);
    expect(translator.translate('  Add to   cart ')).toBe('أضف إلى السلة');
    expect(translator.translate('KWD 12.500 each')).toBe('12.500 د.ك للقطعة');
    expect(translator.translate('Order EL-3: CANCELLED.')).toBe('الطلب EL-3: ملغى.');
    expect(translator.translate('Wi-Fi 6 Router')).toBeNull();
  });

  it('leaves values typed by users and translate="no" content untouched', async () => {
    localStorage.setItem('euroline-language', 'ar');
    try {
      TestBed.resetTestingModule();
      const translator = TestBed.inject(PageTranslator);
      const root = document.createElement('div');
      root.innerHTML = '<p>Add to cart</p><span translate="no">Add to cart</span><input value="Add to cart">';
      translator.start(root);
      expect(root.querySelector('p')!.textContent).toBe('أضف إلى السلة');
      expect(root.querySelector('span')!.textContent).toBe('Add to cart');
      expect(root.querySelector('input')!.value).toBe('Add to cart');
    } finally {
      localStorage.removeItem('euroline-language');
    }
  });
});
