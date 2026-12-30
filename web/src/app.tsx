import { Fragment, useEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { BRAND } from './brand.ts';
import { PATHS, usePath } from './router.ts';
import { useStore, zone } from './store.ts';
import { showInstant } from './logic/time.ts';
import { usePrefs } from './prefs.ts';
import { T } from './texts.ts';
import { Activity } from './screens/activity.tsx';
import { Alarms } from './screens/alarms.tsx';
import { Entry, Loading, Unavailable } from './screens/entry.tsx';
import { AlarmForm } from './screens/form.tsx';
import { Friend, Friends, GroupForm } from './screens/friends.tsx';
import { ConfirmLink, EnterCode, Invitation, Invite } from './screens/link.tsx';
import { Data, Elsewhere, Sessions, Settings } from './screens/settings.tsx';
import { GroupTracking, Tracking } from './screens/wake.tsx';
import { Icon } from './ui/icons.tsx';
import type { IconName } from './ui/icons.tsx';
import { sectionsOf, wakeable } from './logic/alarms.ts';
import { Avatar, Empty, Go, Page, Shown, Toast, useNow, useWide } from './ui/parts.tsx';

type Tab = 'alarms' | 'friends' | 'activity' | 'settings';
interface Place { tab: Tab; detail: ReactNode }

/** Each address: which list is behind and what is open over it. */
function placeOf(path: string): Place | null {
  const { alarms, friends, settings } = PATHS;
  const at = (tab: Tab, detail: ReactNode = null): Place => ({ tab, detail });
  switch (path) {
    case PATHS.alarms: return at('alarms');
    case PATHS.newAlarm: return at('alarms', <AlarmForm key={`new ${location.search}`} backTo={alarms} />);
    case PATHS.friends: return at('friends');
    case PATHS.newGroup: return at('friends', <GroupForm key="new" backTo={friends} />);
    case PATHS.invite: return at('friends', <Invite backTo={friends} />);
    case PATHS.enter: return at('friends', <EnterCode backTo={friends} />);
    case PATHS.invitation: return at('friends', <Invitation key={String(history.state?.secret)} backTo={friends} />);
    case PATHS.activity: return at('activity');
    case PATHS.settings: return at('settings');
    case PATHS.sessions: return at('settings', <Sessions backTo={settings} />);
    case PATHS.elsewhere: return at('settings', <Elsewhere backTo={settings} />);
    case PATHS.data: return at('settings', <Data backTo={settings} />);
  }
  const [, first, second, third] = path.split('/');
  if (first === 'alarma' && second) return at('alarms', third === 'editar' ? <AlarmForm key={path} editing={second} backTo={alarms} /> : <Tracking key={path} id={second} backTo={alarms} />);
  if (first === 'envio' && second) return at('alarms', <GroupTracking key={path} id={second} backTo={alarms} />);
  if (first === 'vincular' && second) return at('friends', <ConfirmLink key={path} person={second} backTo={friends} />);
  if (first === 'amigos' && second === 'grupo' && third) return at('friends', <GroupForm key={path} id={third} backTo={friends} />);
  if (first === 'amigos' && second) return at('friends', <Friend key={path} person={second} backTo={friends} />);
  return null;
}

/** With room to spare, the panel is not empty: what is most likely to be opened next to each list. */
function useDefault(tab: Tab | undefined, room: boolean): string | null {
  const links = useStore((s) => s.snapshot!.links);
  const outgoing = useStore((s) => s.snapshot!.outgoing);
  const time = useNow();
  if (!room) return null;
  switch (tab) {
    case 'alarms': return wakeable(links).length > 0 ? PATHS.newAlarm : null;
    case 'friends': { const [first] = [...wakeable(links), ...links.filter((l) => l.state === 'active')]; return first ? PATHS.friend(first.person) : null; }
    case 'activity': { const { now, done } = sectionsOf(outgoing, time); const [row] = [...now, ...done]; return row ? (row.alarms.length > 1 ? PATHS.group(row.first.group!) : PATHS.alarm(row.first.alarm)) : null; }
    case 'settings': return PATHS.sessions;
    default: return null;
  }
}

const TABS: { tab: Tab; to: string; icon: IconName }[] = [
  { tab: 'alarms', to: PATHS.alarms, icon: 'alarm-clock' }, { tab: 'friends', to: PATHS.friends, icon: 'users' },
  { tab: 'activity', to: PATHS.activity, icon: 'history' }, { tab: 'settings', to: PATHS.settings, icon: 'settings' },
];
const LISTS: Record<Tab, () => ReactNode> = { alarms: Alarms, friends: Friends, activity: Activity, settings: Settings };

function Nav({ tab }: { tab: Tab | null }) {
  const me = useStore((s) => s.snapshot!.me);
  const unread = useStore((s) => s.snapshot!.notices.length);
  const pending = useStore((s) => s.snapshot!.links.some((l) => l.state !== 'active'));
  const wide = useWide();
  const item = ({ tab: own, to, icon }: (typeof TABS)[number]) => {
    const news = own === 'activity' ? unread : own === 'friends' && pending ? 1 : 0;
    return <Go key={own} to={to} className="nav-item" aria-current={own === tab ? 'page' : undefined} aria-label={news ? `${T.nav[own]}, ${T.nav.unread(news)}` : T.nav[own]}><span className="nav-icon"><Icon name={icon} />{news > 0 && <span className="dot" />}</span><span className="nav-text">{T.nav[own]}</span></Go>;
  };
  return (
    <nav className="nav" aria-label={T.nav.main}>
      {wide && <p className="brand"><span className="brand-mark"><Icon name="alarm-clock" /></span>{BRAND.name}</p>}
      {TABS.slice(0, 2).map(item)}
      {!wide && <Go to={PATHS.newAlarm} className="nav-add" aria-label={T.nav.new}><Icon name="plus" /></Go>}
      {TABS.slice(2).map(item)}
      {wide && <Go to={PATHS.settings} className="nav-item nav-me"><Avatar id={me.person} name={me.name} size="small" /><span className="nav-text">{me.name}</span></Go>}
    </nav>
  );
}

function Banner() {
  const net = useStore((s) => s.net);
  const syncedAt = useStore((s) => s.syncedAt);
  const { clock } = usePrefs();
  return <div role="status" className="banner-slot">{net === 'offline' && <p className="banner"><Icon name="wifi-off" /><span>{T.offline.banner(showInstant(syncedAt, zone(), clock))}</span></p>}</div>;
}

function Shell() {
  const path = usePath();
  const wide = useWide();
  const place = placeOf(path);
  const otherwise = useDefault(place?.tab, useWide('80em') && place !== null && place.detail === null);
  const shown = place?.detail ? path : otherwise;
  const List = place ? LISTS[place.tab] : null;
  const first = useRef(true);
  useEffect(() => {
    const title = (place?.detail ? document.querySelector<HTMLElement>('.panel [data-title]') : null) ?? document.querySelector<HTMLElement>('#content [data-title]');
    document.title = title && title.textContent !== BRAND.name ? `${title.textContent} · ${BRAND.name}` : BRAND.name;
    if (first.current) { first.current = false; return; }
    // Whoever does not see the change of page has to know where they are.
    if (!document.querySelector('dialog[open]')) title?.focus({ preventScroll: true });
    if (!wide) scrollTo(0, 0);
  }, [path]);
  const missing = <Page title={T.notFound.title}><Empty icon="info" title={T.notFound.title} action={<Go to={PATHS.alarms} className="button button-main"><span>{T.notFound.back}</span></Go>} /></Page>;
  const detail = shown ? placeOf(shown)?.detail : null;
  return (
    <Shown value={shown}><div className={`shell${detail ? ' shell-detail' : ''}`}>
      <a className="skip" href="#content" onClick={(e) => { e.preventDefault(); document.getElementById('content')?.focus(); }}>{T.nav.skip}</a>
      {(wide || !detail) && <Nav tab={place?.tab ?? null} />}
      {(wide || !detail) && <main id="content" tabIndex={-1} className="main"><Banner />{List ? <List /> : missing}</main>}
      {/* The same element beside the list and alone: what is half written survives turning the device or resizing the window. */}
      {detail && <div key="detail" {...(wide ? { role: 'complementary', 'aria-label': T.alarms.details, className: 'panel' } : { role: 'main', id: 'content', tabIndex: -1, className: 'main' })}>{!wide && <Banner />}<Fragment key="content">{detail}</Fragment></div>}
    </div></Shown>
  );
}

export function App() {
  const phase = useStore((s) => s.phase);
  useEffect(() => { if (phase === 'out') document.title = BRAND.name; }, [phase]);
  return (
    <>
      {phase === 'loading' ? <Loading /> : phase === 'out' ? <Entry /> : phase === 'in' ? <Shell /> : <Unavailable kind={phase} />}
      <Toast />
    </>
  );
}
