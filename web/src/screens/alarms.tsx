import { useContext, useEffect, useState } from 'react';
import type { Incoming as IncomingSchema, Link, Outgoing, Snapshot } from '@wake/contract';
import { canWake, probablyOutside, sectionsOf, wakeable, wakingNow } from '../logic/alarms.ts';
import type { Row as AlarmGroup } from '../logic/alarms.ts';
import { list, localDate, nextDay, showDay, showTime, showWeekdays, fromMinutes } from '../logic/time.ts';
import { usePrefs } from '../prefs.ts';
import { PATHS, go, newFor } from '../router.ts';
import { ask, nameOf, refresh, say, seeCard, useStore, zone } from '../store.ts';
import { T } from '../texts.ts';
import type { z } from 'zod';
import { Icon } from '../ui/icons.tsx';
import { Avatar, Avatars, Button, Confirm, Empty, Go, Page, Row, Rows, Section, Shown, StatePill, useNow, useWide } from '../ui/parts.tsx';
import { WakeDialog } from './wake.tsx';

/** Schedule of a friend, on the clock of their phone. */
export function useRange(): (o: { start_min: number; end_min: number }) => string {
  const { clock } = usePrefs();
  return ({ start_min, end_min }) => (start_min === 0 && end_min === 1440 ? T.ready.schedule('00:00', '24:00') : T.ready.schedule(showTime(fromMinutes(start_min), clock), showTime(fromMinutes(end_min), clock)));
}

/** «Listo, 05:00 a 22:00» */
const capital = (text: string): string => text[0]!.toUpperCase() + text.slice(1);
function Condition({ link }: { link: Link }) {
  const range = useRange();
  const card = useStore((s) => s.cards[link.person]);
  const time = useNow();
  const terms = link.they_allow;
  useEffect(() => { if (terms) void seeCard(link.person); }, [link.person, terms !== null]);
  if (!terms) return T.ready.none;
  if (canWake(terms) === 'ask') return T.ready.asks;
  if (!card || card.at === Infinity) return capital(range(terms));
  // Their phone is fine, but by the clock here it would refuse: green would promise too much (D67).
  const outside = probablyOutside(terms, time, zone());
  return <><span className={card.ready && !outside ? 'good' : 'doubt'}>{!card.ready ? T.ready.no : outside ? T.ready.outside : T.ready.yes}</span>{`, ${range(terms)}`}</>;
}

/** Whom I can wake up, with a single button each. */
export function WakeRows({ links, to }: { links: readonly Link[]; to?: (person: string) => string }) {
  const state = useStore((s) => s);
  const [asking, setAsking] = useState<string[] | null>(null);
  return (
    <>
      <Rows>
        {links.map((link) => {
          const name = nameOf(state, link.person);
          const going = wakingNow(state.snapshot!.outgoing, link.person);
          return (
            <Row key={link.person} lead={<Avatar id={link.person} name={name} />} title={name} sub={<Condition link={link} />} {...(to && { to: to(link.person) })}
              end={going ? <Go to={PATHS.alarm(going.alarm)} className="pill-link"><span className="hidden">{`${name}: `}</span><StatePill alarm={going} /></Go>
                : canWake(link.they_allow) === 'now' ? <Button look="soft" size="small" aria-label={T.wake.confirm(name)} onClick={() => setAsking([link.person])}>{T.alarms.wake}</Button>
                : canWake(link.they_allow) === 'ask' ? <Button look="quiet" size="small" aria-label={`${T.alarms.propose}: ${name}`} onClick={() => go(newFor([link.person]))}>{T.alarms.propose}</Button> : undefined} />
          );
        })}
      </Rows>
      {asking && <WakeDialog people={asking} onClose={() => setAsking(null)} />}
    </>
  );
}

/** The day, for the clock of whoever receives it: the calendar date is the same text for both. */
export function dayOf(a: Pick<Outgoing, 'date' | 'repeat'>, now: number): string {
  return a.repeat ? showWeekdays(a.repeat.weekdays) : a.date ? showDay(a.date, localDate(now, zone())) : '';
}

export function AlarmRows({ rows, replace = false }: { rows: readonly AlarmGroup[]; replace?: boolean }) {
  const state = useStore((s) => s);
  const { clock } = usePrefs();
  const time = useNow();
  return (
    <ul className="card rows">
      {rows.map(({ key, alarms, first, same, state: shown }) => {
        const names = alarms.map((a) => nameOf(state, a.to));
        const message = state.messages[first.alarm] ?? (first.has_text ? T.alarms.withText : null);
        const what = first.kind === 'now' ? T.activity.wokeNow : dayOf(first, time);
        return (
          <li key={key} className="row">
            <Go to={alarms.length > 1 ? PATHS.group(first.group!) : PATHS.alarm(first.alarm)} className="row-main alarm-row" replace={replace}>
              {first.kind === 'at' ? <span className="alarm-time">{showTime(first.local_time!, clock)}</span> : <Avatar id={first.to} name={names[0]!} />}
              <span className="row-text">
                <span className="row-title">{first.kind === 'at' && alarms.length > 1 && <Avatars people={alarms.map((a, i) => ({ id: a.to, name: names[i]! }))} />}{list(names)}</span>
                <span className="row-sub">{what}{message && `, ${message}`}</span>
              </span>
              <span className="alarm-state"><StatePill alarm={{ state: shown, repeat: first.repeat }} extra={same < alarms.length && T.alarms.of(same, alarms.length)} /></span>
            </Go>
          </li>
        );
      })}
    </ul>
  );
}

type Incoming = z.infer<typeof IncomingSchema>;

/** What others set for my phone, and my own ones that repeat, to skip a day. From here it can only be refused: accepting is allowing more. */
function Mine({ snapshot }: { snapshot: Snapshot }) {
  const state = useStore((s) => s);
  const { clock } = usePrefs();
  const time = useNow();
  const [refusing, setRefusing] = useState<Incoming | null>(null);
  const [skipping, setSkipping] = useState<{ alarm: string; date: string } | null>(null);
  const dayName = (date: string) => showDay(date, localDate(time, snapshot.me.zone)).toLowerCase();
  const items = snapshot.incoming.filter((i) => i.action !== 'remove' && i.kind === 'at' && (i.from !== snapshot.me.person || (i.repeat !== null && i.action === 'ring'))).sort((a, b) => a.at - b.at);
  if (items.length === 0) return null;
  return (
    <Section title={T.alarms.mine} {...(items.some((i) => i.action === 'ask') && { note: T.incoming.waiting })}>
      <Rows>
        {items.map((i) => {
          const own = i.from === snapshot.me.person;
          const next = i.repeat && i.action === 'ring' ? nextDay({ date: i.date!, local_time: i.local_time!, weekdays: i.repeat.weekdays }, time, snapshot.me.zone) : null;
          const skipped = next !== null && i.repeat!.skip === next;
          return (
            <Row key={i.alarm} lead={<span className="alarm-time">{showTime(i.local_time!, clock)}</span>} title={own ? T.incoming.own : T.incoming.from(nameOf(state, i.from))}
              sub={<>{dayOf({ date: i.date, repeat: i.repeat && { weekdays: i.repeat.weekdays, until: i.expires_at } }, time)}{skipped && `. ${T.incoming.skipped(dayName(next))}`}</>}
              end={<div className="pair">
                {next !== null && !skipped && <Button look="quiet" size="small" onClick={() => setSkipping({ alarm: i.alarm, date: next })}>{T.incoming.skip}</Button>}
                {!own && <Button look="quiet" size="small" onClick={() => setRefusing(i)}>{i.action === 'ask' ? T.incoming.decline : T.incoming.remove}</Button>}
              </div>} />
          );
        })}
      </Rows>
      {refusing && <Confirm title={T.incoming.ask} yes={T.incoming.decline} onClose={() => setRefusing(null)} onYes={async () => { await ask('declineAlarm', { params: { alarm: refusing.alarm } }); await refresh(); say(T.incoming.declined); }}><p>{refusing.repeat ? T.incoming.askRepeat : T.incoming.askBody}</p></Confirm>}
      {skipping && <Confirm title={T.incoming.skipAsk(dayName(skipping.date))} yes={T.incoming.skipYes} danger={false} onClose={() => setSkipping(null)} onYes={async () => { await ask('skipAlarm', { params: { alarm: skipping.alarm }, body: { date: skipping.date } }); await refresh(); }}><p>{T.incoming.skipBody}</p></Confirm>}
    </Section>
  );
}

export function Alarms() {
  const snapshot = useStore((s) => s.snapshot)!;
  const time = useNow();
  const { now: running, next } = sectionsOf(snapshot.outgoing, time);
  const friends = wakeable(snapshot.links);
  // Whoever is being woken up already has it in their row.
  const loose = running.filter((r) => r.alarms.length > 1 || r.first.kind === 'at' || !friends.some((l) => l.person === r.first.to));
  // The form is already open at the side.
  const panel = useWide('80em') && useContext(Shown) === PATHS.newAlarm;
  const none = snapshot.links.length === 0 && snapshot.outgoing.length === 0;
  return (
    <Page title={T.alarms.title} action={!none && !panel && <Go to={PATHS.newAlarm} className="button button-main button-small only-wide"><Icon name="plus" /><span>{T.nav.new}</span></Go>}>
      {none ? <NoFriends /> : <>
        {friends.length > 0 && <Section title={T.alarms.wakeNow}><WakeRows links={friends} /></Section>}
        {loose.length > 0 && <Section title={T.alarms.running}><AlarmRows rows={loose} /></Section>}
        {friends.length === 0 && next.length === 0 && loose.length === 0
          ? <Empty icon="users" title={T.form.nobody} action={<Button look="soft" onClick={() => go(PATHS.friends)}>{T.friends.title}</Button>}>{T.friends.askPermission}</Empty>
          : <Section title={T.alarms.scheduled} {...(next.some((r) => r.first.repeat) && { note: T.track.repeatNote })}>
            {next.length > 0 ? <AlarmRows rows={next} /> : <div className="card quiet-empty"><p>{T.alarms.empty}</p><Button look="soft" size="small" icon="plus" onClick={() => go(PATHS.newAlarm)}>{T.nav.new}</Button></div>}
          </Section>}
      </>}
      <Mine snapshot={snapshot} />
      {!snapshot.me.ringer && <p className="note foot">{T.common.onlyWeb}</p>}
    </Page>
  );
}

export const NoFriends = () => (
  <Empty icon="users" title={T.friends.empty} action={<><Button icon="user-plus" onClick={() => go(PATHS.invite)}>{T.friends.invite}</Button><Button look="quiet" icon="keyboard" onClick={() => go(PATHS.enter)}>{T.friends.haveCode}</Button></>}>{T.friends.emptyBody}</Empty>
);
