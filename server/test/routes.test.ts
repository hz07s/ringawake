import { PER_MINUTE } from '../src/front.ts';
import { ROUTES } from '@wake/contract';
import type { Outgoing, RouteName } from '@wake/contract';
import { afterAll, beforeAll, describe, expect, test } from 'vitest';
import type { CallOptions, Client } from '../../tools/src/client.ts';
import type { Phone } from '../../tools/src/phone.ts';
import { sessionText } from '../src/secrets.ts';
import { MINUTE, World } from './support.ts';

/**
 * S31. Eva is linked with nobody. Every route is tried with her session against what belongs to Ana and Beto.
 * `refused`: the error she must get. `own`: it answers, but only with what is hers.
 * A route of the contract that is not here makes this file fail.
 */
interface Victims { ana: Phone; beto: Phone; web: Client; alarm: string; waiting: string; invite: string; secret: string; login: string; notice: string }
type Try = (v: Victims) => CallOptions & ({ refused: string } | { own: true });

const DATE = { date: '2027-01-05', local_time: '09:00' };
const TRIES: Record<RouteName, Try | 'without session'> = {
  createPerson: 'without session',
  startLogin: 'without session',
  claimLogin: 'without session',
  // Whoever holds the code of a login can see and approve it for THEIR account: that is what it is for. Never for that of another.
  seeLogin: (v) => ({ body: { code: v.login }, own: true }),
  approveLogin: (v) => ({ body: { code: v.secret }, approve: true, refused: 'wrong_code_kind' }),

  sync: () => ({ own: true }),
  live: () => ({ refused: 'bad_request' }),
  updateMe: () => ({ body: { name: 'Eva 2' }, own: true }),
  deleteMe: () => ({ refused: 'approval_required' }),
  listDevices: () => ({ own: true }),
  updateDevice: () => ({ body: { ready: true }, own: true }),
  replaceKey: () => ({ body: { approval_key: 'x' }, refused: 'bad_request' }),
  closeDevice: (v) => ({ params: { device: v.beto.device }, refused: 'not_found' }),
  startApproval: () => ({ own: true }),

  createInvite: () => ({ own: true }),
  seeInvite: () => ({ body: { secret: 'AAAA-AAAA' }, refused: 'invalid_code' }),
  acceptInvite: () => ({ body: { secret: 'AAAA-AAAB', grant: null }, refused: 'invalid_code' }),
  renewInvite: (v) => ({ params: { invite: v.invite }, refused: 'not_found' }),
  cancelInvite: (v) => ({ params: { invite: v.invite }, refused: 'not_found' }),

  confirmLink: (v) => ({ params: { person: v.beto.person }, body: { match: 10, grant: null }, refused: 'not_found' }),
  removeLink: (v) => ({ params: { person: v.beto.person }, refused: 'not_found' }),
  seeCard: (v) => ({ params: { person: v.beto.person }, refused: 'not_found' }),
  trustPerson: (v) => ({ params: { person: v.ana.person }, approve: true, refused: 'not_found' }),
  blockPerson: (v) => ({ params: { person: v.beto.person }, refused: 'not_found' }),
  unblockPerson: (v) => ({ params: { person: v.beto.person }, approve: true, refused: 'not_found' }),

  putGrant: (v) => ({ params: { person: v.beto.person }, body: {}, approve: true, refused: 'not_found' }),
  revokeGrant: (v) => ({ params: { person: v.ana.person }, refused: 'not_found' }),
  renewGrant: (v) => ({ params: { person: v.ana.person }, refused: 'not_found' }),
  pausePerson: (v) => ({ params: { person: v.ana.person }, body: { until: null }, refused: 'not_found' }),
  resumePerson: (v) => ({ params: { person: v.ana.person }, approve: true, refused: 'not_found' }),
  pauseAll: () => ({ body: { until: null }, own: true }),
  resumeAll: () => ({ approve: true, own: true }),
  cutAll: () => ({ own: true }),

  // The refusal is inside the answer: see the test below.
  createAlarm: (v) => ({ body: { kind: 'now', request_id: 'eva-eva-eva-eva-1', to: ['0'.repeat(32), v.beto.person.replace(/./, '0')] }, own: true }),
  updateAlarm: (v) => ({ params: { alarm: v.alarm }, body: { base_rev: 1, ...DATE }, refused: 'not_found' }),
  cancelAlarm: (v) => ({ params: { alarm: v.alarm }, refused: 'not_found' }),
  acceptAlarm: (v) => ({ params: { alarm: v.waiting }, approve: true, refused: 'not_found' }),
  declineAlarm: (v) => ({ params: { alarm: v.alarm }, refused: 'not_found' }),
  skipAlarm: (v) => ({ params: { alarm: v.alarm }, body: { date: DATE.date }, refused: 'not_found' }),
  pushEvents: (v) => ({ body: { events: [{ event_id: 'event-made-up-by-eva', alarm: v.alarm, rev: 1, n: 99, at: 1, type: 'awake' }] }, own: true }),
  readNotice: (v) => ({ params: { notice: v.notice }, refused: 'not_found' }),
};

test('S31: a new route without its test with a foreign session makes this fail', () => {
  expect(Object.keys(TRIES).sort()).toEqual(Object.keys(ROUTES).sort());
  for (const [name, route] of Object.entries(ROUTES)) expect(TRIES[name as RouteName] === 'without session', name).toBe(route.auth === 'none');
});

describe('S31', () => {
  let w: World;
  let v: Victims;
  let eva: Phone;
  beforeAll(async () => {
    w = new World();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    eva = await w.person('Eva');
    await w.link(ana, beto, {}, {});
    const make = async (time: string, date = '2026-12-31'): Promise<Outgoing> => (await w.create(ana, beto, { kind: 'at', date, local_time: time }, { text: 'secret text' })).results[0]!.alarm!;
    const [{ alarm }, { alarm: waiting }] = [await make('07:00'), await make('03:00')];
    const { invite, link } = await ana.call<{ invite: string; link: { secret: string } }>('createInvite');
    const { code } = await w.webClient().call<{ code: string }>('startLogin', { body: { kind: 'web', label: 'Firefox' } });
    const web = await w.browserOf(beto);
    v = { ana, beto, web, alarm, waiting, invite, secret: link.secret, login: code, notice: 'a'.repeat(16) };
    await w.advance(MINUTE);
  });
  afterAll(() => w.close());

  const look = async (): Promise<string> => {
    const views = [await v.ana.sync(), await v.beto.sync(), await v.web.sync(), await v.beto.call('listDevices')];
    return JSON.stringify(views, (key, value: unknown) => (key === 'server_time' ? 0 : value));
  };

  for (const [name, route] of Object.entries(ROUTES) as [RouteName, (typeof ROUTES)[RouteName]][]) {
    const attempt = TRIES[name];
    if (attempt === undefined || attempt === 'without session') continue;

    test(`${route.method} ${route.path}: with a foreign session`, async () => {
      const before = await look();
      const { refused, own: _own, ...options } = { refused: null, own: false, ...attempt(v) };
      const response = await eva.raw(name, options);
      const text = await response.text();
      if (refused === null) expect(response.status, text).toBeLessThan(300);
      else expect(JSON.parse(text)).toEqual({ error: refused });
      for (const mine of [v.ana.person, v.ana.device, v.beto.device, v.alarm, v.waiting, v.invite, 'Ana', 'Beto', 'secret text']) expect(text).not.toContain(mine);
      await w.advance(0);
      expect(await look()).toBe(before);
    });

    test(`${route.method} ${route.path}: without a session, or with a false one`, async () => {
      const { refused: _refused, own: _own, approve: _approve, ...options } = { refused: '', own: false, ...attempt(v) };
      const nobody = w.webClient();
      const [person, device, secret] = v.beto.token!.split('.') as [string, string, string];
      const false_ = [
        null, 'nonsense',
        // With the names of Beto and the secret of Eva, and the other way round.
        sessionText({ person, device, secret: eva.token!.split('.')[2]! }), sessionText({ person: eva.person, device: eva.device, secret }),
        sessionText({ person, device: eva.device, secret }), sessionText({ person, device, secret: 'A'.repeat(43) }),
      ];
      for (const token of false_) {
        nobody.token = token;
        const response = await nobody.raw(name, options);
        expect([response.status, await response.json()]).toEqual([401, { error: 'unauthorized' }]);
      }
    });

    if (route.auth === 'android') {
      test(`${route.method} ${route.path}: only from the phone`, async () => {
        const { refused: _refused, own: _own, approve: _approve, ...options } = { refused: '', own: false, ...attempt(v) };
        const response = await v.web.raw(name, options);
        expect(await response.json()).toEqual({ error: 'phone_only' });
      });
    }
  }

  test('asking to wake someone without a link is the same as someone who does not exist', async () => {
    const [real, invented] = await Promise.all([v.beto.person, '0'.repeat(32)].map((to, n) =>
      eva.raw('createAlarm', { body: { kind: 'now', request_id: `eva-eva-eva-eva-2${n}`, to: [to] } }).then((r) => r.text())));
    expect(real!.replace(v.beto.person, '0'.repeat(32))).toBe(invented);
  });

  test('what is not in the contract does not exist', async () => {
    for (const [method, path] of [['GET', '/v1/people'], ['GET', '/v1/incoming'], ['POST', '/v1/passkeys/login'], ['DELETE', '/v1/alarms/..%2f'], ['GET', '/'], ['OPTIONS', '/v1/sync']] as const) {
      const response = await w.server.fetch(new Request(`http://server${path}`, { method, headers: { authorization: `Bearer ${eva.token}` } }));
      expect(response.status, path).toBe(404);
    }
  });

  test('a body that is too large, broken or with unknown fields is refused', async () => {
    const send = (body: string) => w.server.fetch(new Request('http://server/v1/me', { method: 'PATCH', body, headers: { authorization: `Bearer ${eva.token}` } })).then((r) => r.status);
    expect(await send('x'.repeat(40_000))).toBe(413);
    for (const body of ['', '{', '[]', '{"name":""}', '{"name":" \\u0000 "}', '{"zone":"Mars/Base"}', '{"name":"x","admin":true}']) expect(await send(body), body).toBe(400);
  });
});

test('60 requests per minute for each person', async () => {
  const w = new World({ brake: undefined as never });
  const ana = await w.person('Ana');
  let passed = 0;
  for (let n = 0; n < 70; n++) if ((await ana.raw('sync')).status === 200) passed++;
  expect(passed).toBeLessThanOrEqual(PER_MINUTE.person);
  w.time += MINUTE;
  expect((await ana.raw('sync')).status).toBe(200);
  await w.close();
});
