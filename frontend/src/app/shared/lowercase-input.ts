import { Directive, ElementRef, inject } from '@angular/core';
import { NgControl } from '@angular/forms';

/**
 * Lower-cases what is typed into email fields (and fields marked `appLowercase`, e.g. "email or phone"),
 * so "Admin@EuroLine.com" is entered as "admin@euroline.com". Emails are case-insensitive throughout the store.
 */
@Directive({
  selector: 'input[type=email], input[appLowercase]',
  host: { '(input)': 'lowercase()' },
})
export class LowercaseInput {
  private readonly element = inject<ElementRef<HTMLInputElement>>(ElementRef);
  private readonly control = inject(NgControl, { optional: true, self: true });

  lowercase(): void {
    const input = this.element.nativeElement;
    const lower = input.value.toLowerCase();
    if (lower === input.value) return;
    // Email inputs do not support selection APIs; text inputs keep the caret where it was.
    const caret = input.type === 'email' ? null : input.selectionStart;
    input.value = lower;
    if (caret !== null) input.setSelectionRange(caret, caret);
    this.control?.viewToModelUpdate(lower);
    this.control?.control?.setValue(lower, { emitModelToViewChange: false });
  }
}
