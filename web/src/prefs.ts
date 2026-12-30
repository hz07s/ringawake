import { useSyncExternalStore } from 'react';

/** Taste and habits of this browser. Nothing about people, alarms or sessions. */
export interface Prefs {
  theme: 'system' | 'light' | 'dark';
  accent: 'teal' | 'blue' | 'coral' | 'neutral';
  clock: 24 | 12;
  /** There was a session here: to tell "it was closed" from "you are new". `phone`: the account can be opened again with it. */
  session: null | 'phone' | 'alone';
}
const INITIAL: Prefs = { theme: 'system', accent: 'teal', clock: 24, session: null };
const KEY = 'prefs';

function read(): Prefs {
  try {
    return { ...INITIAL, ...(JSON.parse(localStorage.getItem(KEY) ?? '{}') as Partial<Prefs>) };
  } catch {
    return INITIAL;
  }
}

let current = read();
const listeners = new Set<() => void>();

function apply(): void {
  const { dataset } = document.documentElement;
  if (current.theme === 'system') delete dataset.theme;
  else dataset.theme = current.theme;
  dataset.accent = current.accent;
  // The bar of the browser follows the page, also when the theme is not the one of the system.
  const background = getComputedStyle(document.body).backgroundColor;
  for (const meta of document.querySelectorAll<HTMLMetaElement>('meta[name=theme-color]')) {
    meta.dataset.own ??= meta.content;
    meta.content = current.theme === 'system' ? meta.dataset.own : background;
  }
}

export function setPrefs(change: Partial<Prefs>): void {
  current = { ...current, ...change };
  try {
    localStorage.setItem(KEY, JSON.stringify(current));
  } catch {
    // Private windows can refuse it: it still works until the page is closed.
  }
  apply();
  for (const listener of listeners) listener();
}

export const getPrefs = (): Prefs => current;
export const usePrefs = (): Prefs => useSyncExternalStore((f) => (listeners.add(f), () => listeners.delete(f)), getPrefs);
export { apply as applyPrefs };
