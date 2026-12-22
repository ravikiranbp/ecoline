import { DOCUMENT } from '@angular/common';
import { Injectable, computed, effect, inject, signal } from '@angular/core';

export type DeviceClass = 'phone' | 'tablet' | 'desktop';
export type ViewPreference = 'auto' | 'desktop';

const VIEW_KEY = 'euroline.view';
const DESKTOP_VIEWPORT = 'width=1280';
const DEVICE_VIEWPORT = 'width=device-width, initial-scale=1, viewport-fit=cover';

/**
 * Classifies the device from its capabilities rather than the user-agent string (which misreports iPads as Macs and is
 * being reduced by browsers). Touch-first devices are split by the physical screen's short side, so a phone stays a
 * phone in landscape and a narrow desktop browser window stays "desktop". The class is exposed as
 * <html data-device="phone|tablet|desktop"> for device-specific styles; no cookie is used.
 */
export function classifyDevice(coarsePointer: boolean, screenWidth: number, screenHeight: number): DeviceClass {
  if (!coarsePointer) return 'desktop';
  const shortSide = Math.min(screenWidth, screenHeight);
  if (shortSide < 600) return 'phone';
  return shortSide <= 1100 ? 'tablet' : 'desktop';
}

@Injectable({ providedIn: 'root' })
export class DeviceService {
  private readonly document = inject(DOCUMENT);
  private readonly window = this.document.defaultView;
  private readonly natural = signal<DeviceClass>(this.detect());
  readonly preference = signal<ViewPreference>(this.storedPreference());
  /** Device class used for layout: a phone or tablet shows the desktop site when the user asked for it. */
  readonly device = computed<DeviceClass>(() => this.preference() === 'desktop' ? 'desktop' : this.natural());
  readonly isPhone = computed(() => this.device() === 'phone');
  readonly isTablet = computed(() => this.device() === 'tablet');
  /** The "Desktop site" / "Mobile site" switch is only offered on touch phones and tablets. */
  readonly canSwitchView = computed(() => this.natural() !== 'desktop');

  constructor() {
    const media = this.window?.matchMedia?.('(pointer: coarse)');
    const update = () => this.natural.set(this.detect());
    media?.addEventListener?.('change', update);
    this.window?.addEventListener('orientationchange', update);
    this.window?.addEventListener('resize', update);
    effect(() => this.apply(this.device(), this.preference()));
  }

  setPreference(preference: ViewPreference): void {
    try {
      if (preference === 'auto') this.window?.localStorage.removeItem(VIEW_KEY);
      else this.window?.localStorage.setItem(VIEW_KEY, preference);
    } catch { /* storage unavailable (private mode): keep the choice for this visit only */ }
    this.preference.set(preference);
  }

  private detect(): DeviceClass {
    const win = this.window;
    if (!win) return 'desktop';
    const coarse = win.matchMedia?.('(pointer: coarse)').matches ?? false;
    return classifyDevice(coarse, win.screen?.width ?? win.innerWidth, win.screen?.height ?? win.innerHeight);
  }

  private storedPreference(): ViewPreference {
    try { return this.window?.localStorage.getItem(VIEW_KEY) === 'desktop' ? 'desktop' : 'auto'; } catch { return 'auto'; }
  }

  private apply(device: DeviceClass, preference: ViewPreference): void {
    const root = this.document.documentElement;
    root.dataset['device'] = device;
    const viewport = this.document.querySelector<HTMLMetaElement>('meta[name="viewport"]');
    const content = preference === 'desktop' && this.natural() !== 'desktop' ? DESKTOP_VIEWPORT : DEVICE_VIEWPORT;
    if (viewport && viewport.content !== content) viewport.content = content;
  }
}
