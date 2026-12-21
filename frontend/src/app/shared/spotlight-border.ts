import { DestroyRef, Directive, ElementRef, afterNextRender, inject } from '@angular/core';

/**
 * Cursor-tracking spotlight: sets --mx/--my (px) on the host so the .spotlight styles can draw a coral hairline
 * and specular sheen under the pointer. Desktop pointers only; disabled for reduced motion. Listeners run outside
 * change detection and updates are batched with requestAnimationFrame.
 */
@Directive({
  selector: '[appSpotlightBorder]',
  host: { class: 'spotlight' },
})
export class SpotlightBorder {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    const destroyRef = inject(DestroyRef);
    afterNextRender(() => {
      const element = this.host.nativeElement;
      if (!matchMedia('(hover: hover) and (pointer: fine)').matches
          || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
      let frame = 0;
      let x = 0;
      let y = 0;
      const move = (event: PointerEvent) => {
        const bounds = element.getBoundingClientRect();
        x = event.clientX - bounds.left;
        y = event.clientY - bounds.top;
        if (frame) return;
        frame = requestAnimationFrame(() => {
          frame = 0;
          element.style.setProperty('--mx', `${x}px`);
          element.style.setProperty('--my', `${y}px`);
        });
      };
      const enter = () => element.classList.add('is-lit');
      const leave = () => element.classList.remove('is-lit');
      element.addEventListener('pointermove', move, { passive: true });
      element.addEventListener('pointerenter', enter, { passive: true });
      element.addEventListener('pointerleave', leave, { passive: true });
      destroyRef.onDestroy(() => {
        cancelAnimationFrame(frame);
        element.removeEventListener('pointermove', move);
        element.removeEventListener('pointerenter', enter);
        element.removeEventListener('pointerleave', leave);
      });
    });
  }
}
