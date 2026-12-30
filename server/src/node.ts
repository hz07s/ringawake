/**
 * Your own server, on this computer: `npm start -w @wake/server`. To have also a fake FCM, `npm run dev` at the root.
 *
 *   PORT=8797  HOST=127.0.0.1  DATA_DIR=./data
 *   TOKEN_KEY=...            32 characters or more; without it, one is kept in DATA_DIR
 *   FCM_SERVICE_ACCOUNT=...  JSON of the service account; without it, no phone is told anything
 *   ALLOWED_ORIGINS=...      pages that may use it, separated by commas
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { readConfig } from './config.ts';
import { NodeServer } from './node-server.ts';
import { FcmV1Sender, readServiceAccount } from './push.ts';
import type { PushSender } from './push.ts';
import { Keys, randomText } from './secrets.ts';

const { env } = process;
const dataDir = resolve(env.DATA_DIR ?? 'data');
mkdirSync(dataDir, { recursive: true });
const keyFile = join(dataDir, 'token.key');
if (!env.TOKEN_KEY && !existsSync(keyFile)) writeFileSync(keyFile, randomText(32), { mode: 0o600 });

const nobody: PushSender = { send: async () => 'retry' };
const push = env.FCM_SERVICE_ACCOUNT
  ? new FcmV1Sender(readServiceAccount(env.FCM_SERVICE_ACCOUNT), { now: Date.now, ...(env.FCM_ENDPOINT && { endpoint: env.FCM_ENDPOINT }) })
  : nobody;

const server = new NodeServer({
  ...readConfig({ ALLOWED_ORIGINS: 'http://localhost:5173', ...env }), dataDir, push, keys: new Keys(env.TOKEN_KEY ?? readFileSync(keyFile, 'utf8')), trustProxy: env.TRUST_PROXY === '1',
});
const running = await server.listen(Number(env.PORT ?? 8797), env.HOST ?? '127.0.0.1');
console.log(`Listening on ${running.url}, data in ${dataDir}`);
if (push === nobody) console.log('Without FCM_SERVICE_ACCOUNT the phones only learn of an alarm when they synchronize.');
for (const signal of ['SIGINT', 'SIGTERM'] as const) process.once(signal, () => void running.close().then(() => process.exit(0)));
