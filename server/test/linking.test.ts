import type { CreatedAlarms, Link } from '@wake/contract';
import { LIMITS } from '@wake/contract';
import { afterEach, describe, expect, test } from 'vitest';
import { Refusal } from '../../tools/src/client.ts';
import type { Client } from '../../tools/src/client.ts';
import { DAY, HOUR, MINUTE, SECOND, World } from './support.ts';

let world: World;
const start = (o?: ConstructorParameters<typeof World>[0]): World => (world = new World(o));
afterEach(() => world.close());

type Timed = { secret: string; expires_at: number };
type Invite = { invite: string; qr: Timed; code: Timed; link: Timed };
const invite = (who: Client) => who.call<Invite>('createInvite');
const see = (who: Client, secret: string) => who.call<{ name: string }>('seeInvite', { body: { secret } });
const accept = (who: Client, secret: string) => who.call<{ link: Link }>('acceptInvite', { body: { secret, grant: null } });
const codeOf = async (work: Promise<unknown>): Promise<{ status: number; body: unknown }> => {
  try {
    await work;
  } catch (error) {
    if (error instanceof Refusal) return { status: error.status, body: error.body };
    throw error;
  }
  throw new Error('It was accepted');
};

describe('S10: an invitation serves once', () => {
  test('10 minutes the QR, 1 hour the code and 24 hours the link (D20)', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { qr, code, link } = await invite(ana);
    expect([qr, code, link].map((s) => s.expires_at - w.time)).toEqual([10 * MINUTE, HOUR, DAY]);
    expect(code.secret).toMatch(/^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$/);
    // Typed as people type.
    expect((await see(beto, ` ${code.secret.toLowerCase().replace('-', ' ')} `)).name).toBe('Ana');
    for (const { secret, expires_at: end } of [qr, code, link]) {
      w.time = end - 1;
      expect((await see(beto, secret)).name).toBe('Ana');
      w.time = end;
      await expect(see(beto, secret)).rejects.toThrow('invalid_code');
    }
  });

  test('used, expired, cancelled and invented give the same error', async () => {
    const w = start();
    const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
    const used = await invite(ana);
    await accept(carla, used.link.secret);
    const cancelled = await invite(ana);
    await ana.call('cancelInvite', { params: { invite: cancelled.invite } });
    const expired = await invite(ana);
    w.time += DAY;
    const answers = [];
    // The code and the QR of the used one are also spent.
    for (const secret of [used.link.secret, cancelled.link.secret, expired.link.secret, 'f_AAAAAAAAAAAAAAAAAAAAAA']) answers.push(await codeOf(accept(beto, secret)));
    expect(new Set(answers.map((a) => JSON.stringify(a)))).toEqual(new Set([JSON.stringify({ status: 404, body: { error: 'invalid_code' } })]));
  });

  test('using one of its three forms spends all of them, and of two simultaneous uses one wins', async () => {
    const w = start();
    const [ana, beto, carla] = [await w.person('Ana'), await w.person('Beto'), await w.person('Carla')];
    const { qr, code, link } = await invite(ana);
    const results = await Promise.allSettled([accept(beto, qr.secret), accept(carla, code.secret)]);
    expect(results.map((r) => r.status).sort()).toEqual(['fulfilled', 'rejected']);
    await expect(accept(await w.person('Dino'), link.secret)).rejects.toThrow('invalid_code');
  });

  test('the QR is renewed without spending the invitation; 5 pending and 10 an hour', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const first = await invite(ana);
    w.time += 10 * MINUTE;
    const { qr } = await ana.call<{ qr: Timed }>('renewInvite', { params: { invite: first.invite } });
    expect((await see(beto, qr.secret)).name).toBe('Ana');
    for (let n = 1; n < 5; n++) await invite(ana);
    await expect(invite(ana)).rejects.toThrow('limit_reached');
    for (let n = 0; n < 5; n++) {
      const [{ invite: id }] = (await ana.sync()).invites as unknown as [{ invite: string }];
      await ana.call('cancelInvite', { params: { invite: id } });
      await invite(ana);
    }
    const [{ invite: id }] = (await ana.sync()).invites as unknown as [{ invite: string }];
    await ana.call('cancelInvite', { params: { invite: id } });
    await expect(invite(ana)).rejects.toThrow('rate_limited');
  });
});

describe('S11: nothing is active until both confirm', () => {
  test('accepted only by one, neither can wake the other', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { link } = await invite(ana);
    const { link: mine } = await beto.call<{ link: Link }>('acceptInvite', { body: { secret: link.secret, grant: {} }, approve: true });
    expect([mine.state, mine.i_allow]).toEqual(['waiting_other', null]);
    for (const [from, to] of [[ana, beto], [beto, ana]] as const) expect((await w.create(from, to)).results[0]!.state).toBe('unavailable');
    const [theirs] = (await ana.sync()).links;
    expect(theirs).toMatchObject({ state: 'confirm_here', match: null, they_allow: null });
    expect(theirs!.match_options).toContain(mine.match);
    await ana.call('confirmLink', { params: { person: beto.person }, body: { match: mine.match, grant: null } });
    await w.advance(SECOND);
    expect((await w.create(ana, beto)).results[0]!.state).toBe('sent');
    expect((await w.create(beto, ana)).results[0]!.state).toBe('unavailable');
  });

  test('S16: a wrong number cancels everything', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { link: mine } = await accept(beto, (await invite(ana)).link.secret);
    const { match_options: options } = (await ana.sync()).links[0]!;
    expect(new Set(options).size).toBe(3);
    const wrong = options!.find((o) => o !== mine.match)!;
    const params = { person: beto.person };
    await expect(ana.call('confirmLink', { params, body: { match: wrong, grant: null } })).rejects.toThrow('wrong_match');
    await expect(ana.call('confirmLink', { params, body: { match: mine.match, grant: null } })).rejects.toThrow('not_found');
    await w.advance(SECOND);
    expect([(await ana.sync()).links, (await beto.sync()).links]).toEqual([[], []]);
  });

  test('without confirmation it is forgotten in a day; linking again after unlinking works', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    await accept(beto, (await invite(ana)).link.secret);
    await w.advance(DAY);
    expect([(await ana.sync()).links, (await beto.sync()).links]).toEqual([[], []]);
    await w.link(ana, beto);
    await beto.call('removeLink', { params: { person: ana.person } });
    // Ana is not told: she still has it on her list (S19).
    expect((await ana.sync()).links).toHaveLength(1);
    await w.link(ana, beto);
    expect((await w.create(ana, beto)).results[0]!.state).toBe('sent');
    expect(await codeOf(accept(beto, (await invite(ana)).link.secret))).toEqual({ status: 409, body: { error: 'already_linked' } });
  });
});

describe('S12: 5 failed codes in 15 minutes', () => {
  const bad = (n: number) => `AAAA-AAA${n}`;
  test('the sixth attempt of the account fails even with the right code, and later it works', async () => {
    const w = start();
    const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
    const { code } = await invite(ana);
    for (let n = 0; n < 5; n++) {
      // Another address each time: the account is what counts.
      w.addresses.set(beto, `10.0.${n}.1`);
      // A good one in the middle does not erase the bad ones.
      await see(beto, code.secret);
      await expect(see(beto, bad(n))).rejects.toThrow('invalid_code');
    }
    w.addresses.set(beto, '10.0.9.1');
    expect(await codeOf(see(beto, code.secret))).toEqual({ status: 429, body: { error: 'too_many_attempts' } });
    w.time += LIMITS.codeFailuresWindowMs;
    expect((await see(beto, code.secret)).name).toBe('Ana');
  });

  test('and by address, even if each attempt comes from a new account', async () => {
    const w = start();
    const ana = await w.person('Ana');
    w.addresses.set(ana, '10.1.1.1');
    const { code } = await invite(ana);
    for (let n = 0; n < 5; n++) await expect(see(await w.person(`Thief ${n}`), bad(n))).rejects.toThrow('invalid_code');
    const last = await w.person('Thief 6');
    await expect(see(last, code.secret)).rejects.toThrow('too_many_attempts');
    w.addresses.set(last, '10.2.2.2');
    expect((await see(last, code.secret)).name).toBe('Ana');
  });

  test('simultaneous attempts do not sneak in', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const results = await Promise.all(Array.from({ length: 12 }, (_, n) => codeOf(see(beto, `AAAA-AA${String(n).padStart(2, '0')}`))));
    expect(results.filter((r) => r.status === 404)).toHaveLength(5);
    expect(results.filter((r) => r.status === 429)).toHaveLength(7);
  });
});

test('S13: the code of a friend and the one of the web are not interchangeable, and looking accepts nothing', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  const { link, qr, code } = await invite(ana);
  const web = w.webClient();
  const { code: opening, claim } = await web.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'web', label: 'Firefox' } });
    const login = { code: opening, claim };
  await expect(see(beto, login.code)).rejects.toThrow('wrong_code_kind');
  await expect(accept(beto, login.code)).rejects.toThrow('wrong_code_kind');
  for (const { secret } of [link, qr, code]) {
    await expect(beto.call('seeLogin', { body: { code: secret } })).rejects.toThrow('wrong_code_kind');
    await expect(beto.call('approveLogin', { body: { code: secret }, approve: true })).rejects.toThrow('wrong_code_kind');
    await see(beto, secret);
  }
  expect([(await ana.sync()).links, (await beto.sync()).links]).toEqual([[], []]);
  expect((await ana.sync()).invites).toHaveLength(1);
  expect(await beto.call('seeLogin', { body: { code: login.code } })).toMatchObject({ kind: 'web', label: 'Firefox' });
  expect(await web.call('claimLogin', { body: { kind: 'web', label: 'Firefox', zone: 'America/Lima', ...login } })).toEqual({ status: 'waiting' });
});

test('S14: changing one own name does not change the one that the friend sees', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  await ana.call('updateMe', { body: { name: 'Mum' } });
  await w.create(ana, beto);
  await w.advance(SECOND);
  expect((await beto.sync()).links[0]!.name).toBe('Ana');
  expect(JSON.stringify(await beto.sync())).not.toContain('Mum');
});

describe('S36: web session', () => {
  test('protected cookie, and the token is never given to the page', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const web = w.webClient();
    const { code: opening, claim } = await web.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'web', label: 'Firefox' } });
    const login = { code: opening, claim };
    await beto.call('approveLogin', { body: { code: login.code }, approve: true });
    const response = await web.raw('claimLogin', { body: { kind: 'web', label: 'Firefox', zone: 'America/Lima', ...login } });
    const cookie = response.headers.get('set-cookie')!;
    expect(cookie).toMatch(/^__Host-wake=[^;]+; Path=\/; Max-Age=43200; Secure; HttpOnly; SameSite=Strict$/);
    const text = await response.text();
    expect(JSON.parse(text)).toMatchObject({ status: 'opened', session: { token: null } });
    expect(text).not.toContain(/=([^;]+)/.exec(cookie)![1]);
    expect(response.headers.get('cache-control')).toBe('no-store');
  });

  test('another page, or none, cannot use the cookie', async () => {
    const w = start();
    const web = await w.webPerson('Ana');
    for (const origin of ['https://evil.test', 'null']) await expect(Object.assign(w.webClient(), { cookie: web.cookie, origin }).sync()).rejects.toThrow('forbidden');
    const naked = Object.assign(w.webClient(), { cookie: web.cookie, origin: null });
    await expect(naked.call('pauseAll', { body: { until: null } })).rejects.toThrow('forbidden');
    await expect(naked.call('live')).rejects.toThrow('forbidden');
  });

  test('12 hours without use and 7 days in total', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const idle = await w.browserOf(beto);
    w.time += 12 * HOUR - 1;
    await idle.sync();
    w.time += 12 * HOUR;
    await expect(idle.sync()).rejects.toThrow('unauthorized');
    const busy = await w.browserOf(beto);
    for (let hours = 0; hours < 7 * 24 - 6; hours += 6) {
      w.time += 6 * HOUR;
      await busy.sync();
    }
    w.time += 6 * HOUR;
    await expect(busy.sync()).rejects.toThrow('unauthorized');
  });

  test('the phone sees the sessions and closes them: the next request fails and the open channel is cut', async () => {
    const w = start();
    const beto = await w.person('Beto');
    const web = await w.browserOf(beto);
    const [heard, own] = [w.live(web), w.live(beto)];
    const { devices } = await beto.call<{ devices: { device: string; kind: string; rings: boolean; this_one: boolean }[] }>('listDevices');
    expect(devices.map((d) => [d.kind, d.rings, d.this_one]).sort()).toEqual([['android', true, true], ['web', false, false]]);
    await beto.call('closeDevice', { params: { device: web.device } });
    await expect(web.sync()).rejects.toThrow('unauthorized');
    // Only that one. The closing code is what tells the page to ask for a session again.
    expect(w.cut).toEqual([[web.device, 4001]]);
    expect([heard.length, own.length > 0]).toEqual([0, true]);
  });

  test('someone with only the web keeps the account without a phone, and can leave', async () => {
    const w = start();
    const web = await w.webPerson('Ana');
    await w.advance(30 * DAY);
    expect((await web.sync()).me.ringer).toBeNull();
    const response = await web.raw('closeDevice', { params: { device: web.device } });
    expect(response.headers.get('set-cookie')).toContain('Max-Age=0');
  });
});

test('whoever invited learns with the app closed that a friend accepted', async () => {
  const w = start();
  const [ana, beto, eva] = [await w.person('Ana'), await w.person('Beto'), await w.person('Eva')];
  const { link } = await invite(ana);
  await w.advance(0);
  const before = w.pushesTo(ana, 'sync').length;
  await accept(beto, link.secret);
  await w.advance(0);
  expect(w.pushesTo(ana, 'sync')).toHaveLength(before + 1);
  expect((await ana.sync()).links).toMatchObject([{ name: 'Beto', state: 'confirm_here' }]);
  // A used invitation tells nothing to anybody.
  expect(await codeOf(accept(eva, link.secret))).toMatchObject({ status: 404, body: { error: 'invalid_code' } });
  await w.advance(0);
  expect(w.pushesTo(ana, 'sync')).toHaveLength(before + 1);
});

test('S35: closing the session of the phone removes its address, and nothing else rings there', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  await w.create(ana, beto, { kind: 'at', date: '2026-12-30', local_time: '08:00' });
  await w.advance(MINUTE);
  await beto.call('closeDevice', { params: { device: beto.device } });
  const before = w.pushesTo(beto).length;
  expect((await w.create(ana, beto)).results[0]).toMatchObject({ state: 'unavailable', reason: null });
  await w.advance(3 * MINUTE);
  expect(w.pushesTo(beto).length).toBe(before);
  expect((await ana.sync()).outgoing.map((o) => o.state)).toEqual(['unavailable']);
});

test('S35: UNREGISTERED forgets the address', async () => {
  const w = start();
  const [ana, beto] = [await w.person('Ana'), await w.person('Beto')];
  await w.link(ana, beto);
  await w.advance(0);
  w.fcm.gone.add(beto.push_id);
  const first = (await w.create(ana, beto)).results[0]!;
  expect(first.state).toBe('sent');
  await w.advance(MINUTE);
  expect(w.pushesTo(beto, 'alarm')).toHaveLength(1);
  expect(await w.state(ana, first.alarm!.alarm)).toBe('late');
  await w.advance(20 * MINUTE);
  expect((await w.create(ana, beto)).results[0]).toMatchObject({ state: 'unavailable', reason: null });
});

test('closed signups', async () => {
  const w = start({ signup: 'closed' });
  await expect(w.person('Ana')).rejects.toThrow('signup_closed');
});

test('new accounts are limited by address and by network', async () => {
  const w = start({ signupLimits: { perAddressPerDay: 2, perNetworkPerDay: 3, perDay: 4 } });
  const from = (address: string) => {
    const client = w.webClient();
    w.addresses.set(client, address);
    return client.call<CreatedAlarms>('createPerson', { body: { kind: 'web', name: 'X', label: 'x', zone: 'America/Lima' } });
  };
  await from('10.0.0.1');
  await from('10.0.0.1');
  await expect(from('10.0.0.1')).rejects.toThrow('rate_limited');
  await from('10.0.0.2');
  await expect(from('10.0.0.3')).rejects.toThrow('rate_limited');
  await from('10.0.1.1');
  await expect(from('10.0.2.1')).rejects.toThrow('rate_limited');
  w.time += DAY;
  await from('10.0.0.1');
});
