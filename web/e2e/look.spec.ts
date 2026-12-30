/** Every screen with real data: axe, nothing cut from 360 to 1440, text at 200 % and only the keyboard. `SHOTS=1` keeps the pictures. */
import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import type { CreatedAlarms, Snapshot } from '@wake/contract';
import { api, befriend, enter, expect, test } from './world.ts';
import type { World } from './world.ts';

const SHOTS = process.env.SHOTS === '1';
const DAY = 86_400_000;

interface Place { name: string; path: string; ready: string | RegExp; act?: (page: Page) => Promise<void> }

async function fill(page: Page, world: World): Promise<Place[]> {
  await world.until(20);
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  const ana = await befriend(page, world, 'Ana Quispe', {});
  const lucia = await befriend(page, world, 'Lucía', { mode: 'ask' });
  const mateo = await befriend(page, world, 'Mateo', null);
  const day = (n: number) => new Date(world.clock() - 5 * 3_600_000 + n * DAY).toISOString().slice(0, 10);
  const create = async (body: object): Promise<string[]> => (await api<CreatedAlarms>(page, 'POST', '/v1/alarms', { request_id: crypto.randomUUID(), ...body })).results.map((r) => r.alarm!.alarm);
  await create({ kind: 'at', to: [ana.person], date: day(1), local_time: '06:30', text: 'Exposición de Redes' });
  await create({ kind: 'at', to: [beto.person, ana.person, lucia.person], date: day(1), local_time: '07:15' });
  const [repeated] = await create({ kind: 'at', to: [beto.person], date: day(1), local_time: '05:45', repeat: { weekdays: [1, 3, 5] } });
  await beto.call('acceptAlarm', { params: { alarm: repeated! }, approve: true });
  const [cancelled] = await create({ kind: 'at', to: [ana.person], date: day(2), local_time: '09:00' });
  await api(page, 'DELETE', `/v1/alarms/${cancelled}`);
  const of = async (id: string) => (await api<Snapshot>(page, 'GET', '/v1/sync')).outgoing.find((a) => a.alarm === id)?.state;
  await expect.poll(() => of(cancelled!)).toBe('cancelled');
  ana.off();
  const [ringing] = await create({ kind: 'now', to: [beto.person], text: 'Tu exposición es a las 8' });
  const [late] = await create({ kind: 'now', to: [ana.person] });
  await expect.poll(() => of(ringing!)).toBe('ringing');
  await expect.poll(() => of(repeated!)).toBe('stored');
  await world.pass(61_000);
  await expect.poll(() => of(late!)).toBe('late');
  await page.evaluate(([me, a, b]) => localStorage.setItem(`book.${me}`, JSON.stringify({ names: { [b!]: 'Betito' }, groups: [{ id: 'g1', name: 'Grupo de Redes', people: [a, b] }] })), [(await api<Snapshot>(page, 'GET', '/v1/sync')).me.person, ana.person, beto.person]);
  const group = (await api<Snapshot>(page, 'GET', '/v1/sync')).outgoing.find((a) => a.group)!.group;
  return [
    { name: 'alarmas', path: '/', ready: 'Programadas' },
    { name: 'sonando', path: `/alarma/${ringing}`, ready: /^(Sonando|Nadie la apagó)/ },
    { name: 'no-llega', path: `/alarma/${late}`, ready: 'No ha llegado. Llámale' },
    { name: 'repetida', path: `/alarma/${repeated}`, ready: 'Programada' },
    { name: 'varias', path: `/envio/${group}`, ready: 'Cancelar todas' },
    { name: 'nueva', path: `/nueva?para=${beto.person},${lucia.person}`, ready: 'Qué va a pasar' },
    { name: 'despertar', path: '/amigos', ready: 'Puedes despertar', act: async (p) => { await p.goto(`/amigos/${beto.person}`); await p.getByRole('button', { name: 'Despertar', exact: true }).last().click().catch(() => {}); } },
    { name: 'amigos', path: '/amigos', ready: 'Vinculados, sin permiso todavía' },
    { name: 'ficha', path: `/amigos/${ana.person}`, ready: 'Lo que te permite' },
    { name: 'sin-permiso', path: `/amigos/${mateo.person}`, ready: 'Todavía no te ha dado permiso' },
    { name: 'grupo', path: '/amigos/grupo/g1', ready: 'Editar grupo' },
    { name: 'invitar', path: '/vincular', ready: /\/i#f_/ },
    { name: 'invitar-qr', path: '/vincular', ready: /\/i#f_/, act: async (p) => { await p.getByRole('radio', { name: 'QR' }).check(); } },
    { name: 'codigo', path: '/vincular/codigo', ready: 'Código o enlace' },
    { name: 'actividad', path: '/actividad', ready: 'Resultados' },
    { name: 'ajustes', path: '/ajustes', ready: 'Apariencia' },
    { name: 'sesiones', path: '/ajustes/sesiones', ready: 'Este navegador' },
    { name: 'que-se-guarda', path: '/ajustes/datos', ready: 'Los mensajes' },
    { name: 'no-existe', path: '/nada', ready: 'Ir a Alarmas' },
  ];
}

async function visit(page: Page, { path, ready, act }: Place): Promise<void> {
  // Each time the page is opened there is a new one, and only 5 can be open.
  if (path === '/vincular') for (const { invite } of (await api<Snapshot>(page, 'GET', '/v1/sync')).invites) await api(page, 'DELETE', `/v1/invites/${invite}`);
  await page.goto(path);
  await expect(page.getByText(ready).first()).toBeVisible();
  await act?.(page);
}
const axe = async (page: Page, name: string) => {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice']).analyze();
  return violations.map((v) => `${name}: ${v.id} ${v.nodes.slice(0, 3).map((n) => `${n.target.join(' ')} ${n.any[0]?.message ?? ''}`).join(' | ')}`);
};
/** What goes out of the window, or a text that does not fit where it is. */
const cut = (page: Page, name: string) => page.evaluate((name) => {
  const found: string[] = [];
  if (document.documentElement.scrollWidth > innerWidth) found.push(`${name}: the page is ${document.documentElement.scrollWidth} px wide in ${innerWidth}`);
  for (const e of document.querySelectorAll<HTMLElement>('#content *, .panel *, nav *, dialog[open] *, .entry *')) {
    if (e.closest('.hidden, svg') || !e.checkVisibility()) continue;
    const r = e.getBoundingClientRect();
    const own = [...e.childNodes].some((n) => n.nodeType === 3 && n.textContent!.trim());
    if (own && r.width > 0 && (r.right > innerWidth + 1 || r.left < -1 || e.scrollWidth > e.clientWidth + 2 && getComputedStyle(e).display !== 'inline')) found.push(`${name}: «${e.textContent!.slice(0, 40)}» ${e.className} ${Math.round(r.left)}-${Math.round(r.right)}`);
  }
  for (const e of document.querySelectorAll<HTMLInputElement>('.wheel input')) if (e.checkVisibility() && e.scrollWidth > e.clientWidth + 1) found.push(`${name}: field ${e.value} is cut`);
  return found;
}, name);
/** On a phone, the whole page as if the window were that tall: the bars stay in their place. */
async function shot(page: Page, name: string): Promise<void> {
  if (!SHOTS) return;
  const size = page.viewportSize()!;
  if (name.startsWith('movil')) await page.setViewportSize({ width: size.width, height: Math.max(size.height, await page.evaluate(() => document.documentElement.scrollHeight)) });
  await page.screenshot({ path: `capturas/${name}.png` });
  await page.setViewportSize(size);
}

for (const scheme of ['light', 'dark'] as const) {
  test(`every screen in ${scheme}: axe and nothing cut`, async ({ page, world }) => {
    test.setTimeout(100_000);
    const suffix = scheme === 'light' ? 'claro' : 'oscuro';
    await page.emulateMedia({ colorScheme: scheme, reducedMotion: 'reduce' });
    await page.setViewportSize({ width: 390, height: 844 });
    const problems: string[] = [];
    await page.goto('/');
    await expect(page.getByLabel('Tu nombre')).toBeVisible();
    problems.push(...(await axe(page, 'entrada')));
    await shot(page, `movil-${suffix}-entrada`);
    const places = await fill(page, world);
    for (const place of places) {
      await page.setViewportSize({ width: 390, height: 844 });
      await visit(page, place);
      problems.push(...(await axe(page, `${place.name} 390`)), ...(await cut(page, `${place.name} 390`)));
      await shot(page, `movil-${suffix}-${place.name}`);
      await page.setViewportSize({ width: 1440, height: 900 });
      await page.waitForTimeout(100);
      problems.push(...(await axe(page, `${place.name} 1440`)), ...(await cut(page, `${place.name} 1440`)));
      await shot(page, `escritorio-${suffix}-${place.name}`);
    }
    expect(problems).toEqual([]);
  });
}

test('360, 768 and 1024 px, and text at 200 %', async ({ page, world }) => {
  test.setTimeout(100_000);
  const problems: string[] = [];
  const browserText = await page.context().newCDPSession(page);
  const places = await fill(page, world);
  for (const place of places) {
    for (const width of [360, 768, 1024]) {
      await page.setViewportSize({ width, height: 800 });
      if (width === 360) await visit(page, place); else await page.waitForTimeout(60);
      problems.push(...(await cut(page, `${place.name} ${width}`)));
    }
    // The text size of the browser, which also moves the limits of the layout. Zoom is the same as a narrower window.
    await browserText.send('Page.setFontSizes', { fontSizes: { standard: 32 } });
    for (const width of [360, 1280]) {
      await page.setViewportSize({ width, height: 800 });
      await visit(page, place);
      await page.waitForTimeout(60);
      problems.push(...(await cut(page, `${place.name} ${width} 200%`)));
      if (width === 360 && ['alarmas', 'nueva', 'sonando', 'despertar'].includes(place.name)) await shot(page, `movil-200-${place.name}`);
    }
    await browserText.send('Page.setFontSizes', { fontSizes: { standard: 16 } });
  }
  expect(problems).toEqual([]);
});

test('the four colors have contrast in both themes', async ({ page, world }) => {
  test.setTimeout(60_000);
  await enter(page);
  await befriend(page, world, 'Beto');
  const problems: string[] = [];
  for (const scheme of ['light', 'dark'] as const) for (const accent of ['blue', 'teal', 'coral', 'neutral']) {
    await page.emulateMedia({ colorScheme: scheme, reducedMotion: 'reduce' });
    for (const path of ['/', '/nueva', '/ajustes']) {
      await page.goto(path);
      await page.evaluate((a) => { document.documentElement.dataset.accent = a; }, accent);
      await page.waitForTimeout(40);
      problems.push(...(await axe(page, `${path} ${scheme} ${accent}`)));
    }
  }
  expect(problems).toEqual([]);
});

test('only with the keyboard', async ({ page, world }) => {
  await enter(page);
  await befriend(page, world, 'Beto');
  await page.reload();
  await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Ir al contenido' })).toBeFocused();
  await page.keyboard.press('Enter');
  await page.keyboard.press('Tab');
  await page.keyboard.press('Tab');
  const wake = page.getByRole('button', { name: 'Despertar a Beto' });
  await expect(wake).toBeFocused();
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toBeVisible();
  // The first key does not wake anybody: the focus starts in the question.
  await expect(dialog.getByRole('heading')).toBeFocused();
  for (let i = 0; i < 8; i++) {
    await page.keyboard.press('Tab');
    expect(await page.evaluate(() => document.activeElement === document.body || document.activeElement!.closest('dialog') !== null)).toBe(true);
  }
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(wake).toBeFocused();
  await page.getByRole('link', { name: 'Amigos' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Amigos', level: 1 })).toBeFocused();
});

test('what is half written survives a change of size', async ({ page, world }) => {
  await enter(page);
  await befriend(page, world, 'Beto');
  await page.goto('/nueva');
  await page.getByLabel(/Mensaje/).fill('A medio escribir');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('link', { name: 'Amigos' })).toBeHidden();
  await expect(page.getByLabel(/Mensaje/)).toHaveValue('A medio escribir');
  await page.setViewportSize({ width: 1200, height: 800 });
  await expect(page.getByLabel(/Mensaje/)).toHaveValue('A medio escribir');
});
