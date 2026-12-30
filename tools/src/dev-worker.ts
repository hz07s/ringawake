/**
 * The Cloudflare version on this computer, with workerd and without an account. Nothing is deployed.
 *
 *   npm run dev:worker -w @wake/tools       server on 8795 and fake FCM on 8796, until Ctrl+C
 *   npm run walk:worker -w @wake/tools      the same, but it runs the walk, counts the rows written and closes everything
 *   npm run web:worker                      the same, with the page in a real browser
 *
 * The Worker also gives the page of web/dist. If it is not there, it is built first.
 */
import { spawn, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomText } from '../../server/src/secrets.ts';
import { DIST, checkPage } from './check-page.ts';
import { FakeFcm, fakeServiceAccount } from './fake-fcm.ts';

const PORT = Number(process.env.PORT ?? 8795);
const server = fileURLToPath(new URL('../../server', import.meta.url));
const wrangler = fileURLToPath(new URL('../../node_modules/wrangler/bin/wrangler.js', import.meta.url));
const browsing = process.argv.includes('--page');
const walking = browsing || process.argv.includes('--walk');

if (!existsSync(`${DIST}index.html`)) {
  const web = fileURLToPath(new URL('../../web', import.meta.url));
  const built = spawnSync(process.execPath, [fileURLToPath(new URL('../../node_modules/vite/bin/vite.js', import.meta.url)), 'build'], { cwd: web, stdio: 'inherit' });
  if (built.status !== 0) process.exit(1);
}

const google = await new FakeFcm().listen(Number(process.env.FCM_PORT ?? 8796));
const url = `http://127.0.0.1:${PORT}`;
const state = join(server, '.wrangler', 'local');
if (walking) rmSync(state, { recursive: true, force: true });
mkdirSync(state, { recursive: true });
// Made up each time, and only useful with the fake FCM.
const variables = join(state, 'variables.txt');
writeFileSync(variables, [`TOKEN_KEY=${randomText(32)}`, `FCM_SERVICE_ACCOUNT='${fakeServiceAccount(google.url)}'`, `FCM_ENDPOINT=${google.url}`, 'ALLOWED_ORIGINS=http://localhost:5173', 'MEASURE=1'].join('\n'), { mode: 0o600 });

let rows = 0;
const child = spawn(process.execPath, [wrangler, 'dev', '--local', '--ip', '127.0.0.1', '--port', String(PORT), '--inspector-port', '0', '--env-file', variables, '--persist-to', state, '--show-interactive-dev-session=false'], {
  cwd: server, stdio: ['ignore', 'pipe', 'pipe'], env: { ...process.env, WRANGLER_SEND_METRICS: 'false', WRANGLER_HIDE_BANNER: 'true', CI: '1' },
});
let output = '';
for (const stream of [child.stdout, child.stderr]) {
  stream.setEncoding('utf8').on('data', (text: string) => {
    output += text;
    for (const [, count] of text.matchAll(/rows \w+ (\d+)/g)) rows += Number(count);
    if (!walking) process.stdout.write(text);
  });
}

async function close(code: number): Promise<never> {
  // Wrangler starts workerd: only that tree is closed.
  if (process.platform === 'win32') spawnSync('taskkill', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore' });
  else child.kill('SIGINT');
  await google.close();
  rmSync(variables, { force: true });
  process.exit(code);
}
for (const signal of ['SIGINT', 'SIGTERM'] as const) process.once(signal, () => void close(0));
child.once('exit', () => { console.error('Wrangler closed'); void close(1); });

if (walking) {
  let ready = false;
  for (let n = 0; n < 120 && !ready; n++) {
    await new Promise((resolve) => setTimeout(resolve, 500));
    ready = await fetch(`${url}/v1/sync`).then((r) => r.status === 401, () => false);
  }
  if (!ready) {
    console.error(`It did not start:\n${output.slice(-3000)}`);
    await close(1);
  }
  try {
    await checkPage(url);
    console.log('The page: its addresses, files and headers are right, and /v1 is the API');
  } catch (error) {
    console.error(error);
    await close(1);
  }
  const script = browsing ? '../../web/scripts/worker.ts' : './walk.ts';
  const walk = spawn(process.execPath, [fileURLToPath(new URL(script, import.meta.url))], { stdio: 'inherit', env: { ...process.env, SERVER: url, FCM: google.url } });
  const code = await new Promise<number>((resolve) => walk.once('exit', (c) => resolve(c ?? 1)));
  await new Promise((resolve) => setTimeout(resolve, 500));
  if (code !== 0) console.error(output.slice(-3000));
  if (process.env.DETAIL) console.log(output.split('\n').filter((l) => l.includes('rows ')).join('\n'));
  console.log(`Rows written in the whole walk, according to workerd: ${rows}`);
  await close(code);
}
