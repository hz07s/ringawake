import { useEffect, useState } from 'react';
import { LIMITS } from '@wake/contract';
import type { Link } from '@wake/contract';
import { canWake, probablyOutside, sectionsOf, wakeable } from '../logic/alarms.ts';
import { removeGroup, rename, saveGroup } from '../logic/book.ts';
import { cut } from '../logic/secret.ts';
import { localDate, showDay, showInstant, untilMorning } from '../logic/time.ts';
import { usePrefs } from '../prefs.ts';
import { PATHS, go, newFor } from '../router.ts';
import { ask, cutLink, nameOf, now, refresh, say, seeCard, setBook, useStore, zone } from '../store.ts';
import { T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import type { IconName } from '../ui/icons.tsx';
import { Avatar, Avatars, Button, Confirm, Dialog, Empty, Field, Go, Page, Pill, Problem, Row, Rows, Section, useNow, useTask } from '../ui/parts.tsx';
import { AlarmRows, NoFriends, WakeRows, useRange } from './alarms.tsx';
import { WakeDialog } from './wake.tsx';

/** Until a day and an hour that the person understands. */
function useMoment(): (instant: number) => string {
  const { clock } = usePrefs();
  return (instant) => `${showDay(localDate(instant, zone()), localDate(now(), zone())).toLowerCase()} a las ${showInstant(instant, zone(), clock)}`;
}

export function Friends() {
  const state = useStore((s) => s);
  const moment = useMoment();
  const snapshot = state.snapshot!;
  const [pausing, setPausing] = useState(false);
  const task = useTask();
  const { links, me } = snapshot;
  const active = links.filter((l) => l.state === 'active');
  const can = wakeable(links);
  const cannot = active.filter((l) => !l.they_allow);
  const pending = links.filter((l) => l.state !== 'active');
  const they = me.ringer ? active.filter((l) => l.i_allow) : [];
  const none = links.length === 0 && snapshot.invites.length === 0;
  const { groups } = state.book;
  return (
    <Page title={T.friends.title} action={!none && <Go to={PATHS.invite} className="button button-soft button-small"><Icon name="user-plus" /><span>{T.friends.link}</span></Go>}>
      {none && <NoFriends />}
      {pending.length > 0 && <Section title={T.friends.pending}><Rows>
        {pending.map((l) => <Row key={l.person} to={PATHS.confirm(l.person)} lead={<Avatar id={l.person} name={l.name} />} title={l.name} sub={l.state === 'confirm_here' ? T.friends.chooseNumber : T.friends.tellNumber(l.match ?? 0)} />)}
      </Rows></Section>}
      {can.length > 0 && <Section title={T.friends.can}><WakeRows links={can} to={PATHS.friend} /></Section>}
      {cannot.length > 0 && <Section title={T.friends.cannot} note={T.friends.askPermission}><Rows>
        {cannot.map((l) => { const name = nameOf(state, l.person); return <Row key={l.person} to={PATHS.friend(l.person)} lead={<Avatar id={l.person} name={name} />} title={name} sub={T.ready.none} />; })}
      </Rows></Section>}
      {can.length > 0 && <Section title={T.friends.groups} action={<Go to={PATHS.newGroup} className="section-link">{T.friends.newGroup}</Go>}>
        {groups.length > 0 ? <Rows>{groups.map((g) => <Row key={g.id} to={PATHS.editGroup(g.id)} lead={<Avatars people={g.people.map((p) => ({ id: p, name: nameOf(state, p) }))} />} title={g.name} sub={T.group.count(g.people.length)} />)}</Rows>
          : <p className="note">{T.group.help}</p>}
      </Section>}
      {they.length > 0 && <Section title={T.friends.they} action={me.paused ? <Pill tone="warn">{me.paused.until ? T.friends.pausedUntil(moment(me.paused.until)) : T.friends.paused}</Pill> : <button type="button" className="section-link" onClick={() => setPausing(true)}>{T.friends.pauseAll}</button>}><Rows>
        {they.map((l) => { const name = nameOf(state, l.person); return <Row key={l.person} to={PATHS.friend(l.person)} lead={<Avatar id={l.person} name={name} />} title={name} sub={<GrantLine link={l} />} />; })}
      </Rows></Section>}
      {snapshot.invites.length > 0 && <Section title={T.friends.invites}><Rows>
        {snapshot.invites.map((i) => (
          <Row key={i.invite} lead={<Icon name="link" className="faint" />} title={T.friends.until(moment(i.expires_at))}
            {...(state.invite?.invite === i.invite && { to: PATHS.invite })}
            end={<Button look="quiet" size="small" busy={task.busy} onClick={() => void task.run(async () => { await ask('cancelInvite', { params: { invite: i.invite } }); await refresh(); })}>{T.friends.cancelInvite}</Button>} />
        ))}
      </Rows><Problem>{task.error}</Problem></Section>}
      {pausing && <Confirm title={T.settings.pauseAllAsk} yes={T.friend.pause} danger={false} onClose={() => setPausing(false)} onYes={async () => { await ask('pauseAll', { body: { until: null } }); await refresh(); }}><p>{T.settings.pauseAllBody}</p></Confirm>}
    </Page>
  );
}

function GrantLine({ link }: { link: Link }) {
  const range = useRange();
  const moment = useMoment();
  const grant = link.i_allow!;
  if (grant.suspended) return T.friends.suspended;
  if (grant.paused) return grant.paused.until ? T.friends.pausedUntil(moment(grant.paused.until)) : T.friends.paused;
  return `${range(grant.settings)}${grant.settings.lasts === 'idle_90d' ? '' : `. ${T.friends.expires(moment(grant.expires_at))}`}`;
}

const Fact = ({ icon, title, value, sub }: { icon: IconName; title: string; value: React.ReactNode; sub?: string }) => (
  <li className="row"><div className="row-main"><Icon name={icon} className="faint" /><span className="row-text"><span className="row-title">{title}</span>{sub && <span className="row-sub">{sub}</span>}</span></div><div className="row-end row-value">{value}</div></li>
);

export function Friend({ person, backTo }: { person: string; backTo: string }) {
  const state = useStore((s) => s);
  const range = useRange();
  const moment = useMoment();
  const time = useNow();
  const snapshot = state.snapshot!;
  const link = snapshot.links.find((l) => l.person === person);
  const card = state.cards[person];
  const [open, setOpen] = useState<null | 'name' | 'wake' | 'remove' | 'block' | 'pause' | 'revoke'>(null);
  const terms = link?.they_allow ?? null;
  useEffect(() => { if (terms) void seeCard(person); }, [person, terms !== null]);
  if (!link || link.state !== 'active') return <Page level="detail" title={T.friends.title} backTo={backTo}><Empty icon="users" title={T.friends.gone} /></Page>;

  const name = nameOf(state, person);
  const close = () => setOpen(null);
  const { next, now: running } = sectionsOf(snapshot.outgoing.filter((a) => a.to === person), time);
  const can = canWake(terms);
  // Only matters for waking now; whoever accepts each alarm has no such limit (D67).
  const outside = terms !== null && can === 'now' && probablyOutside(terms, time, zone());
  const tomorrow = untilMorning(time, snapshot.me.zone);
  const pause = (until: number | null) => async () => { await ask('pausePerson', { params: { person }, body: { until } }); await refresh(); };
  const sever = (how: 'removeLink' | 'blockPerson') => async () => { await cutLink(how, person); go(PATHS.friends, { replace: true }); };
  return (
    <Page level="detail" title={name} backTo={backTo} action={<IconAction label={T.friend.rename} onClick={() => setOpen('name')} />}
      footer={terms && <><Button look="quiet" onClick={() => go(newFor([person]))}>{T.friend.newAlarm}</Button>{can === 'now' && <Button icon="zap" onClick={() => setOpen('wake')}>{T.alarms.wake}</Button>}</>}>
      <div className="person"><Avatar id={person} name={name} size="huge" />
        {!terms && <><p className="person-title">{T.friend.none}</p><p>{T.friend.noneBody}</p></>}
        {terms ? card && card.at !== Infinity && <Pill tone={card.ready && !outside ? 'ok' : 'warn'}>{!card.ready ? T.ready.no : outside ? T.ready.outside : T.ready.yes}</Pill> : null}
      </div>
      {terms ? <Section title={T.friend.terms}><ul className="card rows">
        <Fact icon="zap" title={T.friend.now} value={can === 'now' ? T.friend.nowYes(terms.now_per_day) : T.friend.no} {...(can === 'now' && card && card.at !== Infinity && { sub: T.wake.left(card.now_left) })} />
        <Fact icon="alarm-clock" title={T.friend.at} value={terms.mode === 'ask' ? '' : T.friend.atDirect(terms.alarms_per_day)} {...(terms.mode === 'ask' && { sub: T.friend.atAsk })} />
        {terms.mode === 'allow' && <Fact icon="clock" title={T.friend.schedule} value={range(terms)} sub={T.friend.scheduleNote} />}
        <Fact icon="message-square" title={T.friend.text} value={terms.allow_text ? T.friend.textYes : T.friend.textNo} />
      </ul></Section> : null}
      {next.length + running.length > 0 && <Section title={T.friend.alarms}><AlarmRows rows={[...running, ...next]} /></Section>}
      {link.i_allow && <Section title={T.friend.grant} note={T.friend.grantBody}>
        <Rows><Row lead={<Icon name="shield-check" className="faint" />} title={<GrantLine link={link} />} sub={link.i_allow.paused ? T.friend.pauseBody : T.friends.expires(moment(link.i_allow.expires_at))} /></Rows>
        <div className="pair">{!link.i_allow.paused && <Button look="quiet" size="small" icon="pause" onClick={() => setOpen('pause')}>{T.friend.pause}</Button>}<Button look="danger" size="small" onClick={() => setOpen('revoke')}>{T.friend.revoke}</Button></div>
      </Section>}
      <div className="pair pair-last">
        <Button look="danger" size="small" icon="trash-2" onClick={() => setOpen('remove')}>{T.common.delete}</Button>
        <Button look="danger" size="small" icon="ban" onClick={() => setOpen('block')}>{T.friend.block}</Button>
      </div>

      {open === 'name' && <Rename person={person} original={link.name} onClose={close} />}
      {open === 'wake' && <WakeDialog people={[person]} onClose={close} />}
      {open === 'pause' && <PauseDialog onClose={close} choose={pause} tomorrow={tomorrow} />}
      {open === 'revoke' && <Confirm title={T.friend.revokeAsk(name)} yes={T.friend.revoke} onClose={close} onYes={async () => { await ask('revokeGrant', { params: { person } }); await refresh(); }}><p>{T.friend.revokeBody}</p></Confirm>}
      {open === 'remove' && <Confirm title={T.friend.removeAsk(name)} yes={T.common.delete} onClose={close} onYes={sever('removeLink')}><p>{T.friend.removeBody}</p>{next.length > 0 && <p>{T.friend.removeAlarms}</p>}</Confirm>}
      {open === 'block' && <Confirm title={T.friend.blockAsk(name)} yes={T.friend.block} onClose={close} onYes={sever('blockPerson')}><p>{T.friend.blockBody}</p><p><strong>{snapshot.me.ringer ? T.friend.blockForever : T.friend.blockUndo}</strong></p>{next.length > 0 && <p>{T.friend.removeAlarms}</p>}</Confirm>}
    </Page>
  );
}

const IconAction = ({ label, onClick }: { label: string; onClick: () => void }) => <button type="button" className="icon-button" aria-label={label} title={label} onClick={onClick}><Icon name="pencil" /></button>;

function PauseDialog({ onClose, choose, tomorrow }: { onClose: () => void; choose: (until: number | null) => () => Promise<void>; tomorrow: number }) {
  const task = useTask();
  const { clock } = usePrefs();
  const pick = (until: number | null) => void task.run(choose(until)).then((ok) => ok && onClose());
  return (
    <Dialog title={T.friend.pause} onClose={onClose} actions={<><Button look="quiet" busy={task.busy} onClick={() => pick(tomorrow)}>{`${T.friend.pause1} (${showInstant(tomorrow, zone(), clock)})`}</Button><Button look="quiet" busy={task.busy} onClick={() => pick(null)}>{T.friend.pauseForever}</Button></>}>
      <p>{T.friend.pauseBody}</p><Problem>{task.error}</Problem>
    </Dialog>
  );
}

function Rename({ person, original, onClose }: { person: string; original: string; onClose: () => void }) {
  const current = useStore((s) => s.book.names[person]) ?? original;
  const [name, setName] = useState(current);
  const save = (e?: React.FormEvent) => {
    e?.preventDefault();
    setBook((book) => rename(book, person, name.trim() === original ? '' : name));
    onClose();
  };
  return (
    <Dialog title={T.friend.rename} onClose={onClose} actions={<><Button look="quiet" onClick={onClose}>{T.common.cancel}</Button><Button onClick={() => save()}>{T.common.save}</Button></>}>
      <form onSubmit={save}><Field label={T.friend.nameLabel} help={T.friend.nameHelp(original)}>{(ids) => <input {...ids} value={name} autoComplete="off" onChange={(e) => setName(cut(e.target.value, LIMITS.nameChars))} />}</Field></form>
    </Dialog>
  );
}

export function GroupForm({ id, backTo }: { id?: string; backTo: string }) {
  const state = useStore((s) => s);
  const group = state.book.groups.find((g) => g.id === id);
  const friends = state.snapshot!.links.filter((l) => l.state === 'active' && l.they_allow);
  const [name, setName] = useState(group?.name ?? '');
  const [people, setPeople] = useState<string[]>(group?.people ?? []);
  const [missing, setMissing] = useState(false);
  const [waking, setWaking] = useState(false);
  const changed = name !== (group?.name ?? '') || people.join() !== (group?.people ?? []).join();
  const able = people.filter((p) => canWake(friends.find((l) => l.person === p)?.they_allow ?? null) === 'now');
  const save = () => {
    if (!name.trim() || people.length === 0) return setMissing(true);
    setBook((book) => saveGroup(book, { id: group?.id ?? crypto.randomUUID(), name: name.trim(), people }));
    say(T.common.done);
    go(PATHS.friends, { replace: true });
  };
  if (id && !group) return <Page level="detail" title={T.friends.groups} backTo={backTo}><Empty icon="users" title={T.notFound.title} /></Page>;
  return (
    <Page level="detail" title={group ? T.group.editTitle : T.group.title} backTo={backTo} footer={group && !changed
      ? <><Button look="quiet" onClick={() => go(newFor(people))}>{T.friend.newAlarm}</Button>{able.length > 0 && <Button icon="zap" onClick={() => setWaking(true)}>{T.group.wake}</Button>}</>
      : <Button onClick={save}>{T.common.save}</Button>}>
      <Field label={T.group.name}>{(ids) => <input {...ids} value={name} autoComplete="off" onChange={(e) => { setMissing(false); setName(cut(e.target.value, LIMITS.nameChars)); }} />}</Field>
      <Section title={T.group.people} note={T.group.help}>
        <ul className="card rows">{friends.map((l) => {
          const label = nameOf(state, l.person);
          return <li key={l.person} className="row"><label className="row-main check"><Avatar id={l.person} name={label} /><span className="row-text"><span className="row-title">{label}</span></span>
            <input type="checkbox" checked={people.includes(l.person)} onChange={() => { setMissing(false); setPeople((p) => (p.includes(l.person) ? p.filter((x) => x !== l.person) : [...p, l.person])); }} /></label></li>;
        })}</ul>
      </Section>
      {missing && <Problem>{T.group.needs}</Problem>}
      {group && <Button look="danger" size="small" icon="trash-2" className="alone" onClick={() => { setBook((book) => removeGroup(book, group.id)); go(PATHS.friends, { replace: true }); }}>{T.group.delete}</Button>}
      {waking && <WakeDialog people={people} onClose={() => setWaking(false)} />}
    </Page>
  );
}
