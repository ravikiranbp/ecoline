import { Component, forwardRef, input, signal } from '@angular/core';
import { ControlValueAccessor, NG_VALUE_ACCESSOR } from '@angular/forms';
import { KuwaitArea, matchAreas } from './kuwait-areas';

let nextId = 0;

/** Type-to-search Kuwait area (English or Arabic). Picking a suggestion stores the English name; free text is allowed. */
@Component({
  selector: 'app-area-input',
  providers: [{ provide: NG_VALUE_ACCESSOR, useExisting: forwardRef(() => AreaInput), multi: true }],
  template: `
    <input [id]="inputId()" type="text" autocomplete="address-level2" role="combobox" aria-autocomplete="list"
           [attr.aria-expanded]="open()" [attr.aria-controls]="listId" [attr.aria-invalid]="invalid() || null"
           [attr.aria-describedby]="describedBy() || null"
           [attr.aria-activedescendant]="open() && active() >= 0 ? listId + '-' + active() : null"
           [value]="value()" [disabled]="disabled()" placeholder="Start typing, e.g. Salmiya"
           (input)="type($any($event.target).value)" (focus)="show()" (blur)="blur()" (keydown)="key($event)">
    @if (open() && suggestions().length) {
      <ul class="suggestions" [id]="listId" role="listbox" aria-label="Areas">
        @for (area of suggestions(); track area.en; let i = $index) {
          <li [id]="listId + '-' + i" role="option" [attr.aria-selected]="i === active()" [class.active]="i === active()"
              (mousedown)="$event.preventDefault()" (click)="pick(area)" (mouseenter)="active.set(i)">
            <span class="en" translate="no">{{ area.en }}</span>
            <span class="ar" lang="ar" dir="rtl" translate="no">{{ area.ar }}</span>
            <span class="gov">{{ area.governorate }}</span>
          </li>
        }
      </ul>
    }
  `,
  styles: [`
    :host { position: relative; display: block; }
    input { inline-size: 100%; }
    input[aria-invalid='true'] { border-color: var(--status-danger); box-shadow: 0 0 0 1px var(--status-danger); }
    @media (max-width: 599px) { input { font-size: 16px; } }
    .suggestions { position: absolute; z-index: 30; inset-inline: 0; inset-block-start: calc(100% + 4px); margin: 0;
      padding: .35rem; max-block-size: 18rem; overflow-y: auto; list-style: none; border: 1px solid var(--border-strong);
      border-radius: var(--radius-md); background: var(--bg-surface-elevated); box-shadow: var(--shadow-float); }
    li { display: grid; grid-template-columns: 1fr auto; gap: 0 .75rem; padding: .5rem .65rem; border-radius: var(--radius-sm, 6px);
      cursor: pointer; }
    li.active { background: color-mix(in srgb, var(--accent-coral) 14%, transparent); }
    .en { font-weight: 600; }
    .ar { justify-self: end; color: var(--text-secondary); }
    .gov { grid-column: 1 / -1; color: var(--text-muted); font-size: .75rem; }
  `],
})
export class AreaInput implements ControlValueAccessor {
  readonly inputId = input('');
  readonly invalid = input(false);
  readonly describedBy = input('');
  protected readonly listId = `area-list-${nextId++}`;
  protected readonly value = signal('');
  protected readonly open = signal(false);
  protected readonly active = signal(-1);
  protected readonly disabled = signal(false);
  protected readonly suggestions = signal<KuwaitArea[]>([]);
  private onChange: (value: string) => void = () => undefined;
  private onTouched: () => void = () => undefined;

  writeValue(value: string | null): void { this.value.set(value ?? ''); }
  registerOnChange(fn: (value: string) => void): void { this.onChange = fn; }
  registerOnTouched(fn: () => void): void { this.onTouched = fn; }
  setDisabledState(disabled: boolean): void { this.disabled.set(disabled); }

  protected type(text: string): void {
    this.value.set(text);
    this.onChange(text);
    this.show();
  }

  protected show(): void {
    this.suggestions.set(matchAreas(this.value()));
    this.active.set(-1);
    this.open.set(true);
  }

  protected pick(area: KuwaitArea): void {
    this.value.set(area.en);
    this.onChange(area.en);
    this.open.set(false);
  }

  protected blur(): void {
    this.open.set(false);
    this.onTouched();
  }

  protected key(event: KeyboardEvent): void {
    const count = this.suggestions().length;
    if (event.key === 'ArrowDown' && count) {
      event.preventDefault();
      if (!this.open()) this.show();
      this.active.set((this.active() + 1) % count);
    } else if (event.key === 'ArrowUp' && count) {
      event.preventDefault();
      this.active.set((this.active() - 1 + count) % count);
    } else if (event.key === 'Enter' && this.open() && this.active() >= 0) {
      event.preventDefault();
      this.pick(this.suggestions()[this.active()]);
    } else if (event.key === 'Escape') {
      this.open.set(false);
    }
  }
}
