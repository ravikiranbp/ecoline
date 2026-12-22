import { TestBed } from '@angular/core/testing';
import { addressView } from '../shared/address-text';
import { matchAreas } from '../shared/kuwait-areas';
import { normalizePhone } from '../shared/phone';
import { CheckoutDetails, CheckoutForm } from './checkout-form';

describe('checkout helpers', () => {
  it('normalises phone numbers like the server, including Arabic digits', () => {
    for (const typed of ['99991234', '+965 9999 1234', '00965-9999-1234', '(+965) 9999 1234', '٩٩٩٩١٢٣٤', '+٩٦٥ ٩٩٩٩١٢٣٤']) {
      expect(normalizePhone(typed)).toBe('+96599991234');
    }
    expect(normalizePhone('+91 98765 43210')).toBe('+919876543210');
    for (const typed of ['', '+965 ', '+965 9999 123', '1234', 'abc']) expect(normalizePhone(typed)).toBeNull();
  });

  it('finds areas in English or Arabic, ignoring "al" and letter variants', () => {
    expect(matchAreas('salm')[0].en).toBe('Salmiya');
    expect(matchAreas('السالميه')[0].en).toBe('Salmiya');
    expect(matchAreas('jahr')[0].en).toBe('Jahra');
    expect(matchAreas('zzz')).toEqual([]);
  });

  it('splits the order address and extracts only Google Maps location links', () => {
    expect(addressView('Salmiya, Block 10\nDirections: white gate\nLocation: https://www.google.com/maps?q=29.334,48.076'))
      .toEqual({ lines: ['Salmiya, Block 10', 'Directions: white gate'], mapUrl: 'https://www.google.com/maps?q=29.334,48.076' });
    expect(addressView('Location: https://evil.example/x').mapUrl).toBeNull();
  });
});

describe('CheckoutForm', () => {
  beforeEach(() => localStorage.removeItem('euroline-checkout-details'));

  function create() {
    const fixture = TestBed.createComponent(CheckoutForm);
    const emitted: CheckoutDetails[] = [];
    fixture.componentInstance.submitted.subscribe(value => emitted.push(value));
    fixture.detectChanges();
    return { fixture, form: fixture.componentInstance, emitted };
  }

  function fill(form: CheckoutForm): void {
    form.details.name = ' Ravi ';
    form.details.phone = '+965 ٩٩٩٩ 1234';
    form.details.delivery = { ...form.details.delivery, area: 'Salmiya', block: '10', street: '5', house: '12' };
    form.details.whatsappConsent = true;
  }

  it('starts with the +965 prefix, shows errors only after leaving a field, and blocks invalid submits', () => {
    const { form, emitted } = create();
    expect(form.details.phone).toBe('+965 ');
    expect(form.error('name')).toBeNull();
    form.touch('name');
    expect(form.error('name')).toBe('Enter your name.');
    form.submit();
    expect(emitted).toEqual([]);
    expect(form.problemCount()).toBe(7);
    expect(form.error('phone')).toContain('valid phone number');
  });

  it('submits a normalised phone and the structured address, and remembers details only when asked', () => {
    const { form, emitted } = create();
    fill(form);
    form.details.notes = 'Call first';
    form.submit();
    expect(emitted[0].phone).toBe('+96599991234');
    expect(emitted[0].name).toBe('Ravi');
    expect(emitted[0].delivery.area).toBe('Salmiya');
    expect(localStorage.getItem('euroline-checkout-details')).toBeNull();

    form.remember = true;
    form.submit();
    const saved = JSON.parse(localStorage.getItem('euroline-checkout-details')!);
    expect(saved.delivery.block).toBe('10');
    expect(saved.notes).toBeUndefined();
    expect(saved.whatsappConsent).toBeUndefined();

    const again = create().form;
    expect(again.remember).toBe(true);
    expect(again.details.delivery.street).toBe('5');
    expect(again.details.whatsappConsent).toBe(false);
  });

  it('adds a shared location, and stops waiting when the permission prompt is ignored', () => {
    vi.useFakeTimers();
    const original = Object.getOwnPropertyDescriptor(navigator, 'geolocation');
    let respond: ((position: GeolocationPosition) => void) | null = null;
    Object.defineProperty(navigator, 'geolocation', { configurable: true, value: {
      getCurrentPosition: (success: (position: GeolocationPosition) => void) => { respond = success; },
    } });
    try {
      const { form } = create();
      form.locate();
      expect(form.locating()).toBe(true);
      respond!({ coords: { latitude: 29.33412345, longitude: 48.07623456 } } as GeolocationPosition);
      expect(form.details.delivery.latitude).toBe(29.334123);
      expect(form.details.delivery.longitude).toBe(48.076235);

      form.clearLocation();
      form.locate();
      vi.advanceTimersByTime(20000);
      expect(form.locating()).toBe(false);
      expect(form.locationMessage()).toContain('Could not get your location');
      expect(form.details.delivery.latitude).toBeNull();
    } finally {
      vi.useRealTimers();
      if (original) Object.defineProperty(navigator, 'geolocation', original);
      else delete (navigator as { geolocation?: unknown }).geolocation;
    }
  });

  it('pre-fills a signed-in customer without overwriting what was typed', () => {
    const { fixture, form } = create();
    form.details.name = 'Typed name';
    fixture.componentRef.setInput('profile', { displayName: 'Profile Name', email: 'me@example.com', phone: '+96550001111' });
    fixture.detectChanges();
    expect(form.details.name).toBe('Typed name');
    expect(form.details.phone).toBe('+96550001111');
    expect(form.details.email).toBe('me@example.com');
  });
});
