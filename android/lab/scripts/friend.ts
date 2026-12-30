/**
 * A friend who wakes the emulator up, for the checks of `sync`. It starts its own server (8897) and fake FCM (8898) in memory, and
 * takes orders from this computer only (8899):
 *
 *   node android/lab/scripts/friend.ts
 *   curl localhost:8899/invite                    the code of the invitation, for the phone
 *   curl localhost:8899/confirm?match=12          the number that the phone shows; with `&wake=1`, it wakes it up at once, and with `&at=07:00` tomorrow
 *   curl localhost:8899/wake?text=Exam            wakes it up now
 *   curl localhost:8899/at?time=07:00             tomorrow
 *   curl localhost:8899/state                     what the friend sees of the last alarm
 *   curl localhost:8899/trouble?delay=3000        the messages of FCM take that long
 *   curl localhost:8899/deaf?on=1                 the messages of changes in the permissions get lost
 *   curl localhost:8899/slow?ms=9000              the answers of `GET /v1/sync` take that long
 */
import { createServer, request } from 'node:http';
import { readConfig } from '../../../server/src/config.ts';
import { NodeServer } from '../../../server/src/node-server.ts';
import { FcmV1Sender, readServiceAccount } from '../../../server/src/push.ts';
import { Keys } from '../../../server/src/secrets.ts';
import { Client } from '../../../tools/src/client.ts';
import { FakeFcm, fakeServiceAccount } from '../../../tools/src/fake-fcm.ts';

const google = await new FakeFcm().listen(8898);
// In front of the fake FCM, to lose the messages that say that the permissions changed: then the alarm arrives before them.
let deaf = false;
const gate = createServer(async (from, to) => {
  let body = '';
  for await (const piece of from) body += piece;
  if (deaf && body.includes('"type":"sync"')) return void to.writeHead(200, { 'content-type': 'application/json' }).end('{"name":"lost"}');
  const answer = await fetch(google.url + from.url, { method: from.method!, headers: { 'content-type': from.headers['content-type'] ?? '', authorization: from.headers.authorization ?? '' }, body });
  to.writeHead(answer.status, { 'content-type': 'application/json' }).end(await answer.text());
}).listen(8896, '127.0.0.1');
const push = new FcmV1Sender(readServiceAccount(fakeServiceAccount(google.url)), { now: Date.now, endpoint: 'http://127.0.0.1:8896' });
const server = await new NodeServer({ ...readConfig({ ALLOWED_ORIGINS: 'http://localhost:5173' }), dataDir: null, keys: new Keys(crypto.randomUUID()), push }).listen(0);

// In front of the server, to be able to make it slow.
let slow = 0;
const front = createServer((from, to) => {
  const pass = () => {
    const out = request(server.url + from.url, { method: from.method, headers: from.headers }, (answer) => { to.writeHead(answer.statusCode!, answer.headers); answer.pipe(to); });
    out.on('error', () => to.destroy());
    from.pipe(out);
  };
  if (slow && from.url!.startsWith('/v1/sync')) setTimeout(pass, slow); else pass();
}).listen(8897, '127.0.0.1');

const ana = new Client({ server: server.url, origin: 'http://localhost:5173' });
ana.enter(await ana.call('createPerson', { body: { kind: 'web', name: 'Ana', label: 'Check', zone: 'America/Lima' } }));
let alarm = '';
const phone = async (): Promise<string> => (await ana.sync()).links[0]!.person;

async function create(when: object, text: string | null): Promise<string> {
  const { results: [made] } = await ana.call<any>('createAlarm', { body: { ...when, request_id: crypto.randomUUID(), to: [await phone()], ...(text && { text }) } });
  alarm = made.alarm?.alarm ?? '';
  return made.state + (made.reason ? ` ${made.reason}` : '');
}

const tomorrow = () => new Date(Date.now() + 86_400_000).toLocaleDateString('en-CA', { timeZone: 'America/Lima' });

const orders: Record<string, (q: URLSearchParams) => Promise<unknown> | unknown> = {
  invite: async () => (await ana.call<any>('createInvite')).link.secret,
  confirm: async (q) => { await ana.call('confirmLink', { params: { person: await phone() }, body: { match: Number(q.get('match')), grant: null } }); return q.get('wake') ? create({ kind: 'now' }, null) : q.get('at') ? create({ kind: 'at', date: tomorrow(), local_time: q.get('at') }, null) : 'ok'; },
  wake: (q) => create({ kind: 'now' }, q.get('text')),
  at: (q) => create({ kind: 'at', date: q.get('date') ?? tomorrow(), local_time: q.get('time') }, q.get('text')),
  cancel: async () => { await ana.call('cancelAlarm', { params: { alarm } }); return 'ok'; },
  state: async () => (await ana.sync()).outgoing.find((o) => o.alarm === alarm)?.state ?? 'none',
  trouble: (q) => fetch(`${google.url}/trouble`, { method: 'PUT', body: JSON.stringify({ delayMs: [Number(q.get('delay')), Number(q.get('delay'))] }) }).then((r) => r.status),
  deaf: (q) => { deaf = q.get('on') === '1'; return deaf; },
  slow: (q) => { slow = Number(q.get('ms')); return slow; },
};
const control = createServer(async (from, to) => {
  const url = new URL(from.url!, 'http://x');
  try {
    to.end(`${await orders[url.pathname.slice(1)]!(url.searchParams)}\n`);
  } catch (error) {
    to.end(`FAILED ${error instanceof Error ? error.message : error}\n`);
  }
}).listen(8899, '127.0.0.1');
console.log('Ready');
process.stdin.on('end', () => { front.close(); gate.close(); control.close(); void Promise.all([server.close(), google.close()]).then(() => process.exit(0)); }).resume();
