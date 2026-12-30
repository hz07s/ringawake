/** The same server through real doors: HTTP, WebSocket, the FCM sender against the fake FCM, and files on disk. */
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { LiveMessage } from '@wake/contract';
import { afterEach, expect, test } from 'vitest';
import { WebSocket } from 'ws';
import { FakeFcm, fakeServiceAccount } from '../../tools/src/fake-fcm.ts';
import type { FakeMessage } from '../../tools/src/fake-fcm.ts';
import { Client } from '../../tools/src/client.ts';
import { Phone } from '../../tools/src/phone.ts';
import { readConfig } from '../src/config.ts';
import { NodeServer } from '../src/node-server.ts';
import { FcmV1Sender, readServiceAccount } from '../src/push.ts';
import type { PushRequest } from '../src/push.ts';
import { Keys } from '../src/secrets.ts';

const cleaning: (() => unknown)[] = [];
afterEach(async () => {
  for (const work of cleaning.splice(0).reverse()) await work();
});

const until = async (what: () => boolean | Promise<boolean>): Promise<void> => {
  for (let n = 0; n < 200; n++) {
    if (await what()) return;
    await new Promise((resolve) => setTimeout(resolve, 25));
  }
  throw new Error('It never happened');
};

async function open(dataDir: string | null = null) {
  const fcm = new FakeFcm();
  const google = await fcm.listen(0);
  cleaning.push(() => google.close());
  const push = new FcmV1Sender(readServiceAccount(fakeServiceAccount(google.url)), { now: Date.now, endpoint: google.url });
  const build = () => new NodeServer({ ...readConfig({ ALLOWED_ORIGINS: 'https://web.test' }), dataDir, keys: new Keys('k'.repeat(32)), push }).listen(0);
  return { fcm, google, push, build, running: await build() };
}

test('from end to end by HTTP: link, wake, ring, stop, awake, with the live channel', async () => {
  const { google, running } = await open();
  cleaning.push(() => running.close());
  const ana = new Client({ server: running.url, origin: 'https://web.test' });
  ana.enter(await ana.call('createPerson', { body: { kind: 'web', name: 'Ana', label: 'Firefox', zone: 'America/Lima' } }));
  const beto = new Phone({ server: running.url });
  await beto.register('Beto');
  const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
  const accepted = await beto.call<{ link: { match: number } }>('acceptInvite', { body: { secret: link.secret, grant: { start_min: 0, end_min: 1440 } }, approve: true });
  await ana.call('confirmLink', { params: { person: beto.person }, body: { match: accepted.link.match, grant: null } });

  const socket = new WebSocket(`${running.url.replace('http', 'ws')}/v1/live`, { headers: { cookie: ana.cookie!, origin: 'https://web.test' } });
  const live: LiveMessage[] = [];
  let pong = false;
  let closed = 0;
  socket.on('message', (data) => (String(data) === 'pong' ? (pong = true) : live.push(JSON.parse(String(data)) as LiveMessage)));
  socket.on('close', (code) => { closed = code; });
  await until(() => socket.readyState === WebSocket.OPEN);
  socket.send('ping');
  await until(() => pong);
  await beto.synchronize();

  const { results } = await ana.call<{ results: { state: string }[] }>('createAlarm', { body: { kind: 'now', request_id: 'request-by-http-1', to: [beto.person] } });
  expect(results[0]!.state).toBe('sent');
  const receive = async () => {
    const { messages } = (await (await fetch(`${google.url}/devices/${beto.push_id}/messages?wait=5`)).json()) as { messages: FakeMessage[] };
    for (const { data } of messages) beto.receive(data);
    beto.tick();
    await beto.upload();
  };
  await until(async () => { await receive(); return beto.sounding.length > 0; });
  const states = () => live.flatMap((m) => (m.type === 'outgoing' ? [m.alarm.state] : []));
  await until(() => states().includes('ringing'));
  const [id] = beto.sounding;
  beto.stop();
  await beto.upload();
  await until(() => states().includes('stopped'));
  beto.awake(id!);
  await beto.upload();
  await until(() => states().at(-1) === 'awake');

  await ana.call('cutAll');
  await until(() => closed === 4001);
  await expect(ana.sync()).rejects.toThrow('unauthorized');
});

test('the live channel refuses strangers and other pages', async () => {
  const { running } = await open();
  cleaning.push(() => running.close());
  const ana = new Client({ server: running.url, origin: 'https://web.test' });
  ana.enter(await ana.call('createPerson', { body: { kind: 'web', name: 'Ana', label: 'Firefox', zone: 'America/Lima' } }));
  const status = (headers: Record<string, string>) => new Promise<number>((resolve) => {
    const socket = new WebSocket(`${running.url.replace('http', 'ws')}/v1/live`, { headers });
    socket.on('unexpected-response', (_request, response) => { resolve(response.statusCode!); response.destroy(); });
    socket.on('open', () => { resolve(101); socket.close(); });
    socket.on('error', () => {});
  });
  expect(await status({})).toBe(401);
  expect(await status({ cookie: ana.cookie!.replace(/.$/, (c) => (c === 'A' ? 'B' : 'A')), origin: 'https://web.test' })).toBe(401);
  expect(await status({ cookie: ana.cookie!, origin: 'https://evil.test' })).toBe(403);
  expect(await status({ cookie: ana.cookie! })).toBe(403);
  expect(await status({ cookie: ana.cookie!, origin: 'https://web.test' })).toBe(101);
});

test('turned off and on again, with files: sessions, links and the pending resend are still there, and no code is on disk', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'wake-'));
  cleaning.push(() => rmSync(dir, { recursive: true, force: true }));
  const { build, running, fcm } = await open(dir);
  const [ana, beto] = [new Phone({ server: running.url }), new Phone({ server: running.url })];
  await ana.register('Ana');
  await beto.register('Beto');
  const { link, code } = await ana.call<{ link: { secret: string }; code: { secret: string } }>('createInvite');
  await running.close();

  const again = await build();
  cleaning.push(() => again.close());
  for (const phone of [ana, beto]) (phone as { server: string }).server = again.url;
  const accepted = await beto.call<{ link: { match: number } }>('acceptInvite', { body: { secret: link.secret, grant: { start_min: 0, end_min: 1440 } }, approve: true });
  await ana.call('confirmLink', { params: { person: beto.person }, body: { match: accepted.link.match, grant: null } });
  await ana.call('createAlarm', { body: { kind: 'now', request_id: 'request-by-http-2', to: [beto.person] } });
  await until(() => fcm.received.some((m) => m.data.type === 'alarm'));
  const files = readdirSync(dir, { recursive: true, withFileTypes: true }).filter((f) => f.isFile());
  expect(files.length).toBeGreaterThan(3);
  for (const file of files) {
    const bytes = readFileSync(join(file.parentPath, file.name));
    for (const secret of [link.secret, code.secret, code.secret.replace('-', ''), ana.token!, ana.token!.split('.')[2]!]) expect(bytes.includes(secret), file.name).toBe(false);
  }
});

test('the FCM v1 sender: the request that Google documents, one token for many messages, and each error', async () => {
  const { fcm, google, push } = await open();
  const request: PushRequest = { target: { kind: 'fid', id: 'phone-1' }, data: { type: 'sync', v: '1', seq: '1', server_time: '1' }, ttlMs: 600_900, urgent: true };
  expect(await Promise.all([push.send(request), push.send(request)])).toEqual(['accepted', 'accepted']);
  expect((fcm as unknown as { tokens: Set<string> }).tokens.size).toBe(1);
  expect(fcm.received[0]!.raw).toEqual({ fid: 'phone-1', data: request.data, android: { priority: 'HIGH', ttl: '600s', direct_boot_ok: true } });
  fcm.gone.add('phone-1');
  expect(await push.send(request)).toBe('unregistered');
  expect(await push.send({ ...request, target: { kind: 'token', id: 'phone-2' }, data: { ...request.data, from: 'x' } as never })).toBe('failed');
  // The access token stops being valid: it asks for another one the next time.
  (fcm as unknown as { tokens: Set<string> }).tokens.clear();
  const other = { ...request, target: { kind: 'token', id: 'phone-2' } } as const;
  expect(await push.send(other)).toBe('retry');
  expect(await push.send(other)).toBe('accepted');
  await google.close();
  expect(await push.send(other)).toBe('retry');
});
