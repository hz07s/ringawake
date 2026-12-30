import type { Notice } from '@wake/contract';
import { sectionsOf } from '../logic/alarms.ts';
import { PATHS } from '../router.ts';
import { ask, nameOf, refresh, useStore } from '../store.ts';
import { T } from '../texts.ts';
import { Icon } from '../ui/icons.tsx';
import { Empty, IconButton, Page, Problem, Row, Rows, Section, useNow, useTask } from '../ui/parts.tsx';
import { AlarmRows } from './alarms.tsx';

const ABOUT_ME: readonly Notice['kind'][] = ['grant_expiring', 'person_changed_phone'];

/** Only the present step and the result, which the server hides at 2 hours: no list of when somebody wakes up (D15). */
export function Activity() {
  const state = useStore((s) => s);
  const time = useNow();
  const task = useTask();
  const { outgoing, notices, me } = state.snapshot!;
  const { now: running, done } = sectionsOf(outgoing, time);
  const sorted = notices.toSorted((a, b) => b.created_at - a.created_at);
  const target = (n: Notice) => (n.alarm && !ABOUT_ME.includes(n.kind) && outgoing.some((a) => a.alarm === n.alarm) ? PATHS.alarm(n.alarm) : PATHS.friend(n.person));
  return (
    <Page title={T.activity.title}>
      {sorted.length > 0 && <Section title={T.activity.notices}>
        <Rows>
          {sorted.map((n) => (
            <Row key={n.notice} to={target(n)} lead={<Icon name="bell" className="faint" />} title={T.notice[n.kind](nameOf(state, n.person))}
              end={<IconButton icon="x" label={T.activity.dismiss} onClick={() => void task.run(async () => { await ask('readNotice', { params: { notice: n.notice } }); await refresh(); })} />} />
          ))}
        </Rows>
        <Problem>{task.error}</Problem>
      </Section>}
      {running.length > 0 && <Section title={T.activity.running}><AlarmRows rows={running} /></Section>}
      {done.length > 0 && <Section title={T.activity.results} note={T.activity.resultsNote}><AlarmRows rows={done} /></Section>}
      {running.length + done.length + notices.length === 0 && <Empty icon="history" title={T.activity.empty}>{`${T.activity.emptyBody} ${T.activity.resultsNote}`}</Empty>}
      {me.ringer && <p className="note foot">{T.activity.phone}</p>}
    </Page>
  );
}
