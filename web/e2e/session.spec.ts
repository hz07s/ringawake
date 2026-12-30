import type { DeviceList } from '@wake/contract';
import type { z } from 'zod';
import { api, befriend, enter, expect, test } from './world.ts';

const devices = (page: Parameters<typeof api>[0]) => api<z.infer<typeof DeviceList>>(page, 'GET', '/v1/devices');

test('open the account with the code that the phone reads', async ({ page, world }) => {
  const diego = await world.phone('Diego');
  await page.goto('/');
  const [answer] = await Promise.all([page.waitForResponse('**/v1/logins'), page.getByRole('button', { name: /Ya tengo cuenta/ }).click()]);
  const { code } = (await answer.json()) as { code: string };
  await expect(page.getByRole('img', { name: /Código para abrir/ })).toBeVisible();
  await diego.call('approveLogin', { body: { code }, approve: true });
  await expect(page.getByRole('heading', { name: 'Alarmas', level: 1 })).toBeVisible();
  await page.goto('/ajustes');
  await expect(page.getByText('Las alarmas de tus amigos suenan en tu celular.')).toBeVisible();
  // Its own phone can be chosen too (D47).
  await page.goto('/nueva');
  await expect(page.getByRole('button', { name: 'Yo' })).toHaveAttribute('aria-pressed', 'true');
  await page.goto('/ajustes');
  await page.getByRole('button', { name: 'Borrar cuenta' }).click();
  await expect(page.getByRole('dialog')).toContainText('Se borra desde la app de tu celular');
});

test('a session closed from another place says so at once', async ({ page, browser, world }) => {
  await enter(page);
  await befriend(page, world, 'Beto');
  // Another browser opens the same account with the code.
  const other = await (await browser.newContext()).newPage();
  await other.goto('/');
  const [answer] = await Promise.all([other.waitForResponse('**/v1/logins'), other.getByRole('button', { name: /Ya tengo cuenta/ }).click()]);
  const { code } = (await answer.json()) as { code: string };
  await page.goto('/ajustes/abrir');
  await page.getByLabel('Código del otro aparato').fill(code);
  await page.getByRole('button', { name: 'Revisar' }).click();
  await page.getByRole('button', { name: 'Abrir ahí' }).click();
  await expect(other.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible();

  await other.goto('/ajustes/sesiones');
  await other.getByRole('button', { name: /^Cerrar: / }).click();
  await other.getByRole('dialog').getByRole('button', { name: 'Cerrar', exact: true }).click();
  await expect(page.getByText('Tu sesión se cerró. Si tienes la cuenta abierta en otro navegador', { exact: false })).toBeVisible();
  expect((await devices(other)).devices).toHaveLength(1);
  await other.context().close();
});

test('an expired session is explained when coming back', async ({ page, context }) => {
  await enter(page);
  // Away from the page first: an answer on its way would bring the cookie back.
  await page.goto('about:blank');
  await context.clearCookies();
  await page.goto('/');
  await expect(page.getByText('Tu sesión se cerró.', { exact: false })).toBeVisible();
  await expect(page.getByLabel('Tu nombre')).toBeVisible();
});

test('closing the session leaves nothing in the browser, and nothing sensitive was ever there', async ({ page, context, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.goto(`/amigos/${beto.person}`);
  await page.getByRole('button', { name: 'Cambiar nombre' }).click();
  await page.getByLabel('Nombre para ti').fill('Betito');
  await page.getByRole('button', { name: 'Guardar' }).click();
  await page.goto('/vincular');
  await expect(page.getByText(/\/i#f_/)).toBeVisible();
  const kept = await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage }));
  expect(kept).not.toMatch(/f_|d_|[0-9A-Z]{4}-[0-9A-Z]{4}|token|claim|Beto\b/);
  const [cookie] = await context.cookies();
  expect([cookie!.name, cookie!.httpOnly, cookie!.secure, cookie!.sameSite]).toEqual(['__Host-wake', true, true, 'Strict']);
  await page.goto('/ajustes');
  await page.getByRole('button', { name: 'Cerrar sesión' }).click();
  await expect(page.getByRole('dialog')).toContainText('la perderás');
  await page.getByRole('dialog').getByRole('button', { name: 'Cerrar sesión' }).click();
  await expect(page.getByText('Cerraste la sesión.')).toBeVisible();
  expect(await page.evaluate(() => Object.keys(localStorage))).toEqual(['prefs']);
});

test('delete the account', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.goto('/ajustes');
  await page.getByRole('button', { name: 'Borrar cuenta' }).click();
  await page.getByRole('button', { name: 'Borrar para siempre' }).click();
  await expect(page.getByText('Tu cuenta se borró.')).toBeVisible();
  await expect.poll(async () => (await beto.sync()).links.length).toBe(0);
});

test('with a phone: reduce here, never widen', async ({ page, world }) => {
  const [diego, ana] = [await world.phone('Diego'), await world.phone('Ana')];
  const invite = await diego.call<{ code: { secret: string } }>('createInvite');
  const { link } = await ana.call<{ link: { match: number } }>('acceptInvite', { body: { secret: invite.code.secret, grant: null }, approve: true });
  await diego.call('confirmLink', { params: { person: ana.person }, body: { match: link.match, grant: {} }, approve: true });
  await page.goto('/');
  const [answer] = await Promise.all([page.waitForResponse('**/v1/logins'), page.getByRole('button', { name: /Ya tengo cuenta/ }).click()]);
  await diego.call('approveLogin', { body: { code: ((await answer.json()) as { code: string }).code }, approve: true });
  await page.getByRole('link', { name: /^Amigos/ }).click();
  await expect(page.getByRole('heading', { name: 'Pueden despertarte' })).toBeVisible();
  await page.goto(`/amigos/${ana.person}`);
  await page.getByRole('button', { name: 'Pausar', exact: true }).click();
  await page.getByRole('button', { name: /^Hasta mañana/ }).click();
  await expect(page.getByText(/En pausa hasta mañana/).first()).toBeVisible();
  await page.getByRole('button', { name: 'Quitar permiso' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Quitar permiso' }).click();
  await expect(page.getByRole('heading', { name: 'Lo que le permites' })).toBeHidden();
  expect((await diego.sync()).links[0]!.i_allow).toBeNull();

  // When a repeated one stops being available (D57): from here only back to "later".
  await page.goto('/ajustes');
  await expect(page.getByText('Más tarde. «Al instante» se activa desde la app de tu celular.')).toBeVisible();
  await expect(page.getByRole('button', { name: /^Cambiar/ })).toBeHidden();
  await diego.tellRepeats('at_once');
  await page.reload();
  await page.getByRole('button', { name: /^Cambiar/ }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Avisar más tarde' }).click();
  await expect(page.getByText('Más tarde. «Al instante» se activa', { exact: false })).toBeVisible();
  expect((await diego.sync()).me.repeat_changes).toBe('later');
});

test('one that repeats, set by a friend: skip only the next one', async ({ page, world }) => {
  await world.until(20);
  const [diego, ana] = [await world.phone('Diego'), await world.phone('Ana')];
  const invite = await diego.call<{ code: { secret: string } }>('createInvite');
  const { link } = await ana.call<{ link: { match: number } }>('acceptInvite', { body: { secret: invite.code.secret, grant: null }, approve: true });
  await diego.call('confirmLink', { params: { person: ana.person }, body: { match: link.match, grant: {} }, approve: true });
  const { results } = await ana.call<{ results: { alarm: { alarm: string } }[] }>('createAlarm', { body: { request_id: crypto.randomUUID(), kind: 'at', to: [diego.person], date: new Date(world.clock() - 5 * 3_600_000).toISOString().slice(0, 10), local_time: '06:30', repeat: { weekdays: [1, 2, 3, 4, 5, 6, 7] } } });
  const { alarm } = results[0]!.alarm;
  await page.goto('/');
  const [answer] = await Promise.all([page.waitForResponse('**/v1/logins'), page.getByRole('button', { name: /Ya tengo cuenta/ }).click()]);
  await diego.call('approveLogin', { body: { code: ((await answer.json()) as { code: string }).code }, approve: true });
  await expect(page.getByText('De Ana')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Saltar la próxima' })).toBeHidden();
  await diego.call('acceptAlarm', { params: { alarm }, approve: true });
  await page.getByRole('button', { name: 'Saltar la próxima' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Saltar' }).click();
  await expect(page.getByText('Se salta: mañana')).toBeVisible();
  expect((await diego.sync()).incoming[0]!.repeat!.skip).toBe(new Date(world.clock() + 19 * 3_600_000).toISOString().slice(0, 10));
});

test('a limit of hours says from when it can be tried again', async ({ page }) => {
  await enter(page);
  await page.route('**/v1/invites', (route) => route.fulfill({ status: 429, headers: { 'retry-after': '18000' }, json: { error: 'rate_limited' } }));
  await page.goto('/vincular');
  await expect(page.getByText(/Se alcanzó el límite diario\. Podrás volver a intentarlo (hoy|mañana) a las \d\d:\d\d\./)).toBeVisible();
});

test.describe('installed', () => {
  test.use({ serviceWorkers: 'allow' });
  test('it opens without a connection and says so, without old states', async ({ page, context, world }) => {
    await enter(page);
    await befriend(page, world, 'Beto');
    await page.evaluate(() => navigator.serviceWorker.ready.then(() => null));
    await page.reload();
    await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible();
    await context.setOffline(true);
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Sin conexión' })).toBeVisible();
    await expect(page.getByText('Beto')).toBeHidden();
    const kept = await page.evaluate(async () => (await Promise.all((await caches.keys()).map(async (k) => (await (await caches.open(k)).keys()).map((r) => new URL(r.url).pathname)))).flat());
    expect(kept.some((path) => path.startsWith('/v1'))).toBe(false);
    await context.setOffline(false);
    await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible({ timeout: 15_000 });
  });
});
