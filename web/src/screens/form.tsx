import { useMemo, useRef, useState } from 'react';
import { LIMITS } from '@wake/contract';
import type { Outgoing, Terms } from '@wake/contract';
import { OWN_TERMS, canEdit, expect, wakeable } from '../logic/alarms.ts';
import type { Expectation } from '../logic/alarms.ts';
import { addDays, firstOf, list, localDate, localTime, nextDate, showDay, showTime, showWeekdays } from '../logic/time.ts';
import { usePrefs } from '../prefs.ts';
import { PATHS, go, useSearch } from '../router.ts';
import { editAlarm, nameOf, now, say, setAlarm, useStore, zone } from '../store.ts';
import { EXPECT, REASON, STATE, T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import type { IconName } from '../ui/icons.tsx';
import { Avatar, Avatars, Button, Card, Empty, Page, Problem, Section, Segments, useNow, useTask } from '../ui/parts.tsx';
import { TimeField } from '../ui/time-field.tsx';
import { useRange } from './alarms.tsx';
import { MessageField } from './wake.tsx';

type Day = 'today' | 'tomorrow' | 'other';
const LOOKS: Record<Expectation['kind'], { icon: IconName; tone: string }> = {
  rings: { icon: 'circle-check', tone: 'ok' }, outside: { icon: 'clock', tone: 'warn' }, asks: { icon: 'clock', tone: 'warn' }, repeats: { icon: 'clock', tone: 'warn' },
  no_permission: { icon: 'triangle-alert', tone: 'bad' }, day_full: { icon: 'triangle-alert', tone: 'bad' }, too_many: { icon: 'triangle-alert', tone: 'bad' }, too_close: { icon: 'triangle-alert', tone: 'bad' }, no_text: { icon: 'message-square', tone: 'plain' },
};

/** A round hour soon, which is better than the present minute. */
const initialTime = (): string => localTime(Math.ceil((now() + 30 * 60_000) / 1_800_000) * 1_800_000, zone());

/** For a new one, and for one that has not rung yet. */
export function AlarmForm({ editing, backTo }: { editing?: string; backTo: string }) {
  const alarm = useStore((s) => s.snapshot!.outgoing.find((a) => a.alarm === editing));
  const time = useNow();
  if (editing === undefined) return <Form backTo={backTo} />;
  if (!alarm || !canEdit(alarm, time)) return <Page level="detail" title={T.form.editTitle} backTo={backTo}><Empty icon="history" title={alarm ? T.track.recreate : T.track.gone} /></Page>;
  // Another version arrived: the form starts again from it.
  return <Form key={alarm.rev} alarm={alarm} backTo={PATHS.alarm(alarm.alarm)} />;
}

function Form({ alarm, backTo }: { alarm?: Outgoing; backTo: string }) {
  const state = useStore((s) => s);
  const snapshot = state.snapshot!;
  const { clock } = usePrefs();
  const range = useRange();
  const search = useSearch();
  const time = useNow();
  const task = useTask();
  const request = useRef<{ of: string; id: string } | null>(null);

  const { me } = snapshot;
  const friends = wakeable(snapshot.links);
  const people = useMemo(() => [...(me.ringer ? [me.person] : []), ...friends.map((l) => l.person)], [me.ringer, me.person, friends.length]);
  const termsOf = (person: string): Terms | null => (person === me.person ? OWN_TERMS : (snapshot.links.find((l) => l.person === person)?.they_allow ?? null));

  const [to, setTo] = useState<string[]>(() => {
    if (alarm) return [alarm.to];
    const asked = (new URLSearchParams(search).get('para') ?? '').split(',').filter((p) => people.includes(p));
    return asked.length > 0 ? asked : people.length === 1 ? people : [];
  });
  const [hour, setHour] = useState(alarm?.local_time ?? initialTime);
  // Until a day is chosen it is the next time the clock shows that hour.
  const today = localDate(time, zone());
  const [picked, setPicked] = useState<string | null>(alarm?.date ?? null);
  const [other, setOther] = useState(alarm?.date != null && alarm.date !== today && alarm.date !== addDays(today, 1));
  const [weekdays, setWeekdays] = useState<number[]>(alarm?.repeat?.weekdays ?? []);
  const kept = alarm ? state.messages[alarm.alarm] : undefined;
  const [text, setText] = useState(kept ?? '');
  /** The server does not give the text back: what is there can be kept, replaced or removed. */
  const [hidden, setHidden] = useState<'keep' | 'write' | 'remove'>(alarm?.has_text && kept === undefined ? 'keep' : 'write');
  /** What the server refused, and those who already have it. It is only about this same request: with any change it is not shown. */
  const [verdict, setVerdict] = useState<{ about: string; refused: { to: string; text: string }[]; placed: string[] } | null>(null);
  const [missing, setMissing] = useState(false);

  const automatic = nextDate(hour, time, zone());
  const chosen = picked ?? automatic;
  const date = weekdays.length > 0 ? firstOf(weekdays, chosen) : chosen;
  const day: Day = other ? 'other' : chosen === today ? 'today' : 'tomorrow';
  const message = hidden === 'write' ? text.trim() : '';
  const past = weekdays.length === 0 && (date < today || (date === today && hour <= localTime(time, zone())));
  const offline = state.net === 'offline';
  const only = [...new Set(to)];
  const names = only.map((p) => nameOf(state, p));
  const about = (people: readonly string[]) => JSON.stringify([hour, date, weekdays, people]);
  const { refused, placed } = verdict?.about === about(only) ? verdict : { refused: [], placed: [] };

  const toggle = (person: string) => { setMissing(false); setTo((t) => (t.includes(person) ? t.filter((p) => p !== person) : [...t, person])); };
  const repeats = alarm ? alarm.repeat !== null : null;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (only.length === 0) return setMissing(true);
    void task.run(async () => {
      const when = { date: chosen, local_time: hour };
      if (alarm) {
        const change = hidden === 'keep' ? undefined : hidden === 'remove' ? null : message || null;
        const same = change === undefined || (kept !== undefined && change === (kept || null));
        await editAlarm(alarm, { ...when, ...(!same && { text: change }), ...(alarm.repeat && { repeat: { weekdays } }) });
        say(T.form.saved);
        return go(backTo, { replace: true });
      }
      const body = { kind: 'at' as const, to: only, ...when, text: message || null, repeat: weekdays.length > 0 ? { weekdays } : null };
      const of = JSON.stringify(body);
      if (request.current?.of !== of) request.current = { of, id: crypto.randomUUID() };
      const answer = await setAlarm({ ...body, request_id: request.current.id });
      request.current = null;
      const failed = answer.results.filter((r) => !r.alarm).map((r) => ({ to: r.to, text: r.reason ? REASON[r.reason].at : STATE.unavailable }));
      const sent = answer.results.flatMap((r) => (r.alarm ? [r.alarm] : []));
      if (failed.length > 0) {
        const left = failed.map((f) => f.to);
        setTo(left);
        setVerdict({ about: about(left), refused: failed, placed: sent.map((a) => a.to) });
        return;
      }
      say(T.form.created);
      go(sent.length > 1 && answer.group ? PATHS.group(answer.group) : PATHS.alarm(sent[0]!.alarm), { replace: true });
    });
  };

  if (!alarm && people.length === 0) {
    return <Page level="detail" title={T.form.title} backTo={backTo}><Empty icon="users" title={T.form.nobody} action={<Button onClick={() => go(PATHS.friends)}>{T.friends.title}</Button>}>{T.friends.askPermission}</Empty></Page>;
  }
  const label = alarm ? T.form.saveEdit : only.length === 0 ? T.form.saveNone : only.length > 2 ? T.form.saveMany(only.length) : T.form.save(list(names.map((n, i) => (only[i] === me.person ? T.form.myself : n))));
  return (
    <form className="form" onSubmit={submit} noValidate>
      <Page level="detail" title={alarm ? T.form.editTitle : T.form.title} backTo={backTo} footer={<Button type="submit" busy={task.busy} disabled={offline}>{label}</Button>}>
        <TimeField value={hour} clock={clock} onChange={setHour} />
        {only.some((p) => p !== me.person) && <p className="note centered">{T.form.theirs}</p>}

        {!alarm && <Section title={T.form.who}>
          <div className="chips" role="group" aria-label={T.form.who}>
            {people.map((person) => {
              const name = nameOf(state, person);
              return <button key={person} type="button" className="chip" aria-pressed={to.includes(person)} onClick={() => toggle(person)}><Avatar id={person} name={name} size="small" />{name}</button>;
            })}
          </div>
          {state.book.groups.length > 0 && <div className="chips" role="group" aria-label={T.form.groups}>
            {state.book.groups.map((g) => {
              const members = g.people.filter((p) => people.includes(p));
              return members.length > 0 && <button key={g.id} type="button" className="chip chip-group" aria-pressed={members.every((p) => to.includes(p))}
                onClick={() => { setMissing(false); setTo((t) => (members.every((p) => t.includes(p)) ? t.filter((p) => !members.includes(p)) : [...new Set([...t, ...members])])); }}>
                <Avatars people={members.map((p) => ({ id: p, name: nameOf(state, p) }))} />{g.name}</button>;
            })}
          </div>}
          {missing && <Problem>{T.form.pick}</Problem>}
        </Section>}

        {repeats !== true && weekdays.length === 0 && <Section title={T.form.when} action={<span className="section-value">{showDay(date, today)}</span>}>
          <Segments label={T.form.when} value={day} options={[['today', T.form.today], ['tomorrow', T.form.tomorrow], ['other', T.form.other]]}
            onChange={(d) => { setOther(d === 'other'); setPicked(d === 'today' ? today : d === 'tomorrow' ? addDays(today, 1) : (picked ?? addDays(today, 2))); }} />
          {other && <label className="date"><span className="hidden">{T.form.date}</span><input type="date" value={chosen} min={addDays(today, -1)} max={addDays(today, LIMITS.daysAhead)} onChange={(e) => e.target.value && setPicked(e.target.value)} /></label>}
          {past && <p className="problem"><Icon name="clock" /><span>{T.form.past}</span></p>}
        </Section>}

        {repeats !== false && <Section title={T.form.repeat} action={<span className="section-value">{weekdays.length > 0 ? showWeekdays(weekdays) : T.form.once}</span>}>
          <div className="card days" role="group" aria-label={T.form.repeat}>
            {T.form.weekdays.map((name, i) => (
              <button key={name} type="button" aria-label={name} aria-pressed={weekdays.includes(i + 1)} onClick={() => setWeekdays((w) => (w.includes(i + 1) ? (alarm && w.length === 1 ? w : w.filter((d) => d !== i + 1)) : [...w, i + 1].sort()))}>{T.form.letters[i]}</button>
            ))}
          </div>
        </Section>}

        {hidden === 'write'
          ? <MessageField value={text} onChange={setText} />
          : <Card className="kept"><p>{hidden === 'keep' ? T.form.keepText : T.form.textRemoved}</p><div><Button look="quiet" size="small" onClick={() => setHidden('write')}>{T.form.changeText}</Button>{hidden === 'keep' && <Button look="quiet" size="small" onClick={() => setHidden('remove')}>{T.form.removeText}</Button>}</div></Card>}

        {only.length > 0 && <Section title={T.form.what}>
          <Problem>{refused.length === 0 ? null : placed.length > 0 ? T.form.partly(list(placed.map((p) => (p === me.person ? T.form.myself : nameOf(state, p))))) : T.form.none}</Problem>
          <ul className="card expectations" aria-live="polite">
            {only.map((person, i) => {
              const terms = termsOf(person);
              const mine = snapshot.outgoing.filter((a) => a.to === person && a.alarm !== alarm?.alarm);
              const answer = refused.find((r) => r.to === person);
              const found = expect(terms, { date, time: hour, weekdays, hasText: message !== '' }, mine);
              return (
                <li key={person}>
                  {only.length > 1 && <p className="row-title">{names[i]}</p>}
                  {answer ? <p className="tone-bad"><Icon name="triangle-alert" /><span>{answer.text}</span></p> : found.map((f) => (
                    <p key={f.kind} className={`tone-${LOOKS[f.kind].tone}`}><Icon name={LOOKS[f.kind].icon} /><span>{EXPECT[f.kind]({ range: terms ? range(terms) : '', time: 'time' in f ? showTime(f.time, clock) : '', limit: 'limit' in f ? (f.limit ?? 0) : 0 })}</span></p>
                  ))}
                </li>
              );
            })}
          </ul>
          {weekdays.length > 0 && <p className="note">{T.track.repeatNote}</p>}
        </Section>}
        {alarm && alarm.state === 'stored' && <p className="note">{T.form.editNote}</p>}
        {offline && <Problem>{T.offline.action}</Problem>}
        <Problem>{task.error}</Problem>
      </Page>
    </form>
  );
}
