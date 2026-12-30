import { useEffect, useRef, useState } from 'react';
import { LIMITS } from '@wake/contract';
import type { Outgoing } from '@wake/contract';
import { asksToCall, canCancel, canEdit, canWake, isOver, probablyOutside, stepsOf, toneOf } from '../logic/alarms.ts';
import { cut, lengthOf } from '../logic/secret.ts';
import { list, localDate, localTime, showDay, showInstant, showSpan, showTime } from '../logic/time.ts';
import { usePrefs } from '../prefs.ts';
import { PATHS, go } from '../router.ts';
import { cancelAlarm, forgetCard, nameOf, now, say, seeCard, setAlarm, useStore, zone } from '../store.ts';
import { DETAIL, REASON, STATE, STEP, T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import { Avatar, Button, Card, Confirm, Dialog, Empty, Field, Note, Page, Problem, Row, Rows, stateText, useNow, useTask } from '../ui/parts.tsx';
import { dayOf, useRange } from './alarms.tsx';

/** Two different places have to be touched: the row and this button. Without a connection nothing is kept for later (D49). */
export function WakeDialog({ people, onClose }: { people: readonly string[]; onClose: () => void }) {
  const state = useStore((s) => s);
  const range = useRange();
  const [text, setText] = useState('');
  const [refused, setRefused] = useState<{ to: string; text: string }[]>([]);
  const task = useTask();
  /** The same request while its answer is not known: repeating it cannot ring twice. */
  const request = useRef<{ of: string; id: string } | null>(null);
  const links = state.snapshot!.links;
  const [able] = useState(() => people.filter((p) => canWake(links.find((l) => l.person === p)?.they_allow ?? null) === 'now'));
  const names = able.map((p) => nameOf(state, p));
  const [only] = able;
  const single = able.length === 1;
  const terms = links.find((l) => l.person === only)?.they_allow ?? null;
  const card = only ? state.cards[only] : undefined;
  const loaded = card !== undefined && card.at !== Infinity;
  const offline = state.net === 'offline';
  useEffect(() => { for (const p of able) void seeCard(p); }, [able]);

  const send = () => task.run(async () => {
    const message = text.trim() || null;
    const of = JSON.stringify([able, message]);
    if (request.current?.of !== of) request.current = { of, id: crypto.randomUUID() };
    const answer = await setAlarm({ kind: 'now', request_id: request.current.id, to: [...able], text: message });
    request.current = null;
    for (const p of able) forgetCard(p);
    const failed = answer.results.filter((r) => !r.alarm).map((r) => ({ to: r.to, text: r.reason ? REASON[r.reason].now : STATE.unavailable }));
    const sent = answer.results.flatMap((r) => (r.alarm ? [r.alarm] : []));
    if (sent.length === 0) return setRefused(failed);
    if (failed.length > 0) say(failed.map((f) => `${nameOf(state, f.to)}: ${f.text}`).join(' '));
    onClose();
    go(sent.length > 1 && answer.group ? PATHS.group(answer.group) : PATHS.alarm(sent[0]!.alarm));
  }, (failure) => (failure.code === 'network' ? T.wake.lost : null));

  const takesText = able.some((p) => links.find((l) => l.person === p)?.they_allow?.allow_text);
  return (
    <Dialog title={T.wake.title(list(names))} onClose={onClose} actions={<>
      <Button look="quiet" onClick={onClose}>{T.common.cancel}</Button>
      <Button icon="zap" busy={task.busy} disabled={offline || refused.length > 0} onClick={() => void send()}>{single ? T.alarms.wake : T.wake.confirmMany(able.length)}</Button>
    </>}>
      <p>{single ? T.wake.body : T.wake.bodyMany}</p>
      {single && terms && loaded && <ul className="facts">
        <li><Icon name="repeat" />{T.wake.left(card.now_left)}</li>
        {!card.ready && <li className="doubt"><Icon name="triangle-alert" />{T.wake.notReady}</li>}
        {probablyOutside(terms, now(), zone()) && <li className="doubt"><Icon name="clock" />{T.wake.maybeOutside(range(terms))}</li>}
      </ul>}
      {people.length > able.length && <Note>{T.group.skipped(list(people.filter((p) => !able.includes(p)).map((p) => nameOf(state, p))))}</Note>}
      {takesText && <MessageField value={text} onChange={setText} />}
      {offline && <Problem>{T.offline.wake}</Problem>}
      {refused.length > 0 && <Problem>{refused.map((r) => (single ? r.text : `${nameOf(state, r.to)}: ${r.text}`)).join(' ')}</Problem>}
      <Problem>{!offline || task.error === T.wake.lost ? task.error : null}</Problem>
    </Dialog>
  );
}

export function MessageField({ value, onChange }: { value: string; onChange: (text: string) => void }) {
  const left = LIMITS.textChars - lengthOf(value);
  return (
    <Field label={`${T.wake.message} (${T.common.optional})`} help={<>{T.wake.messageHelp}{left <= 40 && ` ${T.form.left(left)}.`}</>}>
      {(ids) => <textarea {...ids} rows={2} value={value} placeholder={T.form.placeholder} onChange={(e) => onChange(cut(e.target.value, LIMITS.textChars))} />}
    </Field>
  );
}

/** A phone has its own contacts at hand. */
const onPhone = (): boolean => matchMedia('(pointer: coarse)').matches && Math.min(screen.width, screen.height) < 600;

function detailOf(a: Outgoing, lateUntil: string): string | undefined {
  if (a.state === 'late') return DETAIL.late(lateUntil);
  const kind: Partial<Record<Outgoing['state'], string>> = DETAIL[a.repeat ? 'repeat' : a.kind];
  return kind[a.state] ?? DETAIL.any[a.state];
}

function Steps({ alarm }: { alarm: Outgoing }) {
  const steps = stepsOf(alarm.state);
  if (!steps || alarm.repeat) return null;
  return (
    <ol className="card steps" aria-label={T.track.steps}>
      {steps.map(({ name, status }) => (
        <li key={name} className={`step step-${status}`} aria-current={status === 'current' ? 'step' : undefined}>
          {name === 'sent' && status === 'current' ? STATE.sent : STEP[name]}
        </li>
      ))}
    </ol>
  );
}

/** One alarm, followed live. */
export function Tracking({ id, backTo }: { id: string; backTo: string }) {
  const state = useStore((s) => s);
  const { clock } = usePrefs();
  const time = useNow();
  const [cancelling, setCancelling] = useState(false);
  const [waking, setWaking] = useState(false);
  const alarm = state.snapshot!.outgoing.find((a) => a.alarm === id);
  if (!alarm) return <Page level="detail" title={T.nav.alarms} backTo={backTo}><Empty icon="history" title={T.track.gone}>{T.track.goneBody}</Empty></Page>;

  const name = nameOf(state, alarm.to);
  const link = state.snapshot!.links.find((l) => l.person === alarm.to);
  const terms = link?.they_allow ?? null;
  const tone = toneOf(alarm.state);
  const message = state.messages[alarm.alarm];
  const possible = canCancel(alarm, time);
  const asked = possible && state.cancelled.includes(alarm.alarm);
  const stop = possible && !asked;
  const again = alarm.kind === 'now' && isOver(alarm, time) && alarm.state !== 'awake' && canWake(terms) === 'now' && state.net !== 'offline';
  const edit = canEdit(alarm, time);
  const future = alarm.kind === 'at' && time < alarm.at;
  const here = localTime(alarm.at, zone());
  return (
    <Page level="detail" title={alarm.kind === 'now' ? T.track.title(name) : T.track.titleAt(name)} backTo={backTo} footer={(stop || again || edit) && <>
      {stop && <Button look="quiet" onClick={() => setCancelling(true)}>{T.track.cancel}</Button>}
      {edit && <Button look="soft" icon="pencil" onClick={() => go(PATHS.edit(alarm.alarm))}>{T.common.edit}</Button>}
      {again && <Button icon="zap" onClick={() => setWaking(true)}>{T.track.again}</Button>}
    </>}>
      <div className={`status tone-${tone}`}>
        <span className={`halo ${alarm.state === 'ringing' ? 'halo-ringing' : ''}`}><Avatar id={alarm.to} name={name} size="huge" /></span>
        <div aria-live="polite" aria-atomic="true">
          <p className="status-text">{stateText(alarm.state, alarm.repeat !== null)}</p>
          <p className="status-detail">{detailOf(alarm, showInstant(alarm.at + LIMITS.startWindowMs, zone(), clock))}</p>
        </div>
      </div>
      {asked && <Note icon="clock" tone="warn">{T.track.cancelSent}</Note>}
      {asksToCall(alarm.state) && <Note icon="phone" tone="bad">{onPhone() ? T.track.number.phone : T.track.number.computer}</Note>}
      {alarm.kind === 'at' && <Card className="when">
        <span className="when-time">{showTime(alarm.local_time!, clock)}</span>
        <div>
          <p className="row-title">{dayOf(alarm, time)}</p>
          <p className="row-sub">{here !== alarm.local_time ? `${T.track.theirTime}. ${T.track.yourTime(showTime(here, clock))}` : future && !alarm.repeat ? T.track.in(showSpan(alarm.at - time)) : T.track.theirTime}</p>
          {alarm.repeat && <p className="row-sub">{T.track.repeatEnds(showDay(localDate(alarm.repeat.until, zone()), localDate(time, zone())))}</p>}
        </div>
      </Card>}
      {alarm.repeat && <p className="note">{T.track.repeatNote}</p>}
      {(alarm.kind === 'now' || !future) && <Steps alarm={alarm} />}
      {(message || alarm.has_text) && <Rows><Row lead={<Icon name="message-square" className="faint" />} title={message ? `«${message}»` : T.track.messageKept} sub={message ? T.track.message : T.track.messageKeptBody} /></Rows>}
      {alarm.repeat && !edit && stop && <p className="note">{T.track.recreate}</p>}
      {cancelling && <Confirm title={T.track.cancelAsk} yes={T.track.cancelYes} onClose={() => setCancelling(false)} onYes={() => cancelAlarm(alarm.alarm)}><p>{T.track.cancelBody}</p></Confirm>}
      {waking && <WakeDialog people={[alarm.to]} onClose={() => setWaking(false)} />}
    </Page>
  );
}

/** The same alarm for several: each one goes its own way (D19). */
export function GroupTracking({ id, backTo }: { id: string; backTo: string }) {
  const state = useStore((s) => s);
  const { clock } = usePrefs();
  const time = useNow();
  const [cancelling, setCancelling] = useState(false);
  const alarms = state.snapshot!.outgoing.filter((a) => a.group === id);
  const [first] = alarms;
  if (!first) return <Page level="detail" title={T.nav.alarms} backTo={backTo}><Empty icon="history" title={T.track.gone}>{T.track.goneBody}</Empty></Page>;
  const stoppable = alarms.filter((a) => canCancel(a, time) && !state.cancelled.includes(a.alarm));
  const same = alarms.every((a) => a.local_time === first.local_time && a.date === first.date);
  return (
    <Page level="detail" title={first.kind === 'now' ? T.track.title(T.track.group(alarms.length)) : T.track.titleAt(T.track.group(alarms.length))} backTo={backTo}
      footer={stoppable.length > 1 && <Button look="quiet" onClick={() => setCancelling(true)}>{T.track.cancelAll}</Button>}>
      {first.kind === 'at' && same && <Card className="when"><span className="when-time">{showTime(first.local_time!, clock)}</span><div><p className="row-title">{dayOf(first, time)}</p><p className="row-sub">{T.track.theirTime}</p></div></Card>}
      <div aria-live="polite">
        <Rows>
          {alarms.map((a) => {
            const name = nameOf(state, a.to);
            return <Row key={a.alarm} to={PATHS.alarm(a.alarm)} lead={<Avatar id={a.to} name={name} />} title={same ? name : `${name}, ${showTime(a.local_time!, clock)}`} sub={<span className={`state-line tone-${toneOf(a.state)}`}>{stateText(a.state, a.repeat !== null)}</span>} />;
          })}
        </Rows>
      </div>
      {first.repeat && <p className="note">{T.track.repeatNote}</p>}
      {alarms.some((a) => asksToCall(a.state)) && <Note icon="phone" tone="bad">{onPhone() ? T.track.number.phone : T.track.number.computer}</Note>}
      {cancelling && <Confirm title={T.track.cancelAskMany} yes={T.track.cancelYes} onClose={() => setCancelling(false)} onYes={async () => { for (const a of stoppable) await cancelAlarm(a.alarm); }}><p>{T.track.cancelBody}</p></Confirm>}
    </Page>
  );
}
