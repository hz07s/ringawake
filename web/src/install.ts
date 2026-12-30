import { useSyncExternalStore } from 'react';

/** Only some browsers let the page offer it. The others need to be told how. */
interface InstallEvent extends Event { prompt(): Promise<void> }
export type Install = 'installed' | 'ready' | 'ios' | 'other';

let offer: InstallEvent | null = null;
let done = false;
const listeners = new Set<() => void>();
const tell = () => { for (const listener of listeners) listener(); };
addEventListener('beforeinstallprompt', (event) => { event.preventDefault(); offer = event as InstallEvent; tell(); });
addEventListener('appinstalled', () => { done = true; offer = null; tell(); });

const state = (): Install =>
  done || matchMedia('(display-mode: standalone)').matches ? 'installed' : offer ? 'ready' : /iPhone|iPad/.test(navigator.userAgent) ? 'ios' : 'other';
export const useInstall = (): Install => useSyncExternalStore((f) => (listeners.add(f), () => void listeners.delete(f)), state);
export async function install(): Promise<void> {
  await offer?.prompt();
  // It serves once.
  offer = null;
  tell();
}

/** With `require-trusted-types-for`, the address of a script has to come from here. */
export function keepShell(): void {
  if (!import.meta.env.PROD || !('serviceWorker' in navigator)) return;
  const types = (window as { trustedTypes?: { createPolicy(name: string, rules: { createScriptURL: (url: string) => string }): { createScriptURL(url: string): string } } }).trustedTypes;
  const url = types ? types.createPolicy('app', { createScriptURL: (u) => (u === '/sw.js' ? u : '') }).createScriptURL('/sw.js') : '/sw.js';
  void navigator.serviceWorker.register(url).catch(() => {});
}
