import { z } from 'zod';
import { DEFAULT_GRANT, LIMITS } from './limits.ts';
import { STATE_NAMES } from './states.ts';

/** Requests are strict: an unknown field is an error. Whoever reads answers must ignore the fields it does not know. */
const hex = (chars: number) => z.string().regex(new RegExp(`^[0-9a-f]{${chars}}$`));
export const PersonId = hex(32);
export const AlarmId = hex(32);
export const DeviceId = hex(16);
export const InviteId = hex(16);
export const NoticeId = hex(16);
export const RequestId = z.string().regex(/^[A-Za-z0-9_-]{16,64}$/);
export const EventId = z.string().regex(/^[A-Za-z0-9_-]{16,64}$/);
/** Milliseconds since 1970, UTC. */
export const Instant = z.int().min(0).max(8_640_000_000_000_000);
export const LocalDate = z.string().regex(/^20\d\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/);
export const LocalTime = z.string().regex(/^([01]\d|2[0-3]):[0-5]\d$/);
/** IANA name. The server also checks that it exists. */
export const Zone = z.string().regex(/^[A-Za-z][A-Za-z0-9_+/-]{1,63}$/);

/** Plain text always, never HTML. Control characters and direction overrides are removed by the server. */
const plain = (max: number) => z.string().max(max * 4).refine((s) => [...s].length <= max, { error: `At most ${max} characters` });
export const Name = plain(LIMITS.nameChars).refine((s) => s.trim() !== '');
export const Label = plain(LIMITS.labelChars);
export const AlarmText = plain(LIMITS.textChars);

/** 1 = Monday, 7 = Sunday, in order and without repeats. */
const Weekdays = z.array(z.int().min(1).max(7)).min(1).max(7).refine((d) => d.every((n, i) => i === 0 || n > d[i - 1]!), { error: 'In order and without repeats' });
export const Repeat = z.strictObject({ weekdays: Weekdays });

/** Reserved for later versions. Today only `null` is accepted. */
const Reserved = z.null().optional();

// ---------- Permissions ----------

export const GrantSettings = z.strictObject({
  /** `ask`: every alarm waits until it is accepted, and there is no "wake now". */
  mode: z.enum(['allow', 'ask']).default(DEFAULT_GRANT.mode),
  wake_now: z.boolean().default(DEFAULT_GRANT.wake_now),
  /** Minutes of the local day of whoever receives. From `start_min`, included, to `end_min`, excluded. If start > end it crosses midnight. */
  start_min: z.int().min(0).max(1439).default(DEFAULT_GRANT.start_min),
  end_min: z.int().min(1).max(1440).default(DEFAULT_GRANT.end_min),
  now_per_day: z.int().min(0).max(10).default(DEFAULT_GRANT.now_per_day),
  alarms_per_day: z.int().min(0).max(10).default(DEFAULT_GRANT.alarms_per_day),
  allow_text: z.boolean().default(DEFAULT_GRANT.allow_text),
  /** Read the text of the friend aloud (D10). */
  speak_text: z.boolean().default(DEFAULT_GRANT.speak_text),
  lasts: z.enum(['idle_90d', '24h', '7d']).default(DEFAULT_GRANT.lasts),
}).refine((g) => g.start_min !== g.end_min, { error: 'Empty schedule' });

/** `until: null` = until I remove it. */
export const Pause = z.strictObject({ until: Instant.nullable() });

/** What I allow this person. Only whoever receives sees it. */
export const Grant = z.object({
  settings: GrantSettings,
  granted_at: Instant,
  expires_at: Instant,
  paused: Pause.nullable(),
  /** That person signed in on a new phone: nothing rings until I say "yes, it is them" (S38). */
  suspended: z.boolean(),
  /** False while my phone has not applied the last change. */
  on_phone: z.boolean(),
});

/** What this person allows me. It does NOT change when they pause, revoke, block or let it expire (S19). */
export const Terms = z.object({
  mode: z.enum(['allow', 'ask']),
  wake_now: z.boolean(),
  start_min: z.int(),
  end_min: z.int(),
  now_per_day: z.int(),
  alarms_per_day: z.int(),
  allow_text: z.boolean(),
});

export const Link = z.object({
  person: PersonId,
  /** The name they had when linking. It is never updated, so nobody can pose as another (S14). */
  name: z.string(),
  /** `confirm_here`: this person must choose the number. `waiting_other`: the other one must. */
  state: z.enum(['confirm_here', 'waiting_other', 'active']),
  since: Instant,
  /** Only with `waiting_other`: the number to tell the other person. */
  match: z.int().nullable(),
  /** Only with `confirm_here`: choose the one that the other person says. */
  match_options: z.array(z.int()).nullable(),
  they_allow: Terms.nullable(),
  i_allow: Grant.nullable(),
});

// ---------- Accounts and sessions ----------

export const Push = z.strictObject({ kind: z.enum(['fid', 'token']), id: z.string().regex(/^[A-Za-z0-9_:.%-]{8,512}$/) });
/** X.509 SubjectPublicKeyInfo of an EC P-256 key, in base64: `publicKey.encoded` on Android. */
export const PublicKey = z.string().regex(/^[A-Za-z0-9+/]{100,200}={0,2}$/);

const android = { kind: z.literal('android'), label: Label, zone: Zone, approval_key: PublicKey.nullable(), push: Push.nullable() };
const web = { kind: z.literal('web'), label: Label, zone: Zone };

export const CreatePerson = z.discriminatedUnion('kind', [
  z.strictObject({ ...android, name: Name }),
  z.strictObject({ ...web, name: Name }),
]);
/** `token` only for Android; the web gets an `HttpOnly` cookie. */
export const SessionOpened = z.object({ person: PersonId, device: DeviceId, token: z.string().nullable(), server_time: Instant });

export const StartLogin = z.strictObject({ kind: z.enum(['web', 'android']), label: Label });
/** `code` is shown as a QR to the phone that already has the account. `claim` never leaves the device that asks. */
export const LoginStarted = z.object({ code: z.string(), claim: z.string(), expires_at: Instant });
const Secret = z.string().regex(/^[A-Za-z0-9_ -]{4,64}$/);
export const LoginCode = z.strictObject({ code: Secret });
export const LoginSeen = z.object({ kind: z.enum(['web', 'android']), label: z.string(), expires_at: Instant });
export const ClaimLogin = z.discriminatedUnion('kind', [
  z.strictObject({ ...android, code: Secret, claim: z.string().max(64) }),
  z.strictObject({ ...web, code: Secret, claim: z.string().max(64) }),
]);
export const LoginResult = z.discriminatedUnion('status', [
  z.object({ status: z.literal('waiting') }),
  z.object({ status: z.literal('opened'), session: SessionOpened }),
]);

/**
 * When whoever set an alarm that repeats learns that it is no longer available, or that it is again (D57). `at_once` shares more,
 * so it is only accepted with the fingerprint, on the phone that rings; `later` never needs it.
 */
export const RepeatChanges = z.enum(['later', 'at_once']);
export const UpdateMe = z.strictObject({ name: Name.optional(), zone: Zone.optional(), now_total_per_day: z.int().min(0).max(20).optional(), repeat_changes: RepeatChanges.optional() });
export const Me = z.object({
  person: PersonId,
  name: z.string(),
  zone: z.string(),
  device: DeviceId,
  /** The phone that rings. Null: this account cannot be woken up. */
  ringer: DeviceId.nullable(),
  paused: Pause.nullable(),
  now_total_per_day: z.int(),
  /** Only this person sees it: nobody else can know which one was chosen. */
  repeat_changes: RepeatChanges,
});

export const Device = z.object({
  device: DeviceId,
  kind: z.enum(['android', 'web']),
  label: z.string(),
  created_at: Instant,
  this_one: z.boolean(),
  rings: z.boolean(),
});
export const DeviceList = z.object({ devices: z.array(Device) });
/** `ready`: the phone has every permission it needs to ring. The reason stays on the phone. */
export const UpdateDevice = z.strictObject({ push: Push.nullable().optional(), ready: z.boolean().optional(), zone: Zone.optional() });
export const ReplaceKey = z.strictObject({ approval_key: PublicKey });
export const KeyReplaced = z.object({ works_from: Instant });
export const Challenge = z.object({ nonce: z.string(), expires_at: Instant });

// ---------- Linking ----------

const Timed = z.object({ secret: z.string(), expires_at: Instant });
export const Invite = z.object({ invite: InviteId, expires_at: Instant, qr: Timed, code: Timed, link: Timed });
export const RenewedQr = z.object({ qr: Timed });
export const InviteSecret = z.strictObject({ secret: Secret });
export const InviteSeen = z.object({ name: z.string(), expires_at: Instant });
/** `grant` = what the person of the invitation will be able to do on THIS phone. Null: nothing. */
export const AcceptInvite = z.strictObject({ secret: Secret, grant: GrantSettings.nullable() });
export const ConfirmLink = z.strictObject({ match: z.int().min(10).max(99), grant: GrantSettings.nullable() });
export const LinkAnswer = z.object({ link: Link });
export const LinkCard = z.object({
  /** The phone gave a signal lately and has what it needs to ring. It does NOT change with a pause, a revocation or a block. */
  ready: z.boolean(),
  now_left: z.int(),
});

// ---------- Alarms ----------

const when = { date: LocalDate, local_time: LocalTime };
const common = { request_id: RequestId, to: z.array(PersonId).min(1).max(LIMITS.recipients), text: AlarmText.nullable().optional(), voice: Reserved };
export const CreateAlarm = z.discriminatedUnion('kind', [
  z.strictObject({ ...common, kind: z.literal('now') }),
  /** Date and time of whoever receives. */
  /** With `repeat`, `date` is the first day that counts, and each one has to be accepted on the phone. */
  z.strictObject({ ...common, kind: z.literal('at'), ...when, repeat: Repeat.nullable().optional() }),
]);
/** `text` absent keeps the current one; null removes it. `repeat` absent keeps the days. One that does not repeat cannot start to, nor the other way round. */
export const UpdateAlarm = z.strictObject({ base_rev: z.int().min(1), ...when, text: AlarmText.nullable().optional(), repeat: Repeat.nullable().optional() });

/** Only the reasons that the person can already see on the card of the friend. The rest is `unavailable` with null. */
export const RefusalReason = z.enum(['outside_schedule', 'limit_reached', 'too_soon', 'too_close', 'in_past']);
export const AlarmStateName = z.enum(STATE_NAMES);

export const Outgoing = z.object({
  alarm: AlarmId,
  group: AlarmId.nullable(),
  to: PersonId,
  kind: z.enum(['now', 'at']),
  rev: z.int(),
  date: LocalDate.nullable(),
  local_time: LocalTime.nullable(),
  /** The instant it was asked for. Not the one at which anything happened. */
  at: Instant,
  has_text: z.boolean(),
  state: AlarmStateName,
  /** With it, `at` is only the first time, and `state` speaks of the whole repetition, never of a day. `until`: it ends by itself. */
  repeat: z.object({ weekdays: Weekdays, until: Instant }).nullable(),
});
export const CreateResult = z.object({ to: PersonId, alarm: Outgoing.nullable(), state: AlarmStateName, reason: RefusalReason.nullable() });
export const CreatedAlarms = z.object({ group: AlarmId.nullable(), results: z.array(CreateResult), server_time: Instant });
export const OutgoingAnswer = z.object({ alarm: Outgoing });

export const Incoming = z.object({
  alarm: AlarmId,
  from: PersonId,
  rev: z.int(),
  /** `ring`: keep it and ring. `ask`: show it and wait for the answer. `remove`: delete it and confirm with `cancelled`. */
  action: z.enum(['ring', 'ask', 'remove']),
  kind: z.enum(['now', 'at']),
  date: LocalDate.nullable(),
  local_time: LocalTime.nullable(),
  /** With `repeat`, the first time. The phone calculates the next ones (contract/vectors/repeat.json). */
  at: Instant,
  /** It never starts from then on. With `repeat`, the end of the repetition; each time has its own `startWindowMs`. */
  expires_at: Instant,
  /** `skip`: a local day that does not ring. It can change without a new `rev`. */
  repeat: z.object({ weekdays: Weekdays, skip: LocalDate.nullable() }).nullable(),
  /** Accepted one by one: it may ring outside the schedule. */
  accepted: z.boolean(),
  has_text: z.boolean(),
  /** Only for the phone that rings, and only until it confirms that it has it. */
  text: z.string().nullable(),
});

/** Only the next time of one that repeats. `null`: it rings after all, which is allowing more. Whoever set it is not told. */
export const SkipNext = z.strictObject({ date: LocalDate.nullable() });

// ---------- From the phone ----------

const event = {
  event_id: EventId,
  alarm: AlarmId,
  rev: z.int().min(1),
  /** Counter of this alarm on this phone: 1, 2, 3… It survives restarts. It gives the order, not the clock. */
  n: z.int().min(1).max(100_000),
  /** When it happened, with the clock already corrected. */
  at: Instant,
};
/** Of one that repeats, the phone only sends `stored`, `refused` and `cancelled`, about the whole repetition. */
export const PhoneEvent = z.discriminatedUnion('type', [
  /** Written to disk AND scheduled in the system, in that order. */
  z.strictObject({ ...event, type: z.literal('stored'), scheduled_for: Instant }),
  /** The sound is already playing. `until`: when this round ends. */
  z.strictObject({ ...event, type: z.literal('ringing'), until: Instant }),
  /** Silence between rounds. `until`: when it rings again. */
  z.strictObject({ ...event, type: z.literal('round_ended'), until: Instant }),
  z.strictObject({ ...event, type: z.literal('stopped') }),
  z.strictObject({ ...event, type: z.literal('awake') }),
  z.strictObject({ ...event, type: z.literal('no_answer') }),
  z.strictObject({ ...event, type: z.literal('not_rung'), reason: z.enum(['powered_off', 'total_silence', 'missing_permission', 'in_call', 'other']) }),
  /** The phone checked the permission on its own and said no (S2). */
  z.strictObject({ ...event, type: z.literal('refused'), reason: z.enum(['no_permission', 'paused', 'outside_schedule', 'limit', 'expired']) }),
  /** It is no longer on the phone and will not ring. */
  z.strictObject({ ...event, type: z.literal('cancelled') }),
]);
/** `applied`: the `seq` of the last snapshot that the phone wrote to disk. */
export const PushEvents = z.strictObject({ events: z.array(PhoneEvent).max(LIMITS.eventsPerRequest), applied: z.int().min(0).optional() });
export const EventsTaken = z.object({ taken: z.array(EventId), server_time: Instant });

// ---------- Synchronization ----------

export const Notice = z.object({
  notice: NoticeId,
  /**
   * For whoever sets alarms: `will_not_ring`, `not_stored_yet`, `still_waiting`, and `repeat_ending` 3 days before a repetition ends.
   * For whoever receives: `grant_expiring`, `person_changed_phone`.
   */
  kind: z.enum(['will_not_ring', 'not_stored_yet', 'still_waiting', 'repeat_ending', 'grant_expiring', 'person_changed_phone']),
  person: PersonId,
  alarm: AlarmId.nullable(),
  created_at: Instant,
});
export const PendingInvite = z.object({ invite: InviteId, expires_at: Instant });
export const Blocked = z.object({ person: PersonId, name: z.string(), since: Instant });

/** The complete state for this device: whatever is not here no longer exists. */
export const Snapshot = z.object({
  server_time: Instant,
  seq: z.int(),
  me: Me,
  links: z.array(Link),
  blocked: z.array(Blocked),
  invites: z.array(PendingInvite),
  incoming: z.array(Incoming),
  outgoing: z.array(Outgoing),
  notices: z.array(Notice),
});

export const LiveMessage = z.discriminatedUnion('type', [
  /** Something else changed: ask for `GET /v1/sync`. */
  z.object({ type: z.literal('sync'), seq: z.int() }),
  z.object({ type: z.literal('outgoing'), alarm: Outgoing }),
]);

// ---------- To the phone, through FCM. The values of `data` are always text ----------

const digits = z.string().regex(/^\d+$/);
const message = { v: z.literal('1'), seq: digits, server_time: digits };
export const PushMessage = z.discriminatedUnion('type', [
  /** Everything needed to ring without another request. No names, no text (D7). `sender` and not `from`, which FCM reserves. */
  z.object({
    ...message, type: z.literal('alarm'), alarm: AlarmId, rev: digits, sender: PersonId, kind: z.enum(['now', 'at']), at: digits, expires_at: digits,
    date: LocalDate.optional(), local_time: LocalTime.optional(), accepted: z.enum(['0', '1']), has_text: z.enum(['0', '1']),
    /** Only if it repeats: `1,3,5`. */
    weekdays: z.string().regex(/^[1-7](,[1-7])*$/).optional(), skip: LocalDate.optional(),
  }),
  /** Delete it, stop it if it rings, and confirm with `cancelled`. */
  z.object({ ...message, type: z.literal('remove'), alarm: AlarmId, rev: digits, expires_at: digits }),
  /** Permissions, links or a proposed alarm changed: ask for `GET /v1/sync`. */
  z.object({ ...message, type: z.literal('sync') }),
  /** For whoever set the alarm. */
  z.object({ ...message, type: z.literal('status'), alarm: AlarmId, state: AlarmStateName }),
  z.object({ ...message, type: z.literal('notice'), notice: NoticeId, kind: Notice.shape.kind, person: PersonId }),
]);
/** The states that reach whoever set the alarm with the app closed. */
export const PUSHED_STATES = ['awake', 'no_answer', 'late', 'not_delivered', 'unconfirmed', 'not_rung'] as const;

// ---------- Errors ----------

export const ERROR_CODES = {
  bad_request: 400, wrong_code_kind: 400, own_invite: 400, wrong_match: 400,
  unauthorized: 401,
  forbidden: 403, signup_closed: 403, phone_only: 403, approval_required: 403, approval_invalid: 403,
  not_found: 404, invalid_code: 404,
  conflict: 409, finished: 409, already_linked: 409, unavailable: 409,
  outside_schedule: 409, too_soon: 409, too_close: 409, in_past: 409, limit_reached: 409,
  /** It repeats and was accepted as it is: to change it, another one has to be set. */
  needs_acceptance: 409,
  too_large: 413,
  rate_limited: 429, too_many_attempts: 429,
  internal: 500, try_again: 503,
} as const;
export type ErrorCode = keyof typeof ERROR_CODES;
/** `alarm` only with `conflict`: the current version. */
export const ApiError = z.object({ error: z.enum(Object.keys(ERROR_CODES) as [ErrorCode, ...ErrorCode[]]), alarm: Outgoing.optional() });
export const Ok = z.object({ ok: z.literal(true) });

export type GrantSettings = z.infer<typeof GrantSettings>;
export type Grant = z.infer<typeof Grant>;
export type Terms = z.infer<typeof Terms>;
export type Link = z.infer<typeof Link>;
export type Me = z.infer<typeof Me>;
export type Outgoing = z.infer<typeof Outgoing>;
export type Incoming = z.infer<typeof Incoming>;
export type PhoneEvent = z.infer<typeof PhoneEvent>;
export type Notice = z.infer<typeof Notice>;
export type Snapshot = z.infer<typeof Snapshot>;
export type LiveMessage = z.infer<typeof LiveMessage>;
export type PushMessage = z.infer<typeof PushMessage>;
export type RefusalReason = z.infer<typeof RefusalReason>;
export type CreateAlarm = z.infer<typeof CreateAlarm>;
export type CreatedAlarms = z.infer<typeof CreatedAlarms>;
export type Push = z.infer<typeof Push>;
export type SessionOpened = z.infer<typeof SessionOpened>;
