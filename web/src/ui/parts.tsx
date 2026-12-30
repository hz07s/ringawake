import { createContext, useCallback, useContext, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { encode } from 'uqr';
import type { AlarmState, Outgoing, Snapshot } from '@wake/contract';
import { failureOf } from '../api.ts';
import type { Failure } from '../api.ts';
import { toneOf } from '../logic/alarms.ts';
import type { Tone } from '../logic/alarms.ts';
import { colorOf, share } from '../logic/colors.ts';
import { back, go, usePath } from '../router.ts';
import { showWhen } from '../logic/time.ts';
import { getPrefs } from '../prefs.ts';
import { now, say, unsay, useStore, zone } from '../store.ts';
import { ERROR, REPEAT_STORED, STATE, T } from '../texts.ts';
import { Icon } from './icons.tsx';
import type { IconName } from './icons.tsx';

const cx = (...names: (string | false | null | undefined)[]): string => names.filter(Boolean).join(' ');

// ---------- Buttons ----------

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  look?: 'main' | 'soft' | 'quiet' | 'danger' | 'danger-main' | 'text';
  size?: 'large' | 'small';
  icon?: IconName;
  busy?: boolean;
}
export function Button({ look = 'main', size = 'large', icon, busy = false, className, children, disabled, onClick, ...rest }: ButtonProps) {
  return (
    // While it works it keeps the focus and ignores the clicks: `disabled` would take the focus away.
    <button type="button" className={cx('button', `button-${look}`, size === 'small' && 'button-small', className)} aria-disabled={busy || disabled || undefined} aria-busy={busy || undefined}
      onClick={(e) => { if (busy || disabled) e.preventDefault(); else onClick?.(e); }} {...rest}>
      {busy ? <Icon name="loader-circle" className="spin" /> : icon && <Icon name={icon} />}
      <span>{children}</span>
    </button>
  );
}

export const IconButton = ({ icon, label, className, ...rest }: { icon: IconName; label: string } & ButtonHTMLAttributes<HTMLButtonElement>) => (
  <button type="button" className={cx('icon-button', className)} aria-label={label} title={label} {...rest}><Icon name={icon} /></button>
);

/** Address of what the panel shows, also when nobody has chosen it. */
export const Shown = createContext<string | null>(null);

/** A real link, so it can be opened in another tab, without loading the page again. */
export function Go({ to, className, children, replace = false, state, ...rest }: { to: string; className?: string; children: ReactNode; replace?: boolean; state?: Record<string, unknown>; 'aria-current'?: 'page' | undefined; 'aria-label'?: string }) {
  const shown = useContext(Shown) === to;
  return (
    <a href={to} className={className} {...(shown && className?.startsWith('row-main') && { 'aria-current': 'true' as const })} {...rest} onClick={(e) => {
      if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || e.button !== 0) return;
      e.preventDefault();
      go(to, { replace, ...(state && { state }) });
    }}>{children}</a>
  );
}

// ---------- Work in progress ----------

const LONG_S = 3600;
export const explain = ({ code, seconds }: Failure): string => ERROR[code](seconds === null ? 'en un momento' : showWhen(seconds, now(), zone(), getPrefs().clock), (seconds ?? 0) >= LONG_S);

/** Something that is asked to the server. The error stays next to what caused it. */
export function useTask() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const alive = useRef(true);
  useEffect(() => { alive.current = true; return () => { alive.current = false; }; }, []);
  const run = useCallback(async (work: () => Promise<unknown>, special?: (failure: Failure) => string | null): Promise<boolean> => {
    setBusy(true);
    setError(null);
    try {
      await work();
      return true;
    } catch (thrown) {
      const failure = failureOf(thrown);
      const text = special?.(failure) ?? explain(failure);
      if (alive.current) setError(text);
      else say(text);
      return false;
    } finally {
      if (alive.current) setBusy(false);
    }
  }, []);
  return { busy, error, run, setError };
}
export const Problem = ({ children }: { children: ReactNode }) => <div role="alert" className="problem-slot">{children ? <p className="problem"><Icon name="triangle-alert" /><span>{children}</span></p> : null}</div>;

/** The present, refreshed from time to time, for what is shown and changes by itself. */
export function useNow(everyMs = 15_000): number {
  const [time, setTime] = useState(now);
  useEffect(() => {
    const timer = setInterval(() => setTime(now()), everyMs);
    return () => clearInterval(timer);
  }, [everyMs]);
  return Math.max(time, 0);
}

/** `64em`: there is a side panel. `80em`: there is also room to keep it always open. */
export function useWide(from: '64em' | '80em' = '64em'): boolean {
  const query = `(min-width: ${from})`;
  const [wide, setWide] = useState(() => matchMedia(query).matches);
  useEffect(() => {
    const media = matchMedia(query);
    const change = () => setWide(media.matches);
    media.addEventListener('change', change);
    return () => media.removeEventListener('change', change);
  }, []);
  return wide;
}

// ---------- Page ----------

/** `level`: `list` fills the main column; `detail` is the side panel of a wide screen and a whole page on a phone. */
export function Page({ title, level = 'list', backTo, action, children, footer }: { title: string; level?: 'list' | 'detail'; backTo?: string; action?: ReactNode; children: ReactNode; footer?: ReactNode }) {
  const wide = useWide();
  const path = usePath();
  const shown = useContext(Shown);
  const Heading = level === 'list' ? 'h1' : wide ? 'h2' : 'h1';
  // What is open by itself has nothing to close.
  const closes = !(level === 'detail' && wide && shown !== path);
  return (
    <>
      <div className={cx('top', level === 'detail' && 'top-detail', !closes && 'top-still')}>
        {backTo !== undefined && closes && <IconButton icon={wide && level === 'detail' ? 'x' : 'chevron-left'} label={wide && level === 'detail' ? T.common.close : T.common.back} onClick={() => (wide && level === 'detail' ? go(backTo) : back(backTo))} />}
        <Heading tabIndex={-1} data-title>{title}</Heading>
        {action}
      </div>
      <div className="body">{children}</div>
      {footer && <div className="actions">{footer}</div>}
    </>
  );
}

export const Section = ({ title, action, children, note }: { title: string; action?: ReactNode; children: ReactNode; note?: string }) => {
  const id = useId();
  return (
    <section aria-labelledby={id} className="section">
      <div className="section-head"><h2 id={id}>{title}</h2>{action}</div>
      {children}
      {note && <p className="note">{note}</p>}
    </section>
  );
};

export const Card = ({ children, className }: { children: ReactNode; className?: string }) => <div className={cx('card', className)}>{children}</div>;
export const Rows = ({ children, label }: { children: ReactNode; label?: string }) => <ul className="card rows" aria-label={label}>{children}</ul>;

interface RowProps { lead?: ReactNode; title: ReactNode; sub?: ReactNode; end?: ReactNode; to?: string; onClick?: () => void; replace?: boolean }
/** With `to` or `onClick` the text is the button, and `end` stays apart: a button is never inside another. */
export function Row({ lead, title, sub, end, to, onClick, replace }: RowProps) {
  const inside = <>{lead}<span className="row-text"><span className="row-title">{title}</span>{sub && <span className="row-sub">{sub}</span>}</span>{(to || onClick) && !end && <Icon name="chevron-right" className="faint" />}</>;
  return (
    <li className="row">
      {to ? <Go to={to} className="row-main" replace={replace ?? false}>{inside}</Go> : onClick ? <button type="button" className="row-main" onClick={onClick}>{inside}</button> : <div className="row-main">{inside}</div>}
      {end && <div className="row-end">{end}</div>}
    </li>
  );
}

export const Empty = ({ icon, title, children, action }: { icon: IconName; title: string; children?: ReactNode; action?: ReactNode }) => (
  <div className="empty"><span className="empty-icon"><Icon name={icon} /></span><h2>{title}</h2>{children && <p>{children}</p>}{action && <div className="empty-actions">{action}</div>}</div>
);

export const Note = ({ icon = 'info', tone = 'plain', title, children }: { icon?: IconName; tone?: Tone; title?: string; children: ReactNode }) => (
  <div className={`callout tone-${tone}`}><Icon name={icon} /><div>{title && <p className="callout-title">{title}</p>}<p>{children}</p></div></div>
);

// ---------- People and states ----------

/** Friends in the order in which they came, then me, then whoever is blocked: the last ones are the first to repeat a color. */
let shared: { from: Snapshot | null; colors: Map<string, number> } = { from: null, colors: new Map() };
function colorsOf(snapshot: Snapshot | null): Map<string, number> {
  if (snapshot !== shared.from) {
    const friends = (snapshot?.links ?? []).toSorted((a, b) => a.since - b.since || (a.person < b.person ? -1 : 1));
    shared = { from: snapshot, colors: share(snapshot ? [...friends.map((l) => l.person), snapshot.me.person, ...snapshot.blocked.map((b) => b.person)] : []) };
  }
  return shared.colors;
}
export const Avatar = ({ id, name, size = 'normal' }: { id: string; name: string; size?: 'tiny' | 'small' | 'normal' | 'huge' }) => {
  const color = useStore((s) => colorOf(colorsOf(s.snapshot), id));
  return <span className={`avatar avatar-${size} person-${color}`} aria-hidden="true">{([...name.trim()][0] ?? '?').toUpperCase()}</span>;
};
export const Avatars = ({ people }: { people: { id: string; name: string }[] }) => (
  <span className="avatars" aria-hidden="true">{people.slice(0, 3).map((p) => <Avatar key={p.id} {...p} size="tiny" />)}{people.length > 3 && <span className="avatar avatar-tiny avatar-more">+{people.length - 3}</span>}</span>
);

export const Pill = ({ tone = 'plain', children }: { tone?: Tone; children: ReactNode }) => <span className={`pill tone-${tone}`}>{children}</span>;
export const stateText = (state: AlarmState, repeats: boolean): string => (repeats && state === 'stored' ? REPEAT_STORED : STATE[state]);
export const StatePill = ({ alarm, extra }: { alarm: Pick<Outgoing, 'state' | 'repeat'>; extra?: string | false }) => (
  <Pill tone={toneOf(alarm.state)}>{stateText(alarm.state, alarm.repeat !== null)}{extra ? ` (${extra})` : ''}</Pill>
);

// ---------- Choosing ----------

export function Segments<V extends string | number>({ label, value, options, onChange }: { label: string; value: V; options: readonly (readonly [V, string])[]; onChange: (value: V) => void }) {
  const name = useId();
  return (
    <fieldset className="segments"><legend className="hidden">{label}</legend>
      {options.map(([option, text]) => (
        <label key={option}><input type="radio" name={name} checked={option === value} onChange={() => onChange(option)} /><span>{text}</span></label>
      ))}
    </fieldset>
  );
}

export function Field({ label, help, error, children }: { label: string; help?: ReactNode; error?: string | null; children: (ids: { id: string; 'aria-describedby': string | undefined; 'aria-invalid': true | undefined }) => ReactNode }) {
  const id = useId();
  const about = [help && `${id}-help`, error && `${id}-error`].filter(Boolean).join(' ') || undefined;
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {children({ id, 'aria-describedby': about, 'aria-invalid': error ? true : undefined })}
      {help && <p className="help" id={`${id}-help`}>{help}</p>}
      {error && <p className="field-error" id={`${id}-error`} role="alert">{error}</p>}
    </div>
  );
}

// ---------- On top of the page ----------

/** The one of the browser: it keeps the focus inside, closes with Escape and gives the focus back. */
export function Dialog({ title, onClose, children, actions }: { title: string; onClose: () => void; children?: ReactNode; actions: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  // Before it goes out of the page: afterwards the browser no longer gives the focus back.
  useLayoutEffect(() => {
    const dialog = ref.current!;
    dialog.showModal();
    return () => dialog.close();
  }, []);
  return (
    <dialog ref={ref} aria-labelledby={id} onCancel={(e) => { e.preventDefault(); onClose(); }} onPointerDown={(e) => { if (e.target === ref.current) onClose(); }}>
      <div className="dialog">
        <h2 id={id} tabIndex={-1}>{title}</h2>
        {children}
        <div className="dialog-actions">{actions}</div>
      </div>
    </dialog>
  );
}

/** For what cannot be undone from here. */
export function Confirm({ title, children, yes, danger = true, onYes, onClose }: { title: string; children?: ReactNode; yes: string; danger?: boolean; onYes: () => Promise<unknown>; onClose: () => void }) {
  const task = useTask();
  return (
    <Dialog title={title} onClose={onClose} actions={<>
      <Button look="quiet" onClick={onClose}>{T.track.keep}</Button>
      <Button look={danger ? 'danger-main' : 'main'} busy={task.busy} onClick={() => void task.run(onYes).then((ok) => ok && onClose())}>{yes}</Button>
    </>}>
      {children}
      <Problem>{task.error}</Problem>
    </Dialog>
  );
}

export function Toast() {
  const toast = useStore((s) => s.toast);
  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => unsay(toast.id), 5000);
    return () => clearTimeout(timer);
  }, [toast]);
  return <div className="toast-slot" role="status">{toast && <p className="toast" key={toast.id}>{toast.text}</p>}</div>;
}

export async function copy(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
    say(T.common.copied);
  } catch {
    say(T.common.noCopy);
  }
}

/** Always dark on white, also in the dark theme: many readers do not understand the opposite. */
export function Qr({ text, label }: { text: string; label: string }) {
  const { data, size } = encode(text, { ecc: 'M', border: 2 });
  const path = data.flatMap((row, y) => row.map((on, x) => (on ? `M${x} ${y}h1v1h-1z` : ''))).join('');
  return <svg className="qr" role="img" aria-label={label} viewBox={`0 0 ${size} ${size}`} shapeRendering="crispEdges"><path d={path} /></svg>;
}
