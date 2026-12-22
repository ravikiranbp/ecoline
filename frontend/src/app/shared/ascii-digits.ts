import { Directive, ElementRef, inject } from '@angular/core';
import { NgControl } from '@angular/forms';
import { asciiDigits } from './phone';

/** Converts Arabic digits typed into phone fields (٩٩٩٩ → 9999) so Arabic keyboards work everywhere. */
@Directive({
  selector: 'input[type=tel], input[appAsciiDigits]',
  host: { '(input)': 'convert()' },
})
export class AsciiDigitsInput {
  private readonly element = inject<ElementRef<HTMLInputElement>>(ElementRef);
  private readonly control = inject(NgControl, { optional: true, self: true });

  convert(): void {
    const input = this.element.nativeElement;
    const converted = asciiDigits(input.value);
    if (converted === input.value) return;
    const caret = input.selectionStart;
    input.value = converted;
    if (caret !== null) input.setSelectionRange(caret, caret);
    this.control?.viewToModelUpdate(converted);
    this.control?.control?.setValue(converted, { emitModelToViewChange: false });
  }
}
