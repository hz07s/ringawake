/**
 * The whole story with the real clock and real HTTP, in less than a minute: link, create, keep, ring, stop, awake, revoke.
 *
 *   npm run walk                                            starts its own server and fake FCM, in memory
 *   SERVER=http://127.0.0.1:8797 FCM=http://127.0.0.1:8798 npm run walk      against one that is already running
 */
import type { CreatedAlarms, LiveMessage, Snapshot } from '@wake/contract';
import { WebSocket } from 'ws';
import { readConfig } from '../../server/src/config.ts';
import { NodeServer } from '../../server/src/node-server.ts';
import { FcmV1Sender, readServiceAccount } from '../../server/src/push.ts';
import { Keys } from '../../server/src/secrets.ts';
import { Client } from './client.ts';
import { FakeFcm, fakeServiceAccount } from './fake-fcm.ts';
import { follow } from './follow.ts';
import { Phone } from './phone.ts';

let { SERVER: url, FCM: fcmUrl } = process.env;
const closing: (() => Promise<unknown>)[] = [];
let rowsOf: ((person: string) => number) | null = null;
if (!url || !fcmUrl) {
  const google = await new FakeFcm().listen(0);
  const push = new FcmV1Sender(readServiceAccount(fakeServiceAccount(google.url)), { now: Date.now, endpoint: google.url });
  const node = new NodeServer({ ...readConfig({ ALLOWED_ORIGINS: 'http://localhost:5173' }), dataDir: null, keys: new Keys(crypto.randomUUID()), push });
  const server = await node.listen(0);
  rowsOf = (person) => node.inspect(person)?.rowsWritten ?? 0;
  closing.push(() => server.close(), () => google.close());
  [url, fcmUrl] = [server.url, google.url];
}

const began = Date.now();
const say = (text: string) => console.log(`${((Date.now() - began) / 1000).toFixed(1).padStart(5)} s  ${text}`);
const stop = new AbortController();
let alarm = '';
const origin = process.env.ORIGIN ?? 'http://localhost:5173';
const ana = new Client({ server: url, origin });
const live: string[] = [];

async function expectState(wanted: string, seconds = 20): Promise<void> {
  let state: string | undefined;
  for (const end = Date.now() + seconds * 1000; Date.now() < end; await new Promise((r) => setTimeout(r, 1200))) {
    state = (await ana.sync()).outgoing.find((o) => o.alarm === alarm)?.state;
    if (state === wanted) return say(`Ana sees: ${wanted}`);
  }
  throw new Error(`Ana sees "${state}" and it had to be "${wanted}"`);
}

try {
  ana.enter(await ana.call('createPerson', { body: { kind: 'web', name: 'Ana', label: 'Walk', zone: 'America/Lima' } }));
  const beto = new Phone({ server: url });
  await beto.register('Beto');
  void follow(beto, fcmUrl, stop.signal);
  say('Two accounts, without a password');
  const socket = new WebSocket(`${url.replace('http', 'ws')}/v1/live`, { headers: { cookie: ana.cookie!, origin } });
  closing.unshift(async () => socket.close());
  socket.on('message', (data) => {
    const message = JSON.parse(String(data)) as LiveMessage;
    if (message.type === 'outgoing') live.push(message.alarm.state);
  });
  await new Promise((ready, failed) => socket.once('open', ready).once('error', failed));

  const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
  const { link: pending } = await beto.call<{ link: { match: number } }>('acceptInvite', { body: { secret: link.secret, grant: { start_min: 0, end_min: 1440 } }, approve: true });
  await ana.call('confirmLink', { params: { person: beto.person }, body: { match: pending.match, grant: null } });
  for (let n = 0; beto.grants.size === 0; n++) {
    if (n > 50) throw new Error('The permission did not reach the phone');
    await new Promise((r) => setTimeout(r, 200));
  }
  say('Linked by both, and the permission is on the phone');

  // In a day, to see it kept and cancelled.
  const { zone } = (await beto.call<Snapshot>('sync')).me;
  const tomorrow = new Date(Date.now() + 86_400_000).toLocaleDateString('en-CA', { timeZone: zone });
  const create = async (when: object) => {
    const { results: [result] } = await ana.call<CreatedAlarms>('createAlarm', { body: { ...when, request_id: crypto.randomUUID(), to: [beto.person], text: 'Your exam' } });
    if (!result?.alarm) throw new Error(`Refused: ${JSON.stringify(result)}`);
    alarm = result.alarm.alarm;
  };
  await create({ kind: 'at', date: tomorrow, local_time: '07:00' });
  await expectState('stored');
  await ana.call('cancelAlarm', { params: { alarm } });
  await expectState('cancelled');

  await create({ kind: 'now' });
  await expectState('ringing');
  beto.stop();
  await expectState('stopped');
  beto.awake(alarm);
  await expectState('awake');

  for (const state of ['ringing', 'stopped', 'awake']) if (!live.includes(state)) throw new Error(`The live channel did not tell "${state}"`);
  say(`Live channel: ${live.join(', ')}`);

  beto.revokeHere(ana.person);
  await beto.synchronize();
  const { results: [last] } = await ana.call<CreatedAlarms>('createAlarm', { body: { kind: 'at', date: tomorrow, local_time: '08:00', request_id: crypto.randomUUID(), to: [beto.person] } });
  if (last!.state !== 'unavailable' || last!.reason !== null) throw new Error('After revoking it was still possible');
  say('Revoked: "not available now", without a reason');
  await beto.call('deleteMe', { approve: true });
  await ana.call('deleteMe');
  say('Accounts deleted. Everything went well.');
  if (rowsOf) console.log(`Rows written in the whole walk, according to node:sqlite: ${rowsOf(ana.person) + rowsOf(beto.person)}`);
} catch (error) {
  say(`FAILED: ${error instanceof Error ? error.message : String(error)}`);
  process.exitCode = 1;
} finally {
  stop.abort();
  for (const work of closing) await work();
}
