import { Injectable, signal } from '@angular/core';
import { AR_EXACT, AR_PATTERNS } from './ar';

export type Language = 'en' | 'ar';
const STORAGE_KEY = 'euroline-language';

/** The language chosen in a previous visit; English by default. Read before Angular starts (LOCALE_ID). */
export function storedLanguage(): Language {
  try {
    return localStorage.getItem(STORAGE_KEY) === 'ar' ? 'ar' : 'en';
  } catch {
    return 'en';
  }
}

export function applyDocumentLanguage(language: Language): void {
  document.documentElement.lang = language;
  document.documentElement.dir = language === 'ar' ? 'rtl' : 'ltr';
}

// Minimal typing for Chrome's on-device Translator API (Chrome/Edge 138+ desktop).
interface OnDeviceTranslator { translate(text: string): Promise<string> }
interface TranslatorFactory {
  availability(options: { sourceLanguage: string; targetLanguage: string }): Promise<string>;
  create(options: { sourceLanguage: string; targetLanguage: string }): Promise<OnDeviceTranslator>;
}
const translatorApi = (): TranslatorFactory | undefined =>
  (globalThis as unknown as { Translator?: TranslatorFactory }).Translator;
const PAIR = { sourceLanguage: 'en', targetLanguage: 'ar' };

interface Pattern { regex: RegExp; target: string }
const SKIP = 'script, style, textarea, input, [translate="no"], [contenteditable="true"]';
const ATTRIBUTES = ['placeholder', 'aria-label', 'title'];

/**
 * Translates the rendered page to Arabic in place. Fixed interface text comes from AR_EXACT/AR_PATTERNS.
 * Elements marked [data-mt] (product data) are machine-translated on the device when the browser supports it,
 * otherwise left in English. Values users type, and elements marked translate="no", are never changed.
 */
@Injectable({ providedIn: 'root' })
export class PageTranslator {
  readonly language: Language = storedLanguage();
  private readonly patterns: Pattern[] = AR_PATTERNS
    .map(([source, target]) => ({
      regex: new RegExp('^' + source.split('{}').map(part => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
        .join('(.+?)') + '$', 's'),
      target,
    }))
    .sort((a, b) => b.regex.source.length - a.regex.source.length);
  /** Last text this translator wrote to each node, to tell its own writes apart from Angular updates. */
  private readonly written = new WeakMap<Node, string>();
  private readonly machine = new Map<string, Promise<string>>();
  private translator: Promise<OnDeviceTranslator | null> | null = null;
  private observer: MutationObserver | null = null;
  private root: HTMLElement | null = null;
  /** State of on-device machine translation for product data, for the UI. */
  readonly machineState = signal<'pending' | 'ready' | 'downloading' | 'needs-download' | 'unsupported'>('pending');

  /** Saves the choice and reloads so dates, direction and all text switch together. */
  switchTo(language: Language): void {
    try { localStorage.setItem(STORAGE_KEY, language); } catch { /* private mode: still switch for this load */ }
    // Start any on-device model download while we still have the user's click.
    if (language === 'ar') void translatorApi()?.create(PAIR).catch(() => undefined);
    location.reload();
  }

  start(root: HTMLElement): void {
    if (this.language !== 'ar' || this.observer) return;
    this.root = root;
    this.walk(root);
    this.observer = new MutationObserver(mutations => {
      for (const mutation of mutations) {
        if (mutation.type === 'characterData') this.translateText(mutation.target as Text);
        else if (mutation.type === 'attributes') this.translateAttribute(mutation.target as Element, mutation.attributeName!);
        else mutation.addedNodes.forEach(node => this.walk(node));
      }
    });
    this.observer.observe(root, { subtree: true, childList: true, characterData: true,
      attributes: true, attributeFilter: ATTRIBUTES });
  }

  /** Arabic for a known interface phrase or pattern; null when the text is not part of the dictionary. */
  translate(text: string): string | null {
    const key = text.replace(/\s+/g, ' ').trim();
    if (!key) return null;
    const exact = AR_EXACT[key];
    if (exact) return exact;
    for (const { regex, target } of this.patterns) {
      const match = regex.exec(key);
      if (match) return target.replace(/\{(\d)\}/g, (_, index) => {
        const value = match[Number(index) + 1].trim();
        return AR_EXACT[value] ?? value;
      });
    }
    return null;
  }

  private walk(node: Node): void {
    if (node.nodeType === Node.TEXT_NODE) {
      this.translateText(node as Text);
      return;
    }
    if (!(node instanceof Element)) return;
    if (node.closest(SKIP)) return;
    for (const name of ATTRIBUTES) if (node.hasAttribute(name)) this.translateAttribute(node, name);
    const walker = document.createTreeWalker(node, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
    for (let current = walker.nextNode(); current; current = walker.nextNode()) {
      if (current.nodeType === Node.TEXT_NODE) this.translateText(current as Text);
      else for (const name of ATTRIBUTES) {
        if ((current as Element).hasAttribute(name)) this.translateAttribute(current as Element, name);
      }
    }
  }

  private translateText(node: Text): void {
    const value = node.nodeValue ?? '';
    if (this.written.get(node) === value || !value.trim()) return;
    const parent = node.parentElement;
    if (!parent || parent.closest(SKIP)) return;
    if (parent.closest('[data-mt]')) {
      void this.machineTranslate(node, value);
      return;
    }
    const arabic = this.translate(value);
    if (arabic !== null) this.write(node, value, arabic);
  }

  private translateAttribute(element: Element, name: string): void {
    if (element.closest(SKIP)) return;
    const value = element.getAttribute(name) ?? '';
    const marker = `${name}:${value}`;
    if (this.written.get(element) === marker) return;
    const arabic = this.translate(value);
    if (arabic === null) return;
    this.written.set(element, `${name}:${arabic}`);
    element.setAttribute(name, arabic);
  }

  private write(node: Text, original: string, arabic: string): void {
    const leading = original.match(/^\s*/)?.[0] ?? '';
    const trailing = original.match(/\s*$/)?.[0] ?? '';
    const next = leading + arabic + trailing;
    this.written.set(node, next);
    node.nodeValue = next;
  }

  private async machineTranslate(node: Text, value: string): Promise<void> {
    const translator = await this.onDeviceTranslator();
    if (!translator) return;
    let pending = this.machine.get(value);
    if (!pending) {
      // Translate line by line so specification lists keep their layout.
      pending = Promise.all(value.split('\n').map(line => line.trim() ? translator.translate(line) : Promise.resolve(line)))
        .then(lines => lines.join('\n'))
        .catch(() => value);
      this.machine.set(value, pending);
    }
    const arabic = await pending;
    // Angular may have replaced the text meanwhile; only write over the value we translated.
    if (node.nodeValue === value && arabic !== value) {
      this.written.set(node, arabic);
      node.nodeValue = arabic;
    }
  }

  private onDeviceTranslator(): Promise<OnDeviceTranslator | null> {
    this.translator ??= (async () => {
      const api = translatorApi();
      if (!api) {
        this.machineState.set('unsupported');
        return null;
      }
      // A model download started by the toggle click may still be running; wait for it for up to two minutes.
      for (let attempt = 0; attempt < 60; attempt++) {
        const availability = await withTimeout(api.availability(PAIR), 5000).catch(() => 'unavailable');
        if (availability === 'available') {
          const translator = await withTimeout(api.create(PAIR), 10000).catch(() => null);
          this.machineState.set(translator ? 'ready' : 'unsupported');
          return translator;
        }
        if (availability === 'downloadable') {
          // Creating now would need a user click; offer a button instead.
          this.machineState.set('needs-download');
          return null;
        }
        if (availability !== 'downloading') {
          this.machineState.set('unsupported');
          return null;
        }
        this.machineState.set('downloading');
        await new Promise(resolve => setTimeout(resolve, 2000));
      }
      this.machineState.set('unsupported');
      return null;
    })();
    return this.translator;
  }

  /** Called from a user click: downloads the on-device model if needed, then translates product text. */
  async enableMachineTranslation(): Promise<void> {
    const api = translatorApi();
    if (!api) return;
    this.machineState.set('downloading');
    const translator = await api.create(PAIR).catch(() => null);
    this.machineState.set(translator ? 'ready' : 'unsupported');
    this.translator = Promise.resolve(translator);
    if (translator && this.root) {
      this.root.querySelectorAll('[data-mt]').forEach(element => this.walk(element));
    }
  }
}

function withTimeout<T>(promise: Promise<T>, milliseconds: number): Promise<T> {
  return Promise.race([promise, new Promise<T>((_, reject) =>
    setTimeout(() => reject(new Error('timeout')), milliseconds))]);
}
