import { LIMITS } from '@wake/contract';
import type { GrantSettings, Terms } from '@wake/contract';
import { localMinute } from './time.ts';

/** Stands for "until I remove it". */
export const FOREVER = 8_640_000_000_000_000;

export interface GrantFacts extends Pick<GrantSettings, 'mode' | 'wake_now' | 'start_min' | 'end_min'> {
  expires_at: number;
  /** 0 = not paused. */
  paused_until: number;
  all_paused_until: number;
  suspended: boolean;
}

export type Verdict = 'ring' | 'ask' | 'no_permission' | 'expired' | 'paused' | 'outside_schedule';

export const inSchedule = (minute: number, start: number, end: number): boolean =>
  start < end ? minute >= start && minute < end : minute >= start || minute < end;

/**
 * May it ring at `at`? The reason of a refusal is only for whoever receives; what the other one sees is decided in `Receiving.refusal`.
 * The phone repeats this very check before ringing (contract/vectors/permission.json).
 */
export function mayRing(grant: GrantFacts | null, alarm: { kind: 'now' | 'at'; at: number; accepted: boolean }, zone: string): Verdict {
  if (!grant || grant.suspended) return 'no_permission';
  if (alarm.at >= grant.expires_at) return 'expired';
  if (alarm.at < Math.max(grant.paused_until, grant.all_paused_until)) return 'paused';
  if (alarm.kind === 'now' && (grant.mode === 'ask' || !grant.wake_now)) return 'no_permission';
  if (alarm.accepted) return 'ring';
  if (grant.mode === 'ask') return 'ask';
  if (inSchedule(localMinute(alarm.at, zone), grant.start_min, grant.end_min)) return 'ring';
  return alarm.kind === 'at' ? 'ask' : 'outside_schedule';
}

export const LASTS_MS: Record<GrantSettings['lasts'], number> = { idle_90d: LIMITS.grantIdleMs, '24h': 86_400_000, '7d': 7 * 86_400_000 };

/** Does `next` allow anything that `old` does not? Then it needs the fingerprint or PIN (S3). `old` null = nothing was allowed. */
export function widens(old: GrantSettings | null, next: GrantSettings, expires: { old: number; next: number }): boolean {
  if (!old) return true;
  if (expires.next > expires.old) return true;
  if (old.mode === 'ask' && next.mode === 'allow') return true;
  if ((['wake_now', 'allow_text', 'speak_text'] as const).some((k) => next[k] && !old[k])) return true;
  if (next.now_per_day > old.now_per_day || next.alarms_per_day > old.alarms_per_day) return true;
  for (let minute = 0; minute < 1440; minute++) {
    if (inSchedule(minute, next.start_min, next.end_min) && !inSchedule(minute, old.start_min, old.end_min)) return true;
  }
  return false;
}

/** What the other person gets to know. */
export const termsOf = ({ mode, wake_now, start_min, end_min, now_per_day, alarms_per_day, allow_text }: GrantSettings): Terms =>
  ({ mode, wake_now, start_min, end_min, now_per_day, alarms_per_day, allow_text });
