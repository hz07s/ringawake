/**
 * The real server and the fake FCM for the Kotlin tests, with a clock that only moves by hand. It ends when its input closes, so
 * it never outlives the tests.
 *
 *   PUT  /time        { to }                          moves the clock and wakes whoever is due: { next }
 *   POST /settle                                      nobody is still delivering anything: { next }
 *   POST /browser                                     a browser that asks to open an account: { browser, code }
 *   POST /browser/:n  { claim: true } | { name, params?, body? }
 */
import { createServer } from 'node:http';
import { FakeFcm } from '../../../../../../tools/src/fake-fcm.ts';
import { Client, Refusal } from '../../../../../../tools/src/client.ts';
import { readConfig } from '../../../../../../server/src/config.ts';
import { NodeServer } from '../../../../../../server/src/node-server.ts';
import { Keys } from '../../../../../../server/src/secrets.ts';

const PAGE = 'https://web.test';
let time = Number(process.argv[2]);
const now = (): number => time;
let a = Number(process.argv[3] ?? 1);
/** Mulberry32: the same seed gives the same run. */
const random = (): number => {
  a = (a + 0x6d2b79f5) | 0;
  let t = Math.imul(a ^ (a >>> 15), 1 | a);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};

const fcm = new FakeFcm({ now, random });
const google = await fcm.listen(0);
const node = new NodeServer({
  ...readConfig({}), signupLimits: { perDay: 1e6, perAddressPerDay: 1e6, perNetworkPerDay: 1e6 }, allowedOrigins: [PAGE], dataDir: null,
  keys: new Keys('test-key-test-key-test-key-test-key'), brake: async () => true, now, manualTime: true,
  push: { send: async (r) => fcm.accept(r.target.id, r.data as unknown as Record<string, string>, r.ttlMs, r.urgent) },
});
const server = await node.listen(0);

async function settle(): Promise<{ next: number | null }> {
  await node.settled();
  while (node.nextWake() <= time) await node.runDue();
  const next = Math.min(node.nextWake(), fcm.next());
  return { next: Number.isFinite(next) ? next : null };
}

const browsers: { client: Client; code: string; claim: string }[] = [];

async function handle(method: string, path: string, body: any): Promise<unknown> {
  if (path === '/time') {
    time = body.to;
    return settle();
  }
  if (path === '/settle') return settle();
  if (path === '/browser') {
    const client = new Client({ server: server.url, origin: PAGE });
    const { code, claim } = await client.call<{ code: string; claim: string }>('startLogin', { body: { kind: 'web', label: 'Chrome' } });
    return { browser: browsers.push({ client, code, claim }) - 1, code };
  }
  const found = browsers[Number(/^\/browser\/(\d+)$/.exec(path)?.[1])];
  if (!found) throw new Error(`Nothing at ${method} ${path}`);
  const { client, code, claim } = found;
  if (body.claim) {
    const { session } = await client.call<{ session: Parameters<Client['enter']>[0] }>('claimLogin', { body: { kind: 'web', label: 'Chrome', zone: 'America/Lima', code, claim } });
    client.enter(session);
    return {};
  }
  try {
    return await client.call(body.name, { ...(body.params && { params: body.params }), ...(body.body !== undefined && { body: body.body }) });
  } catch (error) {
    if (error instanceof Refusal) return error.body;
    throw error;
  }
}

const control = createServer((req, res) => {
  void (async () => {
    const chunks: Buffer[] = [];
    for await (const chunk of req) chunks.push(chunk as Buffer);
    const text = Buffer.concat(chunks).toString();
    res.writeHead(200).end(JSON.stringify(await handle(req.method!, req.url!, text ? JSON.parse(text) : {})));
  })().catch((error: unknown) => res.writeHead(500).end(String(error instanceof Error ? error.stack : error)));
});
control.listen(0, '127.0.0.1', () => {
  console.log(JSON.stringify({ server: server.url, fcm: google.url, control: `http://127.0.0.1:${(control.address() as { port: number }).port}` }));
});
process.stdin.resume().on('end', () => process.exit(0));
