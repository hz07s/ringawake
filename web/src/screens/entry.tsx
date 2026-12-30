import { useEffect, useState } from 'react';
import { LIMITS } from '@wake/contract';
import { BRAND } from '../brand.ts';
import { Failure, call, failureOf } from '../api.ts';
import { cut } from '../logic/secret.ts';
import { showSpan } from '../logic/time.ts';
import { getPrefs } from '../prefs.ts';
import { PATHS, usePath } from '../router.ts';
import { deviceLabel, signUp, start, useStore, zone } from '../store.ts';
import { ERROR, T } from '../texts.ts';
import { Button, Field, Note, Problem, Qr, copy, useNow, useTask } from '../ui/parts.tsx';
import { Icon } from '../ui/icons.tsx';

const Brand = () => <p className="brand"><span className="brand-mark"><Icon name="alarm-clock" /></span>{BRAND.name}</p>;

/** Before having an account. That nobody can be woken up on the web is said here, before linking (D5). */
export function Entry() {
  const left = useStore((s) => s.left);
  const invited = usePath() === PATHS.invitation;
  const [login, setLogin] = useState(false);
  const [name, setName] = useState('');
  const [missing, setMissing] = useState(false);
  const task = useTask();
  // Read once: closing the session changes it.
  const [session] = useState(() => getPrefs().session);

  if (login) return <Login onBack={() => setLogin(false)} />;
  const notice = left === 'closed' ? T.entry.closed[session ?? 'alone'] : left === 'left' ? T.entry.left : left === 'deleted' ? T.entry.deleted : null;
  const enter = (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim()) return setMissing(true);
    void task.run(() => signUp(name.trim()));
  };
  return (
    <main className="entry" id="content">
      <Brand />
      <div className="entry-main">
        {notice && <Note tone={left === 'closed' ? 'warn' : 'plain'} icon={left === 'closed' ? 'log-out' : 'info'}>{notice}</Note>}
        <h1 tabIndex={-1} data-title>{invited ? T.entry.invited : T.entry.title}</h1>
        <p className="lead">{invited ? T.entry.invitedLead : T.entry.lead}</p>
        <form onSubmit={enter} noValidate className="card entry-form">
          <Field label={T.entry.name} help={T.entry.nameHelp} error={missing && !name.trim() ? T.entry.needName : null}>
            {(ids) => <input {...ids} value={name} autoComplete="given-name" autoCapitalize="words" enterKeyHint="go" onChange={(e) => setName(cut(e.target.value, LIMITS.nameChars))} />}
          </Field>
          <Problem>{task.error}</Problem>
          <Button type="submit" busy={task.busy}>{T.entry.start}</Button>
        </form>
        <Note icon="smartphone" title={T.entry.limitTitle}>{T.entry.limit}</Note>
        <div className="card entry-other">
          <button type="button" className="row-main" onClick={() => setLogin(true)}><Icon name="qr-code" className="faint" /><span className="row-text"><span className="row-title">{T.entry.haveApp}</span><span className="row-sub">{T.entry.haveAppHelp}</span></span><Icon name="chevron-right" className="faint" /></button>
        </div>
        <p className="note">{T.entry.keep}</p>
      </div>
    </main>
  );
}

const ASK_EVERY_MS = 2000;

/** This browser shows a code, and the phone that has the account approves it. */
function Login({ onBack }: { onBack: () => void }) {
  const [ticket, setTicket] = useState<{ code: string; claim: string; expires_at: number; ends: number } | null>(null);
  const task = useTask();
  const time = useNow(1000);
  const create = () => task.run(async () => {
    const started = Date.now();
    const answer = await call('startLogin', { body: { kind: 'web', label: deviceLabel() } });
    // There is no clock of the server yet: counted with this one since the answer.
    setTicket({ ...answer, ends: started + LIMITS.loginMs });
  });
  useEffect(() => { void create(); }, []);
  const expired = ticket !== null && Date.now() >= ticket.ends;

  useEffect(() => {
    if (!ticket) return;
    let stop = false;
    let timer: ReturnType<typeof setTimeout>;
    const claim = async (): Promise<void> => {
      let pause = ASK_EVERY_MS;
      try {
        const answer = await call('claimLogin', { body: { kind: 'web', label: deviceLabel(), zone: zone(), code: ticket.code, claim: ticket.claim } });
        if (stop) return;
        if (answer.status === 'opened') return void start();
      } catch (error) {
        const failure = failureOf(error);
        if (failure.code === 'invalid_code') return void setTicket((t) => t && { ...t, ends: 0 });
        // Without a connection or too fast: it goes on, slower.
        if (failure instanceof Failure) pause = 5000;
      }
      if (!stop) timer = setTimeout(() => void claim(), pause);
    };
    timer = setTimeout(() => void claim(), ASK_EVERY_MS);
    return () => { stop = true; clearTimeout(timer); };
  }, [ticket?.code]);

  void time;
  return (
    <main className="entry" id="content">
      <Brand />
      <div className="entry-main">
        <h1 tabIndex={-1} data-title>{T.login.title}</h1>
        <p className="lead">{T.login.lead}</p>
        <div className="card login">
          {ticket && !expired && <>
            <Qr text={ticket.code} label={T.login.qr} />
            <p className="login-wait"><Icon name="loader-circle" className="spin" />{T.login.waiting}</p>
            <p className="faint-text">{T.login.left(showSpan(ticket.ends - Date.now()))}</p>
          </>}
          {expired && <><p>{T.login.expired}</p><Button busy={task.busy} onClick={() => void create()}>{T.login.renew}</Button></>}
          {!ticket && !task.error && <div className="qr qr-empty" aria-busy="true" />}
          <Problem>{task.error}</Problem>
          {!ticket && task.error && <Button busy={task.busy} onClick={() => void create()}>{T.common.retry}</Button>}
        </div>
        {ticket && !expired && <div className="login-copy"><p className="note">{T.login.noPhone}</p><Button look="quiet" size="small" icon="copy" onClick={() => void copy(ticket.code)}>{T.login.copy}</Button></div>}
        <Button look="text" icon="chevron-left" onClick={onBack}>{T.common.back}</Button>
      </div>
    </main>
  );
}

/** Nothing could be asked yet, or the server speaks another version. */
export function Unavailable({ kind }: { kind: 'unreachable' | 'broken' }) {
  const task = useTask();
  const broken = kind === 'broken';
  return (
    <main className="entry entry-center" id="content">
      <div className="entry-main">
        <span className="empty-icon"><Icon name={broken ? 'triangle-alert' : 'wifi-off'} /></span>
        <h1 tabIndex={-1} data-title>{broken ? T.broken.title : T.offline.title}</h1>
        <p className="lead">{broken ? T.broken.body : T.offline.body}</p>
        <Button busy={task.busy} onClick={() => (broken ? location.reload() : void task.run(start))}>{broken ? T.broken.reload : T.common.retry}</Button>
      </div>
    </main>
  );
}

export function Loading() {
  return <main className="entry entry-center" id="content"><p className="loading" role="status"><Icon name="loader-circle" className="spin" />{T.common.loading}</p></main>;
}

