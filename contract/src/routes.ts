import type { z } from 'zod';
import * as s from './schemas.ts';

export interface Route {
  method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  /** `:person`, `:alarm`, `:device`, `:invite` and `:notice` are identifiers. */
  path: string;
  /** `android`: a web session gets `phone_only`. */
  auth: 'none' | 'session' | 'android';
  /** Fingerprint or PIN on the phone that rings (S3). `widening`: only when the change allows more than before. */
  approval?: 'always' | 'widening';
  body?: z.ZodType;
  answer: z.ZodType;
}

/** The whole API. The server only answers these routes, and a test requires each one to be tried with a foreign session. */
export const ROUTES = {
  createPerson: { method: 'POST', path: '/v1/people', auth: 'none', body: s.CreatePerson, answer: s.SessionOpened },
  startLogin: { method: 'POST', path: '/v1/logins', auth: 'none', body: s.StartLogin, answer: s.LoginStarted },
  claimLogin: { method: 'POST', path: '/v1/logins/claim', auth: 'none', body: s.ClaimLogin, answer: s.LoginResult },
  seeLogin: { method: 'POST', path: '/v1/logins/inspect', auth: 'session', body: s.LoginCode, answer: s.LoginSeen },
  approveLogin: { method: 'POST', path: '/v1/logins/approve', auth: 'session', approval: 'always', body: s.LoginCode, answer: s.Ok },

  sync: { method: 'GET', path: '/v1/sync', auth: 'session', answer: s.Snapshot },
  live: { method: 'GET', path: '/v1/live', auth: 'session', answer: s.LiveMessage },
  updateMe: { method: 'PATCH', path: '/v1/me', auth: 'session', approval: 'widening', body: s.UpdateMe, answer: s.Ok },
  deleteMe: { method: 'DELETE', path: '/v1/me', auth: 'session', approval: 'always', answer: s.Ok },
  listDevices: { method: 'GET', path: '/v1/devices', auth: 'session', answer: s.DeviceList },
  updateDevice: { method: 'PUT', path: '/v1/devices/me', auth: 'android', body: s.UpdateDevice, answer: s.Ok },
  replaceKey: { method: 'PUT', path: '/v1/devices/me/approval-key', auth: 'android', body: s.ReplaceKey, answer: s.KeyReplaced },
  closeDevice: { method: 'DELETE', path: '/v1/devices/:device', auth: 'session', answer: s.Ok },
  startApproval: { method: 'POST', path: '/v1/approvals', auth: 'android', answer: s.Challenge },

  createInvite: { method: 'POST', path: '/v1/invites', auth: 'session', answer: s.Invite },
  seeInvite: { method: 'POST', path: '/v1/invites/open', auth: 'session', body: s.InviteSecret, answer: s.InviteSeen },
  acceptInvite: { method: 'POST', path: '/v1/invites/accept', auth: 'session', approval: 'widening', body: s.AcceptInvite, answer: s.LinkAnswer },
  renewInvite: { method: 'POST', path: '/v1/invites/:invite/renew', auth: 'session', answer: s.RenewedQr },
  cancelInvite: { method: 'DELETE', path: '/v1/invites/:invite', auth: 'session', answer: s.Ok },

  confirmLink: { method: 'POST', path: '/v1/links/:person/confirm', auth: 'session', approval: 'widening', body: s.ConfirmLink, answer: s.LinkAnswer },
  removeLink: { method: 'DELETE', path: '/v1/links/:person', auth: 'session', answer: s.Ok },
  seeCard: { method: 'GET', path: '/v1/links/:person/card', auth: 'session', answer: s.LinkCard },
  trustPerson: { method: 'POST', path: '/v1/links/:person/trust', auth: 'android', approval: 'always', answer: s.LinkAnswer },
  blockPerson: { method: 'POST', path: '/v1/links/:person/block', auth: 'session', answer: s.Ok },
  /** Also from the web if the account has no phone: nobody can wake it, so it shares nothing (D63). */
  unblockPerson: { method: 'DELETE', path: '/v1/blocks/:person', auth: 'session', approval: 'always', answer: s.Ok },

  putGrant: { method: 'PUT', path: '/v1/links/:person/grant', auth: 'session', approval: 'widening', body: s.GrantSettings, answer: s.LinkAnswer },
  revokeGrant: { method: 'DELETE', path: '/v1/links/:person/grant', auth: 'session', answer: s.Ok },
  renewGrant: { method: 'POST', path: '/v1/links/:person/grant/renew', auth: 'android', answer: s.LinkAnswer },
  pausePerson: { method: 'POST', path: '/v1/links/:person/pause', auth: 'session', body: s.Pause, answer: s.Ok },
  resumePerson: { method: 'POST', path: '/v1/links/:person/resume', auth: 'android', approval: 'always', answer: s.Ok },
  pauseAll: { method: 'POST', path: '/v1/pause', auth: 'session', body: s.Pause, answer: s.Ok },
  resumeAll: { method: 'POST', path: '/v1/resume', auth: 'android', approval: 'always', answer: s.Ok },
  cutAll: { method: 'POST', path: '/v1/cut-all', auth: 'session', answer: s.Ok },

  createAlarm: { method: 'POST', path: '/v1/alarms', auth: 'session', body: s.CreateAlarm, answer: s.CreatedAlarms },
  updateAlarm: { method: 'PATCH', path: '/v1/alarms/:alarm', auth: 'session', body: s.UpdateAlarm, answer: s.OutgoingAnswer },
  cancelAlarm: { method: 'DELETE', path: '/v1/alarms/:alarm', auth: 'session', answer: s.OutgoingAnswer },
  acceptAlarm: { method: 'POST', path: '/v1/incoming/:alarm/accept', auth: 'android', approval: 'always', answer: s.Ok },
  declineAlarm: { method: 'POST', path: '/v1/incoming/:alarm/decline', auth: 'session', answer: s.Ok },
  skipAlarm: { method: 'PUT', path: '/v1/incoming/:alarm/skip', auth: 'session', approval: 'widening', body: s.SkipNext, answer: s.Ok },
  pushEvents: { method: 'POST', path: '/v1/events', auth: 'android', body: s.PushEvents, answer: s.EventsTaken },
  readNotice: { method: 'DELETE', path: '/v1/notices/:notice', auth: 'session', answer: s.Ok },
} as const satisfies Record<string, Route>;

export type RouteName = keyof typeof ROUTES;

/** Not built yet. The names are taken so that nobody uses them for something else. */
export const RESERVED_PATHS = ['/v1/passkeys/register', '/v1/passkeys/register/finish', '/v1/passkeys/login', '/v1/passkeys/login/finish'] as const;

const PATTERNS = (Object.entries(ROUTES) as [RouteName, Route][]).map(([name, route]) => ({
  name, route, pattern: new RegExp(`^${route.path.replace(/:(\w+)/g, (_, key: string) => `(?<${key}>[0-9a-f]{16,32})`)}$`),
}));

/** Fixed paths come first in ROUTES only by chance, so identifiers are hexadecimal and never match a word like `open`. */
export function matchRoute(method: string, path: string): { name: RouteName; route: Route; params: Record<string, string> } | null {
  for (const { name, route, pattern } of PATTERNS) {
    if (route.method !== method) continue;
    const match = pattern.exec(path);
    if (match) return { name, route, params: { ...match.groups } };
  }
  return null;
}
