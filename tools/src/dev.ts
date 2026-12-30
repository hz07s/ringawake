/**
 * Everything on this computer, without accounts: server, fake FCM and, if asked, a simulated friend.
 *
 *   npm run dev                      server on 8797 and fake FCM on 8798, data in server/data
 *   npm run dev -- --friend CODE     also a simulated phone that accepts that invitation, rings and stops by itself
 *
 *   PORT, FCM_PORT, DATA_DIR and ALLOWED_ORIGINS (http://localhost:5173) can be changed.
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { readConfig } from '../../server/src/config.ts';
import { NodeServer } from '../../server/src/node-server.ts';
import { FcmV1Sender, readServiceAccount } from '../../server/src/push.ts';
import { Keys, randomText } from '../../server/src/secrets.ts';
import { FakeFcm, fakeServiceAccount } from './fake-fcm.ts';
import { follow } from './follow.ts';
import { Phone } from './phone.ts';

const { env, argv } = process;
const dataDir = resolve(env.DATA_DIR ?? fileURLToPath(new URL('../../server/data', import.meta.url)));
mkdirSync(dataDir, { recursive: true });
const keyFile = join(dataDir, 'token.key');
if (!existsSync(keyFile)) writeFileSync(keyFile, randomText(32), { mode: 0o600 });

const google = await new FakeFcm().listen(Number(env.FCM_PORT ?? 8798));
const server = await new NodeServer({
  ...readConfig({ ALLOWED_ORIGINS: 'http://localhost:5173', SIGNUPS_PER_ADDRESS: '1000', SIGNUPS_PER_NETWORK: '1000', SIGNUPS_PER_DAY: '1000', ...env }),
  dataDir, keys: new Keys(readFileSync(keyFile, 'utf8')), push: new FcmV1Sender(readServiceAccount(fakeServiceAccount(google.url)), { now: Date.now, endpoint: google.url }),
}).listen(Number(env.PORT ?? 8797));
console.log(`Server   ${server.url}\nFake FCM ${google.url}\nData     ${dataDir}`);

const stopping = new AbortController();
const at = argv.indexOf('--friend');
if (at >= 0) {
  const secret = argv[at + 1] ?? '';
  const friend = new Phone({ server: server.url });
  await friend.register('Simulated friend');
  const { link } = await friend.call<{ link: { match: number; name: string } }>('acceptInvite', { body: { secret, grant: { start_min: 0, end_min: 1440 } }, approve: true });
  console.log(`Friend   linked with ${link.name}. Choose the number ${link.match} to confirm.`);
  void follow(friend, google.url, stopping.signal, {
    onRing: (id) => {
      console.log('Friend   RINGING. It stops in 10 seconds and says "I am awake" 5 later.');
      setTimeout(() => friend.stop(id), 10_000);
      setTimeout(() => friend.awake(id), 15_000);
    },
  });
}

for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.once(signal, () => {
    stopping.abort();
    void Promise.all([server.close(), google.close()]).then(() => process.exit(0));
  });
}
