import { Component, ElementRef, Injectable, effect, inject, signal, viewChild } from '@angular/core';

export interface ConfirmOptions {
  title: string;
  message?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  /** "danger" for destructive actions (red confirm button). */
  tone?: 'primary' | 'danger';
}

interface PendingConfirm extends ConfirmOptions { resolve: (confirmed: boolean) => void }

/** Themed replacement for window.confirm(): `if (!(await confirm.ask({ title: '…' }))) return;` */
@Injectable({ providedIn: 'root' })
export class ConfirmService {
  readonly pending = signal<PendingConfirm | null>(null);

  ask(options: ConfirmOptions): Promise<boolean> {
    this.pending()?.resolve(false);
    return new Promise(resolve => this.pending.set({ ...options, resolve }));
  }

  settle(confirmed: boolean): void {
    const pending = this.pending();
    this.pending.set(null);
    pending?.resolve(confirmed);
  }
}

/** Renders the active confirmation: a centred dialog on desktop/tablet, a bottom sheet on phones. */
@Component({
  selector: 'app-confirm-host',
  template: `
    @if (service.pending(); as dialog) {
      <div class="scrim" (click)="service.settle(false)" aria-hidden="true" animate.enter="fx-fade-in" animate.leave="fx-fade-out"></div>
      <div class="dialog" role="alertdialog" aria-modal="true" aria-labelledby="confirm-title"
           [attr.aria-describedby]="dialog.message ? 'confirm-message' : null"
           animate.enter="confirm-in" animate.leave="confirm-out" (keydown)="onKey($event)">
        <h2 id="confirm-title">{{ dialog.title }}</h2>
        @if (dialog.message) { <p id="confirm-message">{{ dialog.message }}</p> }
        <div class="actions">
          <button type="button" class="btn btn--ghost" (click)="service.settle(false)">{{ dialog.cancelLabel ?? 'Cancel' }}</button>
          <button #confirmButton type="button" class="btn" [class.btn--primary]="dialog.tone !== 'danger'"
                  [class.danger]="dialog.tone === 'danger'" (click)="service.settle(true)">{{ dialog.confirmLabel ?? 'Confirm' }}</button>
        </div>
      </div>
    }
  `,
  styles: [`
    .scrim { position: fixed; inset: 0; z-index: 90; background: rgba(10, 10, 12, 0.6);
      backdrop-filter: blur(6px); -webkit-backdrop-filter: blur(6px); }
    .dialog { position: fixed; inset-block-start: 50%; inset-inline-start: 50%; z-index: 91; inline-size: min(26rem, calc(100vw - 2rem));
      translate: -50% -50%; padding: 1.4rem; border: 1px solid var(--border-strong); border-block-start: 2px solid var(--accent-coral);
      border-radius: var(--radius-lg); background: rgba(33, 33, 37, 0.97); color: var(--text-primary);
      box-shadow: var(--shadow-float, 0 24px 60px rgb(0 0 0 / 55%)), var(--highlight-inset); }
    :host-context([dir='rtl']) .dialog { translate: 50% -50%; }
    h2 { margin: 0 0 0.5rem; font-size: 1.1rem; line-height: 1.35; }
    p { margin: 0; color: var(--text-secondary); line-height: 1.55; }
    .actions { display: flex; justify-content: flex-end; gap: 0.6rem; margin-block-start: 1.25rem; }
    .danger { border-color: var(--status-danger); background: var(--status-danger); color: #fff; }
    .danger:hover { filter: brightness(1.08); border-color: var(--status-danger); }
    .confirm-in { animation: confirm-in var(--duration-base) var(--ease-out) backwards; }
    .confirm-out { animation: confirm-out var(--duration-fast, 120ms) var(--ease-in-out) forwards; }
    @keyframes confirm-in { from { opacity: 0; scale: calc(1 - 0.04 * var(--motion)); } }
    @keyframes confirm-out { to { opacity: 0; scale: calc(1 - 0.03 * var(--motion)); } }

    :host-context([data-device='phone']) .dialog { inset-block: auto 0; inset-inline: 0; inline-size: auto; translate: none;
      padding-block-end: calc(1.4rem + env(safe-area-inset-bottom)); border-radius: 20px 20px 0 0; border-block-end: 0; }
    :host-context([data-device='phone']) .actions { flex-direction: column-reverse; }
    :host-context([data-device='phone']) .actions .btn { inline-size: 100%; min-block-size: 48px; }
    :host-context([data-device='phone']) .confirm-in { animation-name: confirm-sheet-in; }
    :host-context([data-device='phone']) .confirm-out { animation-name: confirm-sheet-out; }
    @keyframes confirm-sheet-in { from { transform: translateY(calc(100% * var(--motion))); } }
    @keyframes confirm-sheet-out { to { transform: translateY(calc(100% * var(--motion))); opacity: 0.6; } }
  `],
})
export class ConfirmHost {
  protected readonly service = inject(ConfirmService);
  private readonly confirmButton = viewChild<ElementRef<HTMLButtonElement>>('confirmButton');
  private returnFocus: HTMLElement | null = null;

  constructor() {
    effect(() => {
      if (this.service.pending()) {
        this.returnFocus = document.activeElement as HTMLElement | null;
        queueMicrotask(() => this.confirmButton()?.nativeElement.focus());
      } else {
        this.returnFocus?.focus?.();
        this.returnFocus = null;
      }
    });
  }

  /** Esc cancels; Tab stays within the two buttons. */
  protected onKey(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      event.preventDefault();
      this.service.settle(false);
    } else if (event.key === 'Tab') {
      const buttons = [...(event.currentTarget as HTMLElement).querySelectorAll<HTMLButtonElement>('button')];
      const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
      event.preventDefault();
      buttons[(index + (event.shiftKey ? -1 : 1) + buttons.length) % buttons.length]?.focus();
    }
  }
}
