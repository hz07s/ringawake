import { useSyncExternalStore } from 'react';

/** Addresses of the page. `state` is for what must survive a reload without being in the address: the secret of an invitation. */
const listeners = new Set<() => void>();
const tell = () => { for (const listener of listeners) listener(); };
addEventListener('popstate', tell);

const depth = (): number => Number(historyState().depth ?? 0);
export function go(path: string, o: { replace?: boolean; state?: Record<string, unknown> } = {}): void {
  if (o.replace) history.replaceState({ ...o.state, depth: depth() }, '', path);
  else history.pushState({ ...o.state, depth: depth() + 1 }, '', path);
  tell();
}
/** Back if there is somewhere of ours to go back to. */
export function back(otherwise: string): void {
  if (depth() > 0) history.back();
  else go(otherwise, { replace: true });
}

const subscribe = (listener: () => void) => (listeners.add(listener), () => void listeners.delete(listener));
export const usePath = (): string => useSyncExternalStore(subscribe, () => location.pathname);
export const useSearch = (): string => useSyncExternalStore(subscribe, () => location.search);
export const historyState = (): Record<string, unknown> => (history.state ?? {}) as Record<string, unknown>;

export const PATHS = {
  alarms: '/', newAlarm: '/nueva', alarm: (id: string) => `/alarma/${id}`, edit: (id: string) => `/alarma/${id}/editar`, group: (id: string) => `/envio/${id}`,
  friends: '/amigos', friend: (person: string) => `/amigos/${person}`, newGroup: '/amigos/grupo', editGroup: (id: string) => `/amigos/grupo/${id}`,
  invite: '/vincular', enter: '/vincular/codigo', invitation: '/i', confirm: (person: string) => `/vincular/${person}`,
  activity: '/actividad', settings: '/ajustes', sessions: '/ajustes/sesiones', elsewhere: '/ajustes/abrir', data: '/ajustes/datos',
} as const;
export const newFor = (people: readonly string[]): string => `${PATHS.newAlarm}?para=${people.join(',')}`;
