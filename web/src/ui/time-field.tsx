import { useEffect, useRef, useState } from 'react';
import type { Clock } from '../logic/time.ts';
import { T } from '../texts.ts';
import { Segments } from './parts.tsx';

const two = (n: number): string => String(n).padStart(2, '0');
const DRAG_PX = 36;

/** A number that is written, moved with the arrows, dragged, or changed by touching the one above or below. */
function Wheel({ label, value, count, first = 0, leap = 1, onChange, onDone, inputRef }: { label: string; value: number; count: number; first?: number; leap?: number; onChange: (n: number) => void; onDone?: () => void; inputRef?: React.Ref<HTMLInputElement> }) {
  const [typed, setTyped] = useState<string | null>(null);
  const drag = useRef<{ y: number; moved: boolean } | null>(null);
  const wrap = (n: number) => ((((n - first) % count) + count) % count) + first;
  const jump = (sign: number, by = leap) => onChange(wrap(by === 1 ? value + sign : sign > 0 ? (Math.floor(value / by) + 1) * by : (Math.ceil(value / by) - 1) * by));
  const write = (text: string) => {
    const digits = text.replace(/\D/g, '').slice(-2);
    const n = Number(digits);
    const good = digits !== '' && n >= first && n < first + count;
    setTyped(digits);
    if (good) onChange(n);
    // Another digit would not fit: go on with the next field.
    if (good && (digits.length === 2 || n * 10 >= first + count)) { setTyped(null); onDone?.(); }
  };
  return (
    <div className="wheel"
      onPointerDown={(e) => { drag.current = { y: e.clientY, moved: false }; }}
      onPointerMove={(e) => {
        const from = drag.current;
        if (!from || Math.abs(e.clientY - from.y) < DRAG_PX) return;
        if (!from.moved) e.currentTarget.setPointerCapture(e.pointerId);
        jump(e.clientY < from.y ? 1 : -1);
        drag.current = { y: e.clientY, moved: true };
      }}
      onPointerUp={() => { drag.current = null; }} onPointerCancel={() => { drag.current = null; }}>
      <button type="button" tabIndex={-1} aria-hidden="true" onClick={() => jump(-1)}>{two(wrap(leap === 1 ? value - 1 : (Math.ceil(value / leap) - 1) * leap))}</button>
      <input ref={inputRef} role="spinbutton" aria-label={label} aria-valuenow={value} aria-valuemin={first} aria-valuemax={first + count - 1} aria-valuetext={two(value)} inputMode="numeric" autoComplete="off" value={typed ?? two(value)}
        onFocus={(e) => e.target.select()} onBlur={() => setTyped(null)} onChange={(e) => write(e.target.value)}
        onKeyDown={(e) => {
          const step = { ArrowUp: [1, 1], ArrowDown: [-1, 1], PageUp: [1, leap], PageDown: [-1, leap] }[e.key];
          if (!step) return;
          e.preventDefault();
          setTyped(null);
          jump(step[0]!, step[1]!);
        }} />
      <button type="button" tabIndex={-1} aria-hidden="true" onClick={() => jump(1)}>{two(wrap(leap === 1 ? value + 1 : (Math.floor(value / leap) + 1) * leap))}</button>
    </div>
  );
}

/** `value` is always of 24 hours. */
export function TimeField({ value, clock, onChange }: { value: string; clock: Clock; onChange: (time: string) => void }) {
  const [hour, minute] = [Number(value.slice(0, 2)), Number(value.slice(3, 5))];
  const minutes = useRef<HTMLInputElement>(null);
  const set = (h: number, m: number) => onChange(`${two(h)}:${two(m)}`);
  const late = hour >= 12;
  // Selecting the text of the next field after React has written it.
  const [next, setNext] = useState(0);
  useEffect(() => { if (next > 0) minutes.current?.focus(); }, [next]);
  const done = () => setNext((n) => n + 1);
  return (
    <div className="time-field">
      <div className="wheels" role="group" aria-label={T.form.hour}>
        {clock === 24
          ? <Wheel label={T.form.hour} value={hour} count={24} onChange={(h) => set(h, minute)} onDone={done} />
          : <Wheel label={T.form.hour} value={hour % 12 || 12} count={12} first={1} onChange={(h) => set((h % 12) + (late ? 12 : 0), minute)} onDone={done} />}
        <span className="colon" aria-hidden="true">:</span>
        <Wheel label={T.form.minute} value={minute} count={60} leap={5} onChange={(m) => set(hour, m)} inputRef={minutes} />
      </div>
      {clock === 12 && <Segments label={T.form.half} value={late ? 'pm' : 'am'} options={[['am', T.form.am], ['pm', T.form.pm]]} onChange={(half) => set((hour % 12) + (half === 'pm' ? 12 : 0), minute)} />}
    </div>
  );
}
