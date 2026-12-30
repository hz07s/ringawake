const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** Numbers that both ends must share. Times in milliseconds. */
export const LIMITS = {
  nameChars: 40,
  labelChars: 60,
  /** Unicode code points, not UTF-16 units: `codePointCount` in Kotlin. */
  textChars: 140,
  recipients: 20,
  links: 20,

  /** An alarm that has not started by then never starts. For `at` it counts from its time; for `now`, from its creation. */
  startWindowMs: 10 * MINUTE,
  /** Without news for this long, the person who set the alarm is told. */
  silenceMs: MINUTE,
  /**
   * After `expires_at`, the longest that an alarm that did start can go on: 3 rounds and 2 second checks are 36 minutes.
   * Until then it can still be cancelled, also after "stopped" (D46).
   */
  longestRingMs: HOUR,
  /** One that repeats ends by itself. To go on, another one has to be set and accepted (D50). */
  repeatMs: 30 * DAY,
  /** Whoever set it is told this long before it ends. */
  repeatWarningMs: 3 * DAY,
  /** An alarm at a time: how far ahead, and how far from another of the same person. */
  daysAhead: 60,
  alarmGapMs: 10 * MINUTE,
  pendingPerPerson: 5,

  /** After the previous "wake now" of the same person ended. */
  nowGapMs: 5 * MINUTE,
  /** After "I am awake", for everybody. Only for "wake now": with the others it would tell at which minute somebody woke up (D45). */
  awakeQuietMs: 30 * MINUTE,
  nowPerDay: 3,
  nowTotalPerDay: 6,
  alarmsPerDay: 3,

  qrMs: 10 * MINUTE,
  codeMs: HOUR,
  linkMs: DAY,
  pendingInvites: 5,
  invitesPerHour: 10,
  pendingLinkMs: DAY,
  codeFailures: 5,
  codeFailuresWindowMs: 15 * MINUTE,

  grantIdleMs: 90 * DAY,
  grantWarningMs: 7 * DAY,
  loginMs: 5 * MINUTE,
  approvalMs: 2 * MINUTE,
  /** A replaced approval key starts to work after this. */
  newKeyWaitMs: DAY,

  resultHiddenMs: 2 * HOUR,
  resultDeletedMs: DAY,
  eventsPerAlarm: 60,
  eventsPerRequest: 100,
  bodyBytes: 32_768,
} as const;

/** What a grant allows when the person changes nothing (D9, D24). */
export const DEFAULT_GRANT = {
  mode: 'allow',
  wake_now: true,
  start_min: 5 * 60,
  end_min: 22 * 60,
  now_per_day: LIMITS.nowPerDay,
  alarms_per_day: LIMITS.alarmsPerDay,
  allow_text: true,
  speak_text: false,
  lasts: 'idle_90d',
} as const;
