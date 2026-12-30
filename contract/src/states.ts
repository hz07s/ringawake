/**
 * What the person who sets the alarm can see. The only valid list for the contract, the server, the web and the app
 * (docs/decisiones.md). `inferred` states come from the server; every other one needs an event of the phone.
 */
export const STATES = {
  sent: { inferred: true, finished: false },
  awaiting_approval: { inferred: true, finished: false },
  stored: { inferred: false, finished: false },
  ringing: { inferred: false, finished: false },
  paused_between_rounds: { inferred: false, finished: false },
  stopped: { inferred: false, finished: true },
  awake: { inferred: false, finished: true },
  no_answer: { inferred: false, finished: true },
  late: { inferred: true, finished: false },
  not_delivered: { inferred: true, finished: true },
  unconfirmed: { inferred: true, finished: true },
  not_rung: { inferred: false, finished: true },
  cancel_pending: { inferred: true, finished: false },
  cancelled: { inferred: false, finished: true },
  unavailable: { inferred: true, finished: true },
} as const;

export type AlarmState = keyof typeof STATES;
export const STATE_NAMES = Object.keys(STATES) as [AlarmState, ...AlarmState[]];
/** Finished, but it could ring again: they can still be cancelled until `at` + `startWindowMs` + `longestRingMs` (D46). */
export const MAY_RING_AGAIN: readonly AlarmState[] = ['stopped', 'unconfirmed'];
export const isFinished = (state: AlarmState): boolean => STATES[state].finished;

/**
 * One that repeats (D50) only has these. The result of a day never leaves the phone. `unavailable` is not the end there:
 * after a pause it goes back to `stored`.
 */
export const REPEAT_TRANSITIONS: Partial<Record<AlarmState, readonly AlarmState[]>> = {
  sent: ['awaiting_approval', 'stored', 'late', 'cancel_pending', 'cancelled', 'unavailable'],
  late: ['awaiting_approval', 'stored', 'cancel_pending', 'cancelled', 'unavailable', 'not_delivered'],
  awaiting_approval: ['sent', 'stored', 'cancel_pending', 'cancelled', 'unavailable'],
  stored: ['sent', 'cancel_pending', 'cancelled', 'unavailable'],
  unavailable: ['sent', 'stored', 'cancel_pending', 'cancelled'],
  cancel_pending: ['cancelled', 'unavailable', 'not_delivered'],
  cancelled: [],
  not_delivered: [],
};

/** What the phone can still say once the alarm may have started. */
const RUNG = ['ringing', 'paused_between_rounds', 'stopped', 'awake', 'no_answer', 'not_rung'] as const;

/**
 * Changes that can be observed. Events can arrive together, so intermediate states may be skipped:
 * `stored` -> `stopped` is normal. "Finished" states can still change, because the phone may speak later.
 */
export const TRANSITIONS: Record<AlarmState, readonly AlarmState[]> = {
  sent: ['stored', 'late', 'not_delivered', 'unconfirmed', 'cancel_pending', 'cancelled', 'unavailable', ...RUNG],
  awaiting_approval: ['sent', 'stored', 'late', 'cancelled', 'unavailable', ...RUNG],
  stored: ['sent', 'late', 'unconfirmed', 'cancel_pending', 'cancelled', 'unavailable', ...RUNG],
  late: ['stored', 'not_delivered', 'unconfirmed', 'cancel_pending', 'cancelled', 'unavailable', ...RUNG],
  cancel_pending: ['cancelled', 'not_delivered', 'unconfirmed', 'unavailable', ...RUNG],
  // `cancel_pending`: it was cancelled and the phone stopped speaking.
  ringing: ['cancel_pending', 'paused_between_rounds', 'stopped', 'awake', 'no_answer', 'not_rung', 'unconfirmed', 'cancelled'],
  paused_between_rounds: ['cancel_pending', 'ringing', 'stopped', 'awake', 'no_answer', 'not_rung', 'unconfirmed', 'cancelled'],
  // The second check (D12) can make it ring again.
  stopped: ['cancel_pending', 'ringing', 'paused_between_rounds', 'awake', 'no_answer', 'not_rung', 'unconfirmed', 'cancelled'],
  unconfirmed: ['cancel_pending', 'stored', 'cancelled', 'unavailable', ...RUNG],
  // Its confirmation was lost and arrives late.
  not_delivered: ['stored', 'unconfirmed', 'cancelled', 'unavailable', ...RUNG],
  no_answer: ['stopped', 'awake', 'ringing'],
  not_rung: [],
  awake: [],
  cancelled: [],
  unavailable: [],
};
