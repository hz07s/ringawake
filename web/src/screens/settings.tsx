import { useCallback, useEffect, useState } from 'react';
import { LIMITS } from '@wake/contract';
import type { DeviceList, LoginSeen } from '@wake/contract';
import type { z } from 'zod';
import { install, useInstall } from '../install.ts';
import { cut, readSecret } from '../logic/secret.ts';
import { localDate, showDay } from '../logic/time.ts';
import { setPrefs, usePrefs } from '../prefs.ts';
import type { Prefs } from '../prefs.ts';
import { PATHS } from '../router.ts';
import { ask, closeSession, cutAll, deleteAccount, now, refresh, say, unblock, useStore, zone } from '../store.ts';
import { T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import { Avatar, Button, Card, Confirm, Dialog, Field, Page, Pill, Problem, Row, Rows, Section, Segments, useTask } from '../ui/parts.tsx';

type Device = z.infer<typeof DeviceList>['devices'][number];

export function Settings() {
  const snapshot = useStore((s) => s.snapshot)!;
  const prefs = usePrefs();
  const installing = useInstall();
  const [open, setOpen] = useState<null | 'name' | 'leave' | 'delete' | 'cut' | 'repeats'>(null);
  const [alone, setAlone] = useState(true);
  const [freeing, setFreeing] = useState<{ person: string; name: string } | null>(null);
  const { me, blocked } = snapshot;
  const close = () => setOpen(null);
  const leaving = async () => {
    setOpen('leave');
    // Without knowing it, the warning that matters most is the one that is given.
    setAlone(true);
    try {
      setAlone((await ask('listDevices')).devices.length < 2);
    } catch { /* The longest warning stays. */ }
  };
  return (
    <Page title={T.settings.title}>
      <Section title={T.settings.account}><Rows>
        <Row lead={<Avatar id={me.person} name={me.name} />} title={me.name} sub={me.ringer ? T.settings.phoneToo : T.settings.webOnly} end={<Button look="quiet" size="small" aria-label={`${T.common.edit}: ${T.settings.name}`} onClick={() => setOpen('name')}>{T.common.edit}</Button>} />
        <Row to={PATHS.sessions} lead={<Icon name="monitor" className="faint" />} title={T.settings.sessions} />
        <Row to={PATHS.elsewhere} lead={<Icon name="qr-code" className="faint" />} title={T.settings.elsewhere} />
      </Rows></Section>

      {/* Only going back to "later" is possible from here: the other one reveals more, and is approved on the phone (D57). */}
      {me.ringer && <Section title={T.settings.repeats}><Rows>
        <Row lead={<Icon name="repeat" className="faint" />} title={T.settings.repeatsTell} sub={me.repeat_changes === 'later' ? `${T.settings.repeatsWhen.later}. ${T.settings.repeatsPhone}` : T.settings.repeatsWhen.at_once}
          end={me.repeat_changes === 'at_once' && <Button look="quiet" size="small" aria-label={`${T.common.change}: ${T.settings.repeatsTell}`} onClick={() => setOpen('repeats')}>{T.common.change}</Button>} />
      </Rows></Section>}

      <Section title={T.settings.look}><Card className="looks">
        <div className="look"><p id="theme">{T.settings.theme}</p><Segments label={T.settings.theme} value={prefs.theme} options={Object.entries(T.settings.themes) as [Prefs['theme'], string][]} onChange={(theme) => setPrefs({ theme })} /></div>
        <div className="look"><p>{T.settings.accent}</p>
          <fieldset className="swatches"><legend className="hidden">{T.settings.accent}</legend>
            {(Object.entries(T.settings.accents) as [Prefs['accent'], string][]).map(([accent, name]) => <label key={accent} title={name}><input type="radio" name="accent" checked={prefs.accent === accent} onChange={() => setPrefs({ accent })} /><span className="swatch" data-accent={accent}><Icon name="check" /></span><span>{name}</span></label>)}
          </fieldset>
        </div>
        <div className="look"><p>{T.settings.clock}</p><Segments label={T.settings.clock} value={prefs.clock} options={[[24, T.settings.clocks[24]], [12, T.settings.clocks[12]]]} onChange={(clock) => setPrefs({ clock })} /></div>
      </Card></Section>

      <Section title={T.settings.install}><Rows>
        <Row lead={<Icon name="download" className="faint" />} title={T.settings.installBody} sub={{ installed: T.settings.installed, ios: T.settings.installIos, ready: undefined, other: T.settings.installOther }[installing]}
          end={installing === 'ready' && <Button look="soft" size="small" onClick={() => void install()}>{T.settings.installButton}</Button>} />
      </Rows></Section>

      {blocked.length > 0 && <Section title={T.settings.blocked} {...(me.ringer && { note: T.friend.blockForever })}><Rows>{blocked.map((b) => <Row key={b.person} lead={<Avatar id={b.person} name={b.name} />} title={b.name} sub={T.settings.since(showDay(localDate(b.since, zone()), localDate(now(), zone())).toLowerCase())}
        end={!me.ringer && <Button look="quiet" size="small" aria-label={`${T.settings.unblock}: ${b.name}`} onClick={() => setFreeing(b)}>{T.settings.unblock}</Button>} />)}</Rows></Section>}

      <Section title={T.settings.data}><Rows><Row to={PATHS.data} lead={<Icon name="database" className="faint" />} title={T.data.title} /></Rows></Section>

      <div className="stack">
        {me.ringer && <Button look="danger" size="small" icon="ban" onClick={() => setOpen('cut')}>{T.settings.cut}</Button>}
        <Button look="quiet" size="small" icon="log-out" onClick={() => void leaving()}>{T.settings.leave}</Button>
        <Button look="danger" size="small" icon="trash-2" onClick={() => setOpen('delete')}>{T.settings.delete}</Button>
      </div>

      {open === 'name' && <Name current={me.name} onClose={close} />}
      {open === 'leave' && <Confirm title={T.settings.leaveAsk} yes={T.settings.leave} onClose={close} onYes={() => closeSession(me.device)}><p>{alone && !me.ringer ? T.settings.leaveAlone : T.settings.leaveOther}</p></Confirm>}
      {open === 'repeats' && <Confirm title={T.settings.repeatsAsk} yes={T.settings.repeatsYes} danger={false} onClose={close} onYes={async () => { await ask('updateMe', { body: { repeat_changes: 'later' } }); await refresh(); }}><p>{T.settings.repeatsBody}</p></Confirm>}
      {freeing && <Confirm title={T.settings.unblockAsk(freeing.name)} yes={T.settings.unblock} danger={false} onClose={() => setFreeing(null)} onYes={() => unblock(freeing.person)}><p>{T.settings.unblockBody}</p></Confirm>}
      {open === 'cut' && <Confirm title={T.settings.cutAsk} yes={T.settings.cutYes} onClose={close} onYes={cutAll}><p>{T.settings.cutBody}</p><p>{T.friend.pauseBody}</p></Confirm>}
      {open === 'delete' && (me.ringer
        ? <Dialog title={T.settings.delete} onClose={close} actions={<Button onClick={close}>{T.common.close}</Button>}><p>{T.settings.deletePhone}</p></Dialog>
        : <DeleteAccount onClose={close} />)}
    </Page>
  );
}

function DeleteAccount({ onClose }: { onClose: () => void }) {
  const task = useTask();
  return (
    <Dialog title={T.settings.deleteAsk} onClose={onClose} actions={<>
      <Button look="quiet" onClick={onClose}>{T.common.cancel}</Button>
      <Button look="danger-main" busy={task.busy} onClick={() => void task.run(deleteAccount, (f) => (f.code === 'phone_only' ? T.settings.deleteWait : null))}>{T.settings.deleteYes}</Button>
    </>}><p>{T.settings.deleteBody}</p><Problem>{task.error}</Problem></Dialog>
  );
}

function Name({ current, onClose }: { current: string; onClose: () => void }) {
  const [name, setName] = useState(current);
  const task = useTask();
  const save = (e?: React.FormEvent) => {
    e?.preventDefault();
    if (name.trim()) void task.run(async () => { await ask('updateMe', { body: { name: name.trim() } }); await refresh(); }).then((ok) => ok && onClose());
  };
  return (
    <Dialog title={T.settings.name} onClose={onClose} actions={<><Button look="quiet" onClick={onClose}>{T.common.cancel}</Button><Button busy={task.busy} disabled={!name.trim()} onClick={() => save()}>{T.common.save}</Button></>}>
      <form onSubmit={save}><Field label={T.settings.name} help={T.settings.nameNote}>{(ids) => <input {...ids} value={name} autoComplete="given-name" onChange={(e) => setName(cut(e.target.value, LIMITS.nameChars))} />}</Field></form>
      <Problem>{task.error}</Problem>
    </Dialog>
  );
}

export function Sessions({ backTo }: { backTo: string }) {
  const [devices, setDevices] = useState<Device[] | null>(null);
  const seq = useStore((s) => s.snapshot!.seq);
  const [closing, setClosing] = useState<Device | null>(null);
  const task = useTask();
  const load = useCallback(() => task.run(async () => setDevices((await ask('listDevices')).devices)), [task.run]);
  useEffect(() => { void load(); }, [load, seq]);
  return (
    <Page level="detail" title={T.settings.sessions} backTo={backTo}>
      {devices ? <Rows>
        {devices.toSorted((a, b) => Number(b.this_one) - Number(a.this_one) || b.created_at - a.created_at).map((d) => (
          <Row key={d.device} lead={<Icon name={d.kind === 'web' ? 'monitor' : 'smartphone'} className="faint" />} title={d.label || (d.kind === 'web' ? 'Web' : 'Android')}
            sub={<>{T.settings.since(showDay(localDate(d.created_at, zone()), localDate(now(), zone())).toLowerCase())}{d.rings && <Pill tone="accent">{T.settings.rings}</Pill>}</>}
            end={d.this_one ? <Pill>{T.settings.this}</Pill> : <Button look="quiet" size="small" aria-label={`${T.settings.close}: ${d.label}`} onClick={() => setClosing(d)}>{T.settings.close}</Button>} />
        ))}
      </Rows> : !task.error && <p className="loading" role="status"><Icon name="loader-circle" className="spin" />{T.common.loading}</p>}
      <Problem>{task.error}</Problem>
      {task.error && <Button look="soft" size="small" onClick={() => void load()}>{T.common.retry}</Button>}
      {closing && <Confirm title={T.settings.closeAsk(closing.label)} yes={T.settings.close} onClose={() => setClosing(null)} onYes={async () => { await closeSession(closing.device); await load(); say(T.settings.closed); }}><p>{closing.rings ? T.settings.closeRinger : T.settings.closeBody}</p></Confirm>}
    </Page>
  );
}

/** An account without a phone has nobody else who could approve. With one, only the phone can. */
export function Elsewhere({ backTo }: { backTo: string }) {
  const phone = useStore((s) => s.snapshot!.me.ringer !== null);
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [seen, setSeen] = useState<{ code: string; login: z.infer<typeof LoginSeen> } | null>(null);
  const task = useTask();
  if (phone) return <Page level="detail" title={T.settings.elsewhere} backTo={backTo}><p className="lead-small">{T.settings.elsewherePhone}</p></Page>;
  const look = (e: React.FormEvent) => {
    e.preventDefault();
    const code = readSecret(text);
    if (code?.kind !== 'login') return setError(T.link.badLogin);
    void task.run(async () => setSeen({ code: code.text, login: await ask('seeLogin', { body: { code: code.text } }) }));
  };
  return (
    <form className="form" onSubmit={look} noValidate>
      <Page level="detail" title={T.settings.elsewhere} backTo={backTo} footer={<Button type="submit" busy={task.busy}>{T.settings.see}</Button>}>
        <p className="lead-small">{T.settings.elsewhereBody}</p>
        <Field label={T.settings.elsewhereCode} error={error}>{(ids) => <input {...ids} value={text} autoComplete="off" autoCapitalize="off" autoCorrect="off" spellCheck={false} onChange={(e) => { setText(e.target.value); setError(null); }} />}</Field>
        <Problem>{task.error}</Problem>
        {seen && <Confirm title={T.settings.approveAsk(seen.login.label)} yes={T.settings.approve} danger={false} onClose={() => setSeen(null)}
          onYes={async () => { await ask('approveLogin', { body: { code: seen.code } }); setText(''); say(T.settings.approved); }}><p>{T.settings.approveBody}</p></Confirm>}
      </Page>
    </form>
  );
}

export const Data = ({ backTo }: { backTo: string }) => (
  <Page level="detail" title={T.data.title} backTo={backTo}><dl className="card data">{T.data.rows.map(([what, where]) => <div key={what}><dt>{what}</dt><dd>{where}</dd></div>)}</dl></Page>
);
