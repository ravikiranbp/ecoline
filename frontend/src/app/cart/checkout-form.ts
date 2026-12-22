import { Component, ElementRef, effect, inject, input, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AreaInput } from '../shared/area-input';
import { AsciiDigitsInput } from '../shared/ascii-digits';
import { LowercaseInput } from '../shared/lowercase-input';
import { PHONE_PREFIX, normalizePhone } from '../shared/phone';

export interface DeliveryAddress {
  area: string; block: string; street: string; avenue: string; house: string; floor: string; flat: string;
  directions: string; latitude: number | null; longitude: number | null;
}
export interface CheckoutDetails {
  name: string; phone: string; email: string | null; delivery: DeliveryAddress; notes: string; whatsappConsent: boolean;
}
/** Signed-in customer details used to pre-fill the form. */
export interface CheckoutProfile { displayName: string; email: string | null; phone: string | null }

type Field = 'name' | 'phone' | 'email' | 'area' | 'block' | 'street' | 'house' | 'consent';
const FIELD_ORDER: Field[] = ['name', 'phone', 'email', 'area', 'block', 'street', 'house', 'consent'];
const REMEMBER_KEY = 'euroline-checkout-details';
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** Checkout details with Kuwait address, inline validation, pre-fill and an opt-in "remember on this device". */
@Component({
  selector: 'app-checkout-form',
  imports: [FormsModule, AreaInput, AsciiDigitsInput, LowercaseInput],
  templateUrl: './checkout-form.html',
  styleUrl: './checkout-form.scss',
})
export class CheckoutForm {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly profile = input<CheckoutProfile | null>(null);
  readonly busy = input(false);
  /** False while the cart total is unavailable (e.g. unavailable products in the cart). */
  readonly ready = input(true);
  readonly submitted = output<CheckoutDetails>();

  details: CheckoutDetails = {
    name: '', phone: PHONE_PREFIX, email: '', notes: '', whatsappConsent: false,
    delivery: { area: '', block: '', street: '', avenue: '', house: '', floor: '', flat: '', directions: '', latitude: null, longitude: null },
  };
  remember = false;
  readonly touched = signal<Partial<Record<Field, boolean>>>({});
  readonly tried = signal(false);
  readonly locating = signal(false);
  readonly locationMessage = signal('');

  constructor() {
    this.restore();
    effect(() => {
      const profile = this.profile();
      if (profile) untracked(() => this.prefill(profile));
    });
  }

  touch(field: Field): void { this.touched.update(state => ({ ...state, [field]: true })); }

  /** Message for a field once the customer has left it (or tried to submit); null when valid. */
  error(field: Field): string | null {
    if (!this.tried() && !this.touched()[field]) return null;
    return this.problem(field);
  }

  /** Number of fields that still need fixing (shown after a submit attempt). */
  problemCount(): number { return FIELD_ORDER.filter(field => this.problem(field)).length; }

  private problem(field: Field): string | null {
    const d = this.details;
    switch (field) {
      case 'name': return d.name.trim() ? null : 'Enter your name.';
      case 'phone': return normalizePhone(d.phone) ? null
        : 'Enter a valid phone number, for example +965 9999 1234.';
      case 'email': return !d.email?.trim() || EMAIL.test(d.email.trim()) ? null : 'Enter a valid email address or leave it empty.';
      case 'area': return d.delivery.area.trim() ? null : 'Choose or type your area.';
      case 'block': return d.delivery.block.trim() ? null : 'Enter the block number.';
      case 'street': return d.delivery.street.trim() ? null : 'Enter the street name or number.';
      case 'house': return d.delivery.house.trim() ? null : 'Enter the house or building number.';
      case 'consent': return d.whatsappConsent ? null : 'Please agree to WhatsApp messages so we can send your payment link.';
    }
  }

  submit(): void {
    if (this.busy()) return;
    this.tried.set(true);
    const first = FIELD_ORDER.find(field => this.problem(field));
    if (first) {
      const element = this.host.nativeElement.querySelector<HTMLElement>(`#checkout-${first}`);
      element?.scrollIntoView?.({ block: 'center', behavior: 'smooth' });
      element?.focus({ preventScroll: true });
      return;
    }
    this.store();
    const d = this.details;
    this.submitted.emit({
      ...d, name: d.name.trim(), phone: normalizePhone(d.phone)!, email: d.email?.trim() || null, notes: d.notes.trim(),
      delivery: { ...d.delivery },
    });
  }

  locate(): void {
    if (!('geolocation' in navigator)) {
      this.locationMessage.set('Location is not available in this browser.');
      return;
    }
    this.locating.set(true);
    this.locationMessage.set('');
    // The browser's timeout only starts after permission is granted; stop waiting if the prompt is ignored.
    const giveUp = setTimeout(() => {
      if (!this.locating()) return;
      this.locating.set(false);
      this.locationMessage.set('Could not get your location. You can still type the address.');
    }, 20000);
    navigator.geolocation.getCurrentPosition(position => {
      clearTimeout(giveUp);
      this.details.delivery.latitude = Math.round(position.coords.latitude * 1e6) / 1e6;
      this.details.delivery.longitude = Math.round(position.coords.longitude * 1e6) / 1e6;
      this.locating.set(false);
      this.locationMessage.set('Location added. The driver will get a map link.');
    }, error => {
      clearTimeout(giveUp);
      this.locating.set(false);
      this.locationMessage.set(error.code === error.PERMISSION_DENIED
        ? 'Location permission was denied. You can still type the address.'
        : 'Could not get your location. You can still type the address.');
    }, { enableHighAccuracy: true, timeout: 15000, maximumAge: 60000 });
  }

  clearLocation(): void {
    this.details.delivery.latitude = null;
    this.details.delivery.longitude = null;
    this.locationMessage.set('');
  }

  private prefill(profile: CheckoutProfile): void {
    const d = this.details;
    if (!d.name.trim()) d.name = profile.displayName;
    if ((!d.phone.trim() || d.phone === PHONE_PREFIX) && profile.phone) d.phone = profile.phone;
    if (!d.email?.trim() && profile.email) d.email = profile.email;
  }

  private restore(): void {
    try {
      const saved = JSON.parse(localStorage.getItem(REMEMBER_KEY) ?? 'null') as Partial<CheckoutDetails> | null;
      if (!saved || typeof saved !== 'object') return;
      this.details = {
        ...this.details,
        name: typeof saved.name === 'string' ? saved.name : '',
        phone: typeof saved.phone === 'string' && saved.phone ? saved.phone : PHONE_PREFIX,
        email: typeof saved.email === 'string' ? saved.email : '',
        delivery: { ...this.details.delivery, ...(saved.delivery ?? {}) },
      };
      this.remember = true;
    } catch {
      localStorage.removeItem(REMEMBER_KEY);
    }
  }

  /** Saves name, phone, email and address (never notes or consent) only when the customer opted in. */
  private store(): void {
    try {
      if (!this.remember) {
        localStorage.removeItem(REMEMBER_KEY);
        return;
      }
      const { name, phone, email, delivery } = this.details;
      localStorage.setItem(REMEMBER_KEY, JSON.stringify({ name, phone: normalizePhone(phone) ?? phone, email, delivery }));
    } catch {
      // Storage can be unavailable (private mode); remembering is optional.
    }
  }
}
