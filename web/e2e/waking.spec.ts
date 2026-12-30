import type { Page } from '@playwright/test';
import type { Outgoing, Snapshot } from '@wake/contract';
import { api, befriend, enter, expect, test } from './world.ts';

const MINUTE = 60_000;
const status = (page: Page) => page.locator('.status-text');
async function wake(page: Page, name: string, message?: string): Promise<void> {
  await page.getByRole('button', { name: `Despertar a ${name}` }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText(`¿Despertar a ${name} ahora?`);
  if (message) await dialog.getByLabel(/Mensaje/).fill(message);
  await dialog.getByRole('button', { name: 'Despertar', exact: true }).click();
}
const outgoing = async (page: Page): Promise<Outgoing[]> => (await api<Snapshot>(page, 'GET', '/v1/sync')).outgoing;

test('wake now, followed live until "I am awake"', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.getByRole('button', { name: 'Despertar a Beto' }).click();
  // Closing the question sends nothing.
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeHidden();
  expect(await outgoing(page)).toHaveLength(0);

  await wake(page, 'Beto', 'Tu exposición es a las 8');
  await expect(status(page)).toHaveText('Sonando');
  await expect(page.getByText('«Tu exposición es a las 8»')).toBeVisible();
  await expect(page.locator('[aria-current=step]')).toHaveText('Sonando');
  beto.stop();
  await expect(status(page)).toHaveText('La apagó. Aún no ha confirmado que despertó');
  await expect(page.getByRole('button', { name: 'Cancelar alarma' })).toBeVisible();
  beto.awake([...beto.alarms.keys()][0]!);
  await expect(status(page)).toHaveText('Confirmó que despertó');
  await expect(page.getByRole('button', { name: 'Cancelar alarma' })).toBeHidden();
});

test('nobody stops it, and then it rings again too soon', async ({ page, world }) => {
  await enter(page);
  await befriend(page, world, 'Beto');
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Sonando');
  await world.pass(2 * MINUTE);
  await expect(status(page)).toHaveText('Nadie la apagó todavía. Volverá a sonar');
  for (let i = 0; i < 6; i++) { await world.pass(MINUTE + 1000); await page.waitForTimeout(400); }
  await expect(status(page)).toHaveText('Sonó y nadie la apagó. Llámale');
  await expect(page.getByText('El número está solo en tu celular.')).toBeVisible();
  await page.getByRole('button', { name: 'Despertar otra vez' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Despertar', exact: true }).click();
  await expect(page.getByRole('dialog')).toContainText('Espera 5 minutos desde que terminó la anterior.');
});

test('it does not arrive: it says so at the minute, and later that it will not ring', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await expect.poll(() => beto.needsSync).toBe(false);
  beto.off();
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Enviando');
  await world.pass(61_000);
  await expect(status(page)).toHaveText('No ha llegado. Llámale');
  await expect(page.getByText(/Todavía puede sonar hasta las \d\d:\d\d/)).toBeVisible();
  await expect(page.getByText('El número está solo en tu celular.')).toBeVisible();
  await world.pass(9 * MINUTE);
  await expect(status(page)).toHaveText('No llegó. Ya no sonará');
});

test('cancelling what rings does not say that it is quiet until the phone is', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Sonando');
  beto.off();
  await page.getByRole('button', { name: 'Cancelar alarma' }).click();
  await page.getByRole('button', { name: 'Sí, cancelar' }).click();
  await expect(page.getByText('Cancelación enviada. Sigue sonando hasta que su celular la reciba.')).toBeVisible();
  await expect(status(page)).toHaveText('Sonando');
  await expect(page.getByRole('button', { name: 'Cancelar alarma' })).toBeHidden();
  beto.on();
  await expect(status(page)).toHaveText('Cancelada');
  expect(beto.sounding).toHaveLength(0);
});

test('revoked: nothing changes on the screen, and the answer does not say why', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible();
  await beto.call('revokeGrant', { params: { person: (await api<Snapshot>(page, 'GET', '/v1/sync')).me.person } });
  await page.waitForTimeout(500);
  await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeVisible();
  await wake(page, 'Beto');
  await expect(page.getByRole('dialog')).toContainText('No disponible ahora');
  expect(beto.sounding).toHaveLength(0);
});

test('without a connection it does not wake anybody nor keep it for later', async ({ page, context, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.getByRole('button', { name: 'Despertar a Beto' }).click();
  await context.setOffline(true);
  await expect(page.getByText('Sin conexión no se puede despertar a nadie. No se guarda para después.')).toBeVisible();
  await expect(page.getByText(/Sin conexión\. Esto es lo que se sabía a las \d\d:\d\d\./)).toBeAttached();
  const button = page.getByRole('dialog').getByRole('button', { name: 'Despertar', exact: true });
  await expect(button).toHaveAttribute('aria-disabled', 'true');
  await button.click({ force: true });
  await context.setOffline(false);
  await expect(button).not.toHaveAttribute('aria-disabled', 'true');
  await page.waitForTimeout(1000);
  expect(beto.alarms.size).toBe(0);
  await expect(page.getByText(/Esto es lo que se sabía/)).toBeHidden();
});

test('the answer is lost: it is not sent again by itself, and repeating does not ring twice', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  let lost = 0;
  await page.route('**/v1/alarms', async (route) => {
    if (lost++ > 0) return route.continue();
    await route.fetch();
    await route.abort();
  });
  await wake(page, 'Beto');
  await expect(page.getByRole('dialog')).toContainText('no sabemos si salió');
  await page.waitForTimeout(1500);
  expect(lost).toBe(1);
  await page.getByRole('dialog').getByRole('button', { name: 'Despertar', exact: true }).click();
  await expect(status(page)).toHaveText('Sonando');
  expect(beto.alarms.size).toBe(1);
});

test('an answer that comes later than the live channel does not bring back an old state', async ({ page, world }) => {
  await enter(page);
  await befriend(page, world, 'Beto');
  await page.route('**/v1/alarms', async (route) => {
    const response = await route.fetch();
    await new Promise((resolve) => setTimeout(resolve, 1500));
    await route.fulfill({ response });
  });
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Sonando');
});

test('outside the schedule nobody shows as ready, but waking can still be tried (D67)', async ({ page, world }) => {
  await world.until(23);
  await enter(page);
  await befriend(page, world, 'Beto', { start_min: 300, end_min: 1320 });
  await expect(page.locator('.doubt', { hasText: 'Fuera de su horario' })).toBeVisible();
  await expect(page.locator('.good')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Despertar a Beto' })).toBeEnabled();
  await world.until(9);
  await page.reload();
  await expect(page.locator('.good', { hasText: 'Listo' })).toBeVisible();
});

/** A channel that a proxy leaves hanging, or that died while the computer slept: the browser says nothing. */
const deafen = (page: Page, from: 'start' | 'later') => page.addInitScript((from) => {
  const Real = window.WebSocket;
  const own = window as unknown as { deaf: boolean; opened: number };
  own.deaf = from === 'start';
  own.opened = 0;
  window.WebSocket = class extends Real {
    constructor(url: string | URL) {
      super(url);
      own.opened++;
      const mute = own.opened;
      for (const type of ['open', 'message', 'close']) super.addEventListener(type, (e) => { if (own.deaf && (from === 'start' || mute === 1)) e.stopImmediatePropagation(); });
    }
  };
}, from);

test('a channel that never opens: it goes on asking, and says what happens', async ({ page, world }) => {
  test.setTimeout(90_000);
  await deafen(page, 'start');
  await enter(page);
  await befriend(page, world, 'Beto');
  await page.reload();
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Sonando', { timeout: 40_000 });
});

test('a channel that died while the computer slept is noticed on coming back', async ({ page, world }) => {
  test.setTimeout(90_000);
  await deafen(page, 'later');
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.reload();
  await wake(page, 'Beto');
  await expect(status(page)).toHaveText('Sonando');
  await page.evaluate(() => {
    (window as unknown as { deaf: boolean }).deaf = true;
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await page.waitForTimeout(1000);
  beto.stop();
  await expect(status(page)).toHaveText('La apagó. Aún no ha confirmado que despertó', { timeout: 15_000 });
});
