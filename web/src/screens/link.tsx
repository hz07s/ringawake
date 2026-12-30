import { useEffect, useState } from 'react';
import { LIMITS } from '@wake/contract';
import { BRAND } from '../brand.ts';
import type { Failure } from '../api.ts';
import { failureOf } from '../api.ts';
import { inviteUrl, readSecret } from '../logic/secret.ts';
import { showSpan } from '../logic/time.ts';
import { PATHS, go, historyState } from '../router.ts';
import { acceptInvite, ask, confirmLink, now, openInvite, refresh, renewQr, useStore } from '../store.ts';
import { ERROR, T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import { Avatar, Button, Card, Empty, Field, Page, Problem, Qr, Segments, copy, explain, useNow, useTask } from '../ui/parts.tsx';

type Way = 'link' | 'code' | 'qr';

/** One invitation with three ways of giving it. */
export function Invite({ backTo }: { backTo: string }) {
  const invite = useStore((s) => s.invite);
  const waiting = useStore((s) => s.snapshot!.links.find((l) => l.state === 'confirm_here'));
  const [way, setWay] = useState<Way>('link');
  const task = useTask();
  const renewing = useTask();
  const open = useStore((s) => s.snapshot!.invites.length);
  const full = open >= LIMITS.pendingInvites;
  const make = (fresh = false) => void task.run(() => openInvite(fresh), (failure) => (failure.code !== 'limit_reached' ? null : full ? T.link.tooMany(open) : T.link.tooManyFriends(LIMITS.links)));
  useNow(1000);
  useEffect(() => make(), []);
  const time = now();
  const spent = invite !== null && time >= invite.link.expires_at;
  const expired = invite !== null && way !== 'qr' && time >= invite[way].expires_at;
  // While it is on the screen there is always one that can be read.
  const stale = invite !== null && way === 'qr' && time >= invite.qr.expires_at - 30_000 && !spent;
  useEffect(() => { if (stale) void renewing.run(renewQr); }, [stale, way]);
  const url = invite && inviteUrl(location.origin, invite.link.secret);
  const share = async () => {
    try {
      await navigator.share({ title: BRAND.name, text: T.link.shareText, url: url! });
    } catch {
      // Closed without choosing.
    }
  };
  return (
    <Page level="detail" title={T.link.inviteTitle} backTo={backTo} footer={(expired || spent) && <Button busy={task.busy} onClick={() => make(true)}>{T.link.another}</Button>}>
      <p className="lead-small">{T.link.lead}</p>
      <Segments label={T.link.inviteTitle} value={way} options={[['link', T.link.byLink], ['code', T.link.byCode], ['qr', T.link.byQr]]} onChange={setWay} />
      <Card className="invite">
        {!invite && !task.error && <p className="loading" role="status"><Icon name="loader-circle" className="spin" />{T.common.loading}</p>}
        {invite && way === 'link' && <>
          <p className="invite-url">{url}</p>
          <div className="pair">
            {'share' in navigator && <Button size="small" icon="share" disabled={expired} onClick={() => void share()}>{T.common.share}</Button>}
            <Button look={'share' in navigator ? 'soft' : 'main'} size="small" icon="copy" disabled={expired} onClick={() => void copy(url!)}>{T.common.copy}</Button>
          </div>
        </>}
        {invite && way === 'code' && <>
          <p className="invite-code">{invite.code.secret}</p>
          <Button look="soft" size="small" icon="copy" disabled={expired} onClick={() => void copy(invite.code.secret)}>{T.common.copy}</Button>
        </>}
        {invite && way === 'qr' && (stale || spent ? <div className="qr qr-empty" aria-busy="true" /> : <Qr text={inviteUrl(location.origin, invite.qr.secret)} label={T.link.qrAlt} />)}
        {invite && <p className="faint-text">{expired || spent ? T.link.expired : T.link.expires(showSpan(invite[way].expires_at - time))}</p>}
        <Problem>{task.error ?? renewing.error}</Problem>
        {!invite && task.error && (full ? <Button look="soft" size="small" onClick={() => go(PATHS.friends)}>{T.link.seeInvites}</Button> : <Button size="small" busy={task.busy} onClick={() => make()}>{T.common.retry}</Button>)}
      </Card>
      <p className="note">{way === 'link' ? T.link.linkHelp : way === 'code' ? T.link.codeHelp : T.link.qrHelp}</p>
      {waiting
        ? <Button icon="users" onClick={() => go(PATHS.confirm(waiting.person))}>{T.link.chooseTitle(waiting.name)}</Button>
        : invite && <p className="waiting"><Icon name="loader-circle" className="spin" />{T.link.waiting}</p>}
      <Button look="text" icon="keyboard" onClick={() => go(PATHS.enter)}>{T.friends.haveCode}</Button>
    </Page>
  );
}

export function EnterCode({ backTo }: { backTo: string }) {
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const look = (e: React.FormEvent) => {
    e.preventDefault();
    const secret = readSecret(text);
    if (!secret) return setError(T.link.bad);
    if (secret.kind === 'login') return setError(T.link.isLogin);
    go(PATHS.invitation, { state: { secret: secret.text } });
  };
  return (
    <form className="form" onSubmit={look} noValidate>
      <Page level="detail" title={T.link.enterTitle} backTo={backTo} footer={<Button type="submit">{T.link.look}</Button>}>
        <Field label={T.link.code} error={error}>
          {(ids) => <input {...ids} className="code-input" value={text} placeholder={T.link.codePlaceholder} autoComplete="off" autoCapitalize="characters" autoCorrect="off" spellCheck={false} onChange={(e) => { setText(e.target.value); setError(null); }} />}
        </Field>
        <p className="note">{T.link.lead}</p>
      </Page>
    </form>
  );
}

/** Looking spends a try if the code is wrong (S12), so the same one is asked once. */
let looked: { secret: string; answer: Promise<{ name: string }> } | null = null;
const lookAt = (secret: string): Promise<{ name: string }> => {
  if (looked?.secret !== secret) {
    const answer = ask('seeInvite', { body: { secret } });
    looked = { secret, answer };
    // Without a connection it can be asked again.
    answer.catch((error: unknown) => { if (failureOf(error).code !== 'invalid_code') looked = null; });
  }
  return looked!.answer;
};

/** Opening the link accepts nothing: first it says who it is (S13). */
export function Invitation({ backTo }: { backTo: string }) {
  const [secret] = useState(() => String(historyState().secret ?? ''));
  const phone = useStore((s) => s.snapshot!.me.ringer !== null);
  const [name, setName] = useState<string | null>(null);
  const [failed, setFailed] = useState<Failure | null>(null);
  const task = useTask();
  const look = () => {
    setFailed(null);
    lookAt(secret).then((i) => setName(i.name), (error: unknown) => setFailed(failureOf(error)));
  };
  useEffect(() => { if (secret) look(); }, [secret]);
  if (!secret) return <EnterCode backTo={backTo} />;
  if (failed) {
    return (
      <Page level="detail" title={T.link.enterTitle} backTo={backTo}>
        <Empty icon="circle-x" title={explain(failed)} action={failed.code === 'network' ? <Button onClick={look}>{T.common.retry}</Button> : <Button look="soft" onClick={() => go(PATHS.enter, { replace: true })}>{T.link.enterTitle}</Button>} />
      </Page>
    );
  }
  if (name === null) return <Page level="detail" title={T.friends.link} backTo={backTo}><p className="loading" role="status"><Icon name="loader-circle" className="spin" />{T.common.loading}</p></Page>;
  return (
    <Page level="detail" title={T.friends.link} backTo={backTo} footer={<>
      <Button look="quiet" onClick={() => go(PATHS.friends, { replace: true })}>{T.link.reject}</Button>
      <Button busy={task.busy} onClick={() => void task.run(async () => { const link = await acceptInvite(secret); go(PATHS.confirm(link.person), { replace: true }); })}>{T.link.accept}</Button>
    </>}>
      <div className="person"><Avatar id={name} name={name} size="huge" /><h2 className="person-title">{T.link.seenTitle(name)}</h2><p>{T.link.seenBody}</p></div>
      <ul className="card expectations">
        <li><p className="tone-ok"><Icon name="circle-check" /><span>{T.link.you(name)}</span></p></li>
        <li><p className="tone-plain"><Icon name="smartphone" /><span>{phone ? T.link.themPhone(name) : T.link.themNoPhone}</span></p></li>
      </ul>
      <Problem>{task.error}</Problem>
    </Page>
  );
}

/** Both have to agree on the number, by another way, before anything is active (S11, S16). */
export function ConfirmLink({ person, backTo }: { person: string; backTo: string }) {
  const link = useStore((s) => s.snapshot!.links.find((l) => l.person === person));
  const [before] = useState(link);
  const [chosen, setChosen] = useState<number | null>(null);
  const task = useTask();
  if (!link) {
    return before && <Page level="detail" title={T.friends.link} backTo={backTo}><Empty icon="circle-x" title={T.link.undone} action={<Button onClick={() => go(PATHS.invite, { replace: true })}>{T.link.another}</Button>}>{task.error ?? T.link.undoneBody}</Empty></Page>;
  }
  const { name } = link;
  const face = <Avatar id={person} name={name} size="huge" />;
  if (link.state === 'active') {
    return (
      <Page level="detail" title={T.friends.link} backTo={backTo} footer={<Button onClick={() => go(PATHS.friend(person), { replace: true })}>{T.link.open}</Button>}>
        <div className="person" role="status">{face}<h2 className="person-title">{T.link.done(name)}</h2><p>{link.they_allow ? T.friends.can : T.friend.none}</p></div>
      </Page>
    );
  }
  const deny = async () => { await ask('removeLink', { params: { person } }); await refresh(); go(PATHS.friends, { replace: true }); };
  if (link.state === 'waiting_other') {
    return (
      <Page level="detail" title={T.friends.link} backTo={backTo} footer={<Button look="quiet" busy={task.busy} onClick={() => void task.run(deny)}>{T.common.cancel}</Button>}>
        <div className="person">{face}<h2 className="person-title">{T.link.tellTitle(name)}</h2><p className="match">{link.match}</p><p>{T.link.tellBody(name)}</p></div>
        <p className="waiting" role="status"><Icon name="loader-circle" className="spin" />{T.link.tellWaiting(name)}</p>
        <Problem>{task.error}</Problem>
      </Page>
    );
  }
  return (
    <Page level="detail" title={T.friends.link} backTo={backTo} footer={<>
      <Button look="quiet" onClick={() => void task.run(deny)}>{T.link.deny}</Button>
      <Button busy={task.busy} disabled={chosen === null} onClick={() => void task.run(() => confirmLink(person, chosen!))}>{chosen === null ? T.common.next : T.link.choose(chosen)}</Button>
    </>}>
      <div className="person">{face}<h2 className="person-title">{T.link.chooseTitle(name)}</h2><p>{T.link.chooseBody}</p></div>
      <div className="numbers" role="group" aria-label={T.link.chooseTitle(name)}>
        {link.match_options!.map((n) => <button key={n} type="button" aria-pressed={chosen === n} onClick={() => setChosen(n)}>{n}</button>)}
      </div>
      <Problem>{task.error}</Problem>
    </Page>
  );
}
