import {
  Component, DestroyRef, ElementRef, booleanAttribute, computed, forwardRef, inject, input, signal, viewChild,
} from '@angular/core';
import { ControlValueAccessor, NG_VALUE_ACCESSOR } from '@angular/forms';
import { DeviceService } from '../core/device';

export interface SelectOption<T = unknown> { value: T; label: string }

let nextId = 0;

/**
 * Themed replacement for native <select> (whose option list is drawn by the operating system and cannot be styled).
 * Desktop/tablet: a popover listbox under the trigger (flips above when there is no room). Phone: a bottom sheet.
 * Keyboard: Enter/Space/Arrow keys open; arrows, Home/End and type-ahead move; Enter selects; Esc/Tab close.
 * Works with ngModel/forms (ControlValueAccessor), including the `required` validator.
 */
@Component({
  selector: 'app-select',
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => UiSelect), multi: true }],
  template: `
    <button #trigger type="button" class="trigger" [id]="inputId() || null" [disabled]="disabled()"
            role="combobox" aria-haspopup="listbox" [attr.aria-expanded]="open()" [attr.aria-controls]="listId"
            [attr.aria-label]="ariaLabel() || null" [attr.aria-activedescendant]="open() ? optionId(active()) : null"
            (click)="toggle()" (keydown)="onKey($event)" (blur)="touched()">
      <span class="value" [class.placeholder]="selectedIndex() < 0" [attr.data-mt]="translateLabels() ? '' : null">
        {{ selectedIndex() < 0 ? placeholder() : options()[selectedIndex()].label }}</span>
      <svg class="chevron" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
        <path d="m6 9 6 6 6-6"/>
      </svg>
    </button>
    @if (open()) {
      @if (sheet()) { <div class="scrim" (click)="close(true)" aria-hidden="true" animate.enter="fx-fade-in" animate.leave="fx-fade-out"></div> }
      <div class="panel" [class.sheet]="sheet()" [class.up]="!sheet() && place().up"
           [style.min-inline-size.px]="sheet() ? null : place().width" [style.top.px]="sheet() || place().up ? null : place().top"
           [style.bottom.px]="!sheet() && place().up ? place().bottom : null"
           [style.left.px]="sheet() || place().end ? null : place().left" [style.right.px]="!sheet() && place().end ? place().right : null"
           animate.enter="panel-in" animate.leave="panel-out">
        @if (sheet() && (ariaLabel() || placeholder())) { <p class="sheet-title">{{ ariaLabel() || placeholder() }}</p> }
        <ul [id]="listId" role="listbox" [attr.aria-label]="ariaLabel() || null" tabindex="-1">
          @for (option of options(); track $index; let i = $index) {
            <li [id]="optionId(i)" role="option" [attr.aria-selected]="i === selectedIndex()"
                [class.active]="i === active()" [class.selected]="i === selectedIndex()"
                (mouseenter)="active.set(i)" (mousedown)="$event.preventDefault()" (click)="choose(i)">
              <span [attr.data-mt]="translateLabels() ? '' : null">{{ option.label }}</span>
              @if (i === selectedIndex()) {
                <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.2" aria-hidden="true">
                  <path d="m5 12.5 4.5 4.5L19 7.5"/>
                </svg>
              }
            </li>
          }
        </ul>
      </div>
    }
  `,
  styleUrl: './ui-select.scss',
  host: { '[class.is-open]': 'open()', '[class.is-disabled]': 'disabled()' },
})
export class UiSelect implements ControlValueAccessor {
  readonly options = input<SelectOption[]>([]);
  readonly placeholder = input('Select');
  readonly ariaLabel = input('');
  /** id for the trigger, so an external <label for="..."> still works. */
  readonly inputId = input('');
  /** Mark option labels for on-device machine translation (product data such as category names). */
  readonly translateLabels = input(false, { transform: booleanAttribute });

  protected readonly listId = `ui-select-${nextId++}`;
  protected readonly open = signal(false);
  protected readonly active = signal(0);
  protected readonly disabled = signal(false);
  /** Viewport position of the popover (fixed, so scrolling containers and dialogs never clip it). */
  protected readonly place = signal({ top: 0, bottom: 0, left: 0, right: 0, width: 0, up: false, end: false });
  private readonly value = signal<unknown>(undefined);
  private readonly device = inject(DeviceService);
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly trigger = viewChild.required<ElementRef<HTMLButtonElement>>('trigger');
  protected readonly sheet = computed(() => this.device.isPhone());
  protected readonly selectedIndex = computed(() => this.options().findIndex(option => option.value === this.value()));
  private onChange: (value: unknown) => void = () => undefined;
  private onTouched: () => void = () => undefined;
  private typed = '';
  private typedAt = 0;

  constructor() {
    const onDocument = (event: Event) => {
      if (this.open() && !this.sheet() && !this.host.nativeElement.contains(event.target as Node)) this.close(false);
    };
    // A fixed popover would drift from its trigger when the page scrolls or resizes, so close it instead.
    const onMove = (event: Event) => {
      if (this.open() && !this.sheet() && !this.host.nativeElement.contains(event.target as Node)) this.close(false);
    };
    document.addEventListener('pointerdown', onDocument, true);
    window.addEventListener('scroll', onMove, true);
    window.addEventListener('resize', onMove);
    inject(DestroyRef).onDestroy(() => {
      document.removeEventListener('pointerdown', onDocument, true);
      window.removeEventListener('scroll', onMove, true);
      window.removeEventListener('resize', onMove);
    });
  }

  writeValue(value: unknown): void { this.value.set(value); }
  registerOnChange(fn: (value: unknown) => void): void { this.onChange = fn; }
  registerOnTouched(fn: () => void): void { this.onTouched = fn; }
  setDisabledState(disabled: boolean): void { this.disabled.set(disabled); }

  protected optionId(index: number): string { return `${this.listId}-option-${index}`; }
  protected touched(): void { if (!this.open()) this.onTouched(); }

  protected toggle(): void {
    if (this.open()) this.close(true); else this.show();
  }

  protected show(): void {
    if (this.disabled() || !this.options().length) return;
    const rect = this.trigger().nativeElement.getBoundingClientRect();
    const listHeight = Math.min(this.options().length * 44 + 16, 320);
    this.place.set({
      top: rect.bottom + 6, bottom: window.innerHeight - rect.top + 6, left: rect.left, right: window.innerWidth - rect.right,
      width: rect.width, up: window.innerHeight - rect.bottom < listHeight && rect.top > listHeight,
      end: rect.left + Math.max(rect.width, 200) > window.innerWidth - 8,
    });
    this.active.set(Math.max(0, this.selectedIndex()));
    this.open.set(true);
    queueMicrotask(() => this.scrollActiveIntoView());
  }

  protected close(refocus: boolean): void {
    this.open.set(false);
    this.onTouched();
    if (refocus) this.trigger().nativeElement.focus();
  }

  protected choose(index: number): void {
    const option = this.options()[index];
    if (!option) return;
    if (option.value !== this.value()) {
      this.value.set(option.value);
      this.onChange(option.value);
    }
    this.close(true);
  }

  protected onKey(event: KeyboardEvent): void {
    const count = this.options().length;
    if (!count) return;
    const move = (index: number) => { this.active.set((index + count) % count); this.scrollActiveIntoView(); };
    if (!this.open()) {
      if (['Enter', ' ', 'ArrowDown', 'ArrowUp', 'Alt'].includes(event.key)) { event.preventDefault(); this.show(); }
      return;
    }
    switch (event.key) {
      case 'ArrowDown': event.preventDefault(); move(this.active() + 1); break;
      case 'ArrowUp': event.preventDefault(); move(this.active() - 1); break;
      case 'Home': event.preventDefault(); move(0); break;
      case 'End': event.preventDefault(); move(count - 1); break;
      case 'Enter': case ' ': event.preventDefault(); this.choose(this.active()); break;
      case 'Escape': event.preventDefault(); this.close(true); break;
      case 'Tab': this.close(false); break;
      default: this.typeAhead(event.key);
    }
  }

  /** Jump to the next option starting with the typed characters. */
  private typeAhead(key: string): void {
    if (key.length !== 1) return;
    const now = Date.now();
    this.typed = now - this.typedAt > 700 ? key.toLowerCase() : this.typed + key.toLowerCase();
    this.typedAt = now;
    const options = this.options();
    for (let step = 1; step <= options.length; step++) {
      const index = (this.active() + (this.typed.length > 1 ? 0 : step)) % options.length;
      if (options[index].label.toLowerCase().startsWith(this.typed)) {
        this.active.set(index);
        this.scrollActiveIntoView();
        return;
      }
    }
  }

  private scrollActiveIntoView(): void {
    this.host.nativeElement.querySelector(`#${this.optionId(this.active())}`)?.scrollIntoView?.({ block: 'nearest' });
  }
}
