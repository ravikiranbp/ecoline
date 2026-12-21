import { Component, Injectable, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

export interface Toast { id: number; title: string; body?: string; link?: string; queryParams?: Record<string, string> }

/** Short-lived, non-blocking notifications (e.g. a new order arriving on the live stream). */
@Injectable({ providedIn: 'root' })
export class ToastService {
  readonly toasts = signal<Toast[]>([]);
  private next = 1;

  show(toast: Omit<Toast, 'id'>, durationMs = 6000): void {
    const id = this.next++;
    this.toasts.update(list => [...list.slice(-3), { ...toast, id }]);
    setTimeout(() => this.dismiss(id), durationMs);
  }

  dismiss(id: number): void {
    this.toasts.update(list => list.filter(toast => toast.id !== id));
  }
}

@Component({
  selector: 'app-toast-host',
  imports: [RouterLink],
  template: `
    <div class="stack" role="status" aria-live="polite">
      @for (toast of service.toasts(); track toast.id) {
        <div class="toast" animate.enter="toast-in" animate.leave="toast-out">
          <span class="beacon" aria-hidden="true"></span>
          <div class="body">
            @if (toast.link) {
              <a [routerLink]="toast.link" [queryParams]="toast.queryParams" (click)="service.dismiss(toast.id)">{{ toast.title }}</a>
            } @else { <strong>{{ toast.title }}</strong> }
            @if (toast.body) { <span class="u-mono">{{ toast.body }}</span> }
          </div>
          <button type="button" (click)="service.dismiss(toast.id)" aria-label="Dismiss notification">✕</button>
        </div>
      }
    </div>
  `,
  styles: [`
    .stack { position: fixed; inset-block-end: 1.25rem; inset-inline-end: 1.25rem; z-index: 40;
      display: grid; gap: .6rem; inline-size: min(22rem, calc(100% - 2.5rem)); pointer-events: none; }
    .toast { pointer-events: auto; display: grid; grid-template-columns: auto 1fr auto; gap: .75rem; align-items: center;
      padding: .8rem 1rem; border-radius: .6rem; color: var(--text-primary);
      background: rgb(33 33 37 / 85%); backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px);
      border: 1px solid var(--border-hairline); border-inline-start: 3px solid var(--accent-coral);
      box-shadow: 0 12px 32px rgb(0 0 0 / 45%); }
    .beacon { inline-size: .55rem; block-size: .55rem; border-radius: 50%; background: var(--accent-coral);
      box-shadow: 0 0 0 0 var(--accent-coral); animation: toast-pulse 1.6s var(--ease-out) infinite; }
    .body { display: grid; gap: .15rem; min-inline-size: 0; }
    .body a, .body strong { color: var(--text-primary); font-weight: 600; text-decoration: none; }
    .body a:hover { color: var(--accent-coral); }
    .body span { color: var(--text-secondary); font-size: .85rem; }
    button { background: none; border: none; color: var(--text-secondary); cursor: pointer; }
    button:hover { color: var(--text-primary); }
    .toast-in { animation: toast-in var(--duration-slow) var(--ease-out) backwards; }
    .toast-out { animation: toast-out var(--duration-base) var(--ease-in-out) forwards; }
    @keyframes toast-in { from { opacity: 0; transform: translateY(calc(16px * var(--motion))) scale(.97); } }
    @keyframes toast-out { to { opacity: 0; transform: translateY(calc(8px * var(--motion))); } }
    @keyframes toast-pulse { 70% { box-shadow: 0 0 0 .45rem transparent; } 100% { box-shadow: 0 0 0 0 transparent; } }
  `],
})
export class ToastHost {
  readonly service = inject(ToastService);
}
