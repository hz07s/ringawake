/**
 * What the server says, kept in memory and nowhere else. The state is replaced by each answer of the server; the only thing added here
 * is whether it is recent (`net`) and the texts written in this page, which the server does not give back.
 */
import { useSyncExternalStore } from 'react';
import { LiveMessage } from '@wake/contract';
import type { CreateAlarm, CreatedAlarms, Link, Outgoing, Snapshot } from '@wake/contract';
import type { z } from 'zod';
import type { Invite as InviteSchema, LinkCard } from '@wake/contract';
import { Failure, call, failureOf } from './api.ts';
import { EMPTY, forget, readBook } from './logic/book.ts';
import type { Book } from './logic/book.ts';
import { getPrefs, setPrefs } from './prefs.ts';
import { T } from './texts.ts';

export type Invite = z.infer<typeof InviteSchema>;
export type Card = z.infer<typeof LinkCard> & { at: number };
export type Left = 'closed' | 'left' | 'deleted' | null;

export interface State {
  /** `unreachable`: it was never possible to ask. `broken`: the server speaks another version. */
  phase: 'loading' | 'out' | 'in' | 'unreachable' | 'broken';
  left: Left;
  /** `live`: changes arrive by themselves. `asking`: asked every few seconds. `offline`: what is on the screen can be old. */
  net: 'live' | 'asking' | 'offline';
  snapshot: Snapshot | null;
  /** Of the last answer, with the clock of the server. */
  syncedAt: number;
  cards: Record<string, Card>;
  /** By alarm. They are gone when the page is closed. */
  messages: Record<string, string>;
  /** Whose cancellation the server took. One that is ringing goes on saying so until the phone is quiet. */
  cancelled: readonly string[];
  invite: Invite | null;
  book: Book;
  toast: { id: number; text: string } | null;
}

let state: State = { phase: 'loading', left: null, net: 'asking', snapshot: null, syncedAt: 0, cards: {}, messages: {}, cancelled: [], invite: null, book: EMPTY, toast: null };
const listeners = new Set<() => void>();
function set(change: Partial<State>): void {
  state = { ...state, ...change };
  for (const listener of listeners) listener();
}
export const getState = (): State => state;
const subscribe = (listener: () => void) => (listeners.add(listener), () => void listeners.delete(listener));
export const useStore = <V>(select: (s: State) => V): V => useSyncExternalStore(subscribe, () => select(state));

/** The clock of this device can be wrong: the one of the server rules. */
let offset = 0;
export const now = (): number => Date.now() + offset;
const heard = (serverTime: number) => { offset = serverTime - Date.now(); };

/** Of this device: the one of the account is of the phone that rings. */
export const zone = (): string => Intl.DateTimeFormat().resolvedOptions().timeZone;

let toasts = 0;
export const say = (text: string): void => set({ toast: { id: ++toasts, text } });
export const unsay = (id: number): void => { if (state.toast?.id === id) set({ toast: null }); };

// ---------- Groups and own names ----------

const bookKey = (person: string) => `book.${person}`;
export function setBook(change: (book: Book) => Book): void {
  const book = change(state.book);
  if (book === state.book) return;
  set({ book });
  const me = state.snapshot?.me.person;
  try {
    if (me) localStorage.setItem(bookKey(me), JSON.stringify(book));
  } catch {
    // It stays until the page is closed.
  }
}

// ---------- Session ----------

function leave(left: Left): void {
  stopLive();
  const me = state.snapshot?.me.person;
  // Closed on purpose: nothing of the friends stays in this browser. If it only expired, they are needed when coming back.
  if (left !== 'closed') {
    try {
      if (me) localStorage.removeItem(bookKey(me));
    } catch { /* Nothing was kept either. */ }
    setPrefs({ session: null });
  }
  set({ phase: 'out', left, snapshot: null, cards: {}, messages: {}, cancelled: [], invite: null, book: EMPTY });
}

function enter(snapshot: Snapshot): void {
  heard(snapshot.server_time);
  const { me } = snapshot;
  const known = state.snapshot?.me.person === me.person;
  let book = state.book;
  if (!known) {
    try {
      book = readBook(localStorage.getItem(bookKey(me.person)));
    } catch {
      book = EMPTY;
    }
  }
  const session = me.ringer ? 'phone' : 'alone';
  if (getPrefs().session !== session) setPrefs({ session });
  const invite = state.invite && snapshot.invites.some((i) => i.invite === state.invite!.invite) ? state.invite : null;
  set({ phase: 'in', left: null, snapshot, syncedAt: snapshot.server_time, invite, book, ...(!known && { cards: {}, messages: {} }) });
  // Without a phone, the warnings of the server follow the clock of this browser.
  if (!me.ringer && me.zone !== zone() && !known) void call('updateMe', { body: { zone: zone() } }).catch(() => {});
}

/** How many changes arrived by the channel: an answer that was on its way meanwhile can be older than what is already known. */
let news = 0;
const MOST_REPEATS = 3;

let syncing: Promise<void> | null = null;
let again = false;
/** Asks for everything. Several at once become one, and another one if something changed in the meantime. */
export function refresh(): Promise<void> {
  if (syncing) {
    again = true;
    return syncing;
  }
  syncing = (async () => {
    let repeats = 0;
    do {
      again = false;
      const before = news;
      try {
        const snapshot = await call('sync');
        if (news !== before && repeats++ < MOST_REPEATS) {
          again = true;
          continue;
        }
        enter(snapshot);
        if (state.net === 'offline') set({ net: 'asking' });
      } catch (error) {
        const { code, seconds } = failureOf(error);
        if (code === 'unauthorized') leave(state.snapshot || getPrefs().session ? 'closed' : state.left);
        else if (code === 'unreadable') set({ phase: 'broken' });
        // Too many requests says nothing about the connection.
        else if (code === 'rate_limited') {
          clearTimeout(retry);
          retry = setTimeout(() => void (state.snapshot ? refresh() : start()), Math.max(5, seconds ?? 5) * 1000);
        } else set({ net: 'offline', ...(!state.snapshot && { phase: 'unreachable' as const }) });
        return;
      }
    } while (again);
  })().finally(() => { syncing = null; });
  return syncing;
}

/** For whatever the person asks for: a closed session is noticed here too. */
export async function ask<N extends Parameters<typeof call>[0]>(name: N, o: Parameters<typeof call<N>>[1] = {}): ReturnType<typeof call<N>> {
  try {
    return await call(name, o);
  } catch (error) {
    const failure = failureOf(error);
    if (failure.code === 'unauthorized') leave('closed');
    if (failure.code === 'network') set({ net: 'offline' });
    throw failure;
  }
}

// ---------- Live ----------

let socket: WebSocket | null = null;
let retry: ReturnType<typeof setTimeout> | undefined;
let beat: ReturnType<typeof setInterval> | undefined;
/** Runs while something is expected from the channel: the browser does not say that it hangs. */
let doubt: ReturnType<typeof setTimeout> | undefined;
let failures = 0;
const PING_MS = 25_000;
const PATIENCE_MS = 8_000;
const LONGEST_RETRY_MS = 15_000;

function stopLive(): void {
  clearTimeout(retry);
  clearInterval(beat);
  clearTimeout(doubt);
  const old = socket;
  socket = null;
  old?.close();
}

function expectAnswer(which: WebSocket): void {
  clearTimeout(doubt);
  doubt = setTimeout(() => lost(which), PATIENCE_MS);
}
function ping(which: WebSocket): void {
  if (which.readyState !== WebSocket.OPEN) return lost(which);
  which.send('ping');
  expectAnswer(which);
}

function connect(): void {
  stopLive();
  if (state.phase !== 'in') return;
  const mine = (socket = new WebSocket(`${location.origin.replace(/^http/, 'ws')}/v1/live`));
  expectAnswer(mine);
  mine.onopen = () => {
    if (socket !== mine) return;
    clearTimeout(doubt);
    failures = 0;
    set({ net: 'live' });
    // Whatever happened between the last answer and now.
    void refresh();
    beat = setInterval(() => ping(mine), PING_MS);
  };
  mine.onmessage = ({ data }) => {
    if (socket !== mine) return;
    clearTimeout(doubt);
    if (data === 'pong') return;
    const message = LiveMessage.safeParse(parse(String(data)));
    if (!message.success) return void refresh();
    if (message.data.type === 'outgoing') {
      news++;
      put(message.data.alarm);
    }
    else void refresh();
  };
  mine.onclose = ({ code }) => {
    if (socket !== mine) return;
    if (code === 4001) leave('closed');
    else lost(mine);
  };
}

function lost(which: WebSocket): void {
  if (socket !== which) return;
  stopLive();
  set({ net: navigator.onLine ? 'asking' : 'offline' });
  schedule();
}

/** First it asks, which also tells if the session is closed, and then it listens again. */
function schedule(): void {
  clearTimeout(retry);
  retry = setTimeout(() => void refresh().then(() => {
    if (state.phase !== 'in') return;
    if (state.net === 'offline') schedule();
    else connect();
  }), failures === 0 ? 300 : Math.min(LONGEST_RETRY_MS, 1000 * 2 ** failures) * (0.7 + Math.random() * 0.3));
  failures++;
}

function hurry(): void {
  if (state.phase === 'unreachable') void start();
  else if (state.phase === 'in' && state.net !== 'live') {
    failures = 0;
    schedule();
  }
}

function parse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

export async function start(): Promise<void> {
  if (state.phase === 'unreachable') set({ phase: 'loading' });
  await refresh();
  if (state.phase === 'in') connect();
  else if (state.phase === 'unreachable') retry = setTimeout(() => void start(), 10_000);
}

export function listen(): void {
  addEventListener('online', hurry);
  addEventListener('offline', () => state.phase === 'in' && socket && lost(socket));
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState !== 'visible' || state.phase === 'out') return;
    // A computer that slept believes that the channel is still open.
    if (state.net === 'live' && socket) {
      void refresh();
      ping(socket);
    } else hurry();
  });
}

// ---------- What the person does ----------

function put(alarm: Outgoing): void {
  const { snapshot } = state;
  if (!snapshot) return;
  const rest = snapshot.outgoing.filter((a) => a.alarm !== alarm.alarm);
  set({ snapshot: { ...snapshot, outgoing: [...rest, alarm] } });
}
/** The answer to a repeated request is the first one again, so its state can be old even if nothing arrived meanwhile. */
const STALE = -1;
/** What an answer says of an alarm, unless something newer arrived while it came: then it is asked again. */
function settle(alarm: Outgoing, before: number): void {
  if (news === before || !state.snapshot?.outgoing.some((a) => a.alarm === alarm.alarm)) put(alarm);
  if (news !== before) void refresh();
}
function putLink(link: Link): void {
  const { snapshot } = state;
  if (snapshot) set({ snapshot: { ...snapshot, links: [...snapshot.links.filter((l) => l.person !== link.person), link] } });
}

export async function signUp(name: string): Promise<void> {
  await call('createPerson', { body: { kind: 'web', name, label: deviceLabel(), zone: zone() } });
  await start();
}

export async function closeSession(device: string): Promise<void> {
  if (state.snapshot?.me.device === device) return depart('left', () => ask('closeDevice', { params: { device } }));
  await ask('closeDevice', { params: { device } });
}
/** The channel also says that the session was closed, and it can arrive before the answer: then it would look like somebody else did it. */
async function depart(left: Left, how: () => Promise<unknown>): Promise<void> {
  stopLive();
  try {
    await how();
  } catch (error) {
    if (state.phase === 'in') connect();
    throw error;
  }
  leave(left);
}
export async function deleteAccount(): Promise<void> {
  await depart('deleted', () => ask('deleteMe'));
}
export async function cutAll(): Promise<void> {
  await depart('left', () => ask('cutAll'));
}

export async function setAlarm(body: CreateAlarm): Promise<CreatedAlarms> {
  const answer = await ask('createAlarm', { body });
  for (const { alarm } of answer.results) {
    if (!alarm) continue;
    settle(alarm, STALE);
    if (body.text && alarm.has_text) set({ messages: { ...state.messages, [alarm.alarm]: body.text } });
  }
  return answer;
}
export async function editAlarm(alarm: Outgoing, body: { date: string; local_time: string; text?: string | null; repeat?: { weekdays: number[] } }): Promise<void> {
  const before = news;
  try {
    const answer = await ask('updateAlarm', { params: { alarm: alarm.alarm }, body: { base_rev: alarm.rev, ...body } });
    settle(answer.alarm, before);
    if (body.text !== undefined) set({ messages: { ...state.messages, [alarm.alarm]: body.text ?? '' } });
  } catch (error) {
    if (error instanceof Failure && error.alarm) put(error.alarm);
    throw error;
  }
}
export async function cancelAlarm(alarm: string): Promise<void> {
  const before = news;
  try {
    settle((await ask('cancelAlarm', { params: { alarm } })).alarm, before);
    set({ cancelled: [...state.cancelled, alarm] });
  } catch (error) {
    void refresh();
    throw error;
  }
}

const CARD_MS = 60_000;
/** Whether the phone gave a signal lately. It is a request for each friend, so it is not repeated at every step. */
export async function seeCard(person: string): Promise<void> {
  const known = state.cards[person];
  if (known && Date.now() < known.at + CARD_MS) return;
  set({ cards: { ...state.cards, [person]: { ready: known?.ready ?? false, now_left: known?.now_left ?? 0, at: known ? Date.now() : Infinity } } });
  try {
    set({ cards: { ...state.cards, [person]: { ...(await call('seeCard', { params: { person } })), at: Date.now() } } });
  } catch {
    const { [person]: _, ...others } = state.cards;
    set({ cards: others });
  }
}
export const forgetCard = (person: string): void => {
  const { [person]: _, ...others } = state.cards;
  set({ cards: others });
};

/** The same one while it is still good: each one spends one of the 5 that can be open. */
export async function openInvite(fresh = false): Promise<void> {
  if (!fresh && state.invite && now() < state.invite.link.expires_at) return;
  set({ invite: await ask('createInvite') });
}
export async function renewQr(): Promise<void> {
  const { invite } = state;
  if (!invite) return;
  const { qr } = await ask('renewInvite', { params: { invite: invite.invite } });
  if (state.invite?.invite === invite.invite) set({ invite: { ...state.invite, qr } });
}
export async function acceptInvite(secret: string): Promise<Link> {
  // Permissions are only given on the phone.
  const { link } = await ask('acceptInvite', { body: { secret, grant: null } });
  putLink(link);
  return link;
}
export async function confirmLink(person: string, match: number): Promise<void> {
  try {
    putLink((await ask('confirmLink', { params: { person }, body: { match, grant: null } })).link);
  } finally {
    void refresh();
  }
}
/** Only without a phone: with one, it is approved there (D63). */
export async function unblock(person: string): Promise<void> {
  await ask('unblockPerson', { params: { person } });
  await refresh();
}
/** `removeLink` or `blockPerson`: neither can be undone from here. */
export async function cutLink(name: 'removeLink' | 'blockPerson', person: string): Promise<void> {
  await ask(name, { params: { person } });
  setBook((book) => forget(book, person));
  await refresh();
}

function deviceLabel(): string {
  const agent = navigator.userAgent;
  const find = (names: [RegExp, string][], other: string) => names.find(([pattern]) => pattern.test(agent))?.[1] ?? other;
  const browser = find([[/Edg\//, 'Edge'], [/OPR\//, 'Opera'], [/SamsungBrowser/, 'Samsung Internet'], [/Firefox|FxiOS/, 'Firefox'], [/Chrome|CriOS/, 'Chrome'], [/Safari/, 'Safari']], 'Navegador');
  const system = find([[/iPhone/, 'iPhone'], [/iPad/, 'iPad'], [/Android/, 'Android'], [/Windows/, 'Windows'], [/Mac OS/, 'Mac'], [/Linux/, 'Linux']], 'otro sistema');
  return `${browser} en ${system}`;
}
export { deviceLabel };

export const nameOf = (s: Pick<State, 'snapshot' | 'book'>, person: string): string =>
  person === s.snapshot?.me.person ? T.common.me : (s.book.names[person] ?? s.snapshot?.links.find((l) => l.person === person)?.name ?? T.common.someone);
