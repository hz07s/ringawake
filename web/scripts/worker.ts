/** The page as the Worker gives it, in the installed Chrome: enter, reload inside, live channel and service worker, with its policy on. `npm run web:worker`. */
import assert from 'node:assert/strict';
import { chromium } from '@playwright/test';

// The cookie is `Secure`: Chrome accepts it without HTTPS only on `localhost`.
const url = process.env.SERVER!.replace('127.0.0.1', 'localhost');
const browser = await chromium.launch({ channel: 'chrome' });
try {
  const page = await browser.newPage({ locale: 'es-PE', timezoneId: 'America/Lima' });
  const wrong: string[] = [];
  page.on('pageerror', (error) => wrong.push(error.message));
  page.on('console', (message) => { if (message.type() === 'error' && !/status of 401/.test(message.text())) wrong.push(message.text()); });
  const live: string[] = [];
  page.on('websocket', (socket) => { if (socket.url().endsWith('/v1/live')) socket.on('framereceived', ({ payload }) => live.push(String(payload))); });

  await page.goto(`${url}/ajustes`);
  await page.getByLabel('Tu nombre').fill('Diego');
  await page.keyboard.press('Enter');
  await page.getByRole('heading', { name: 'Ajustes', level: 1 }).waitFor();
  console.log('Entered from an inner address');

  await page.reload();
  await page.getByRole('heading', { name: 'Ajustes', level: 1 }).waitFor();
  assert.equal(await page.evaluate(() => navigator.serviceWorker.ready.then((r) => new URL(r.active!.scriptURL).pathname)), '/sw.js');
  await page.goto(`${url}/vincular`);
  const link = await page.getByText(/\/i#f_/).innerText();
  assert.match(link, /\/i#f_[A-Za-z0-9_-]{22}$/);
  console.log('Reloaded, with its service worker, and an invitation with its link');

  // Something changes in another place, and it arrives by the channel.
  const { person } = await page.evaluate(async () => ((await (await fetch('/v1/sync')).json()) as { me: { person: string } }).me);
  assert.match(person, /^[0-9a-f]{32}$/);
  const before = live.length;
  await page.evaluate(() => fetch('/v1/invites', { method: 'POST' }).then((r) => r.status));
  for (let n = 0; n < 50 && live.length === before; n++) await new Promise((resolve) => setTimeout(resolve, 100));
  assert.ok(live.length > before, 'the live channel says nothing');
  // The policy is on: what is not its own does not run.
  assert.equal(await page.evaluate(() => { const s = document.createElement('style'); s.textContent = 'body{outline:1px solid}'; document.head.append(s); return getComputedStyle(document.body).outlineStyle; }), 'none');
  assert.ok(wrong.some((text) => /Content Security Policy/.test(text)));
  assert.deepEqual(wrong.filter((text) => !/Content Security Policy/.test(text)), []);
  await page.evaluate(() => fetch('/v1/me', { method: 'DELETE' }));
  console.log('Live channel and content policy work. Everything went well.');
} finally {
  await browser.close();
}
