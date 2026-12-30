import type { Page } from '@playwright/test';
import type { Snapshot } from '@wake/contract';
import { api, befriend, enter, expect, test } from './world.ts';

/** The same in every one that repeats, whatever happens (D55). */
const NOTE = 'Si deja de estar disponible, puede tardar unas horas en verse aquí.';
const status = (page: Page) => page.locator('.status-text');
async function time(page: Page, hour: string, minute: string): Promise<void> {
  await page.getByRole('spinbutton', { name: 'Hora' }).fill(hour);
  await page.getByRole('spinbutton', { name: 'Minutos' }).fill(minute);
}

test('create, edit and cancel an alarm at a time', async ({ page, world }) => {
  await world.until(20);
  await enter(page);
  const beto = await befriend(page, world, 'Beto', {});
  await page.getByRole('link', { name: 'Nueva alarma' }).first().click();
  await time(page, '06', '30');
  await expect(page.getByText('Dentro de su horario (05:00 a 22:00): sonará sin que tenga que aceptarla.')).toBeVisible();
  await expect(page.locator('.section-value').first()).toHaveText('Mañana');
  await time(page, '23', '10');
  await expect(page.getByText('Fuera de su horario (05:00 a 22:00): tendrá que aceptarla.')).toBeVisible();
  await time(page, '06', '30');
  await page.getByRole('radio', { name: 'Mañana' }).check();
  await page.getByLabel(/Mensaje/).fill('Exposición de Redes');
  await page.getByRole('button', { name: 'Guardar para Beto' }).click();
  await expect(status(page)).toHaveText('Lista en su celular');
  await expect(page.locator('.when-time')).toHaveText('06:30');
  const id = [...beto.alarms.keys()][0]!;

  await page.getByRole('button', { name: 'Editar' }).click();
  await time(page, '07', '15');
  await page.getByRole('button', { name: 'Guardar cambios' }).click();
  await expect(page.locator('.when-time')).toHaveText('07:15');
  await expect(status(page)).toHaveText('Lista en su celular');
  await expect.poll(() => beto.alarms.get(id)?.text).toBe('Exposición de Redes');

  // Moving a kept alarm out of the schedule is refused (D33).
  await page.getByRole('button', { name: 'Editar' }).click();
  await time(page, '23', '30');
  await page.getByRole('button', { name: 'Guardar cambios' }).click();
  await expect(page.getByText('Una alarma guardada no se puede mover fuera de su horario')).toBeVisible();
  await page.getByRole('button', { name: 'Cerrar' }).click();

  beto.off();
  await page.getByRole('button', { name: 'Cancelar alarma' }).click();
  await page.getByRole('button', { name: 'Sí, cancelar' }).click();
  await expect(status(page)).toHaveText('Cancelación pendiente: aún puede sonar');
  beto.on();
  await expect(status(page)).toHaveText('Cancelada');
  await page.getByRole('link', { name: 'Actividad' }).click();
  await expect(page.getByRole('heading', { name: 'Resultados' })).toBeVisible();
  await expect(page.locator('.pill', { hasText: 'Cancelada' })).toBeVisible();
});

test('limits are explained before sending, and the server has the last word', async ({ page, world }) => {
  await world.until(20);
  await enter(page);
  const beto = await befriend(page, world, 'Beto', { alarms_per_day: 1 });
  await page.goto(`/nueva?para=${beto.person}`);
  await time(page, '06', '30');
  await page.getByRole('button', { name: 'Guardar para Beto' }).click();
  await expect(status(page)).toHaveText('Lista en su celular');
  await page.goto(`/nueva?para=${beto.person}`);
  await time(page, '06', '35');
  await expect(page.getByText('Ya tiene 1 tuyas el mismo día, que es su límite.')).toBeVisible();
  await expect(page.getByText('Ya tiene una tuya a las 06:30. Deja al menos 10 minutos.')).toBeVisible();
  await page.getByRole('button', { name: 'Guardar para Beto' }).click();
  await expect(page.getByText('Llegaste al límite de alarmas para esta persona.')).toBeVisible();
});

test('the same alarm for several, each one with its own state', async ({ page, world }) => {
  await world.until(20);
  await enter(page);
  await befriend(page, world, 'Beto');
  await befriend(page, world, 'Lucía', { mode: 'ask' });
  await page.goto('/nueva');
  await page.getByRole('button', { name: 'Guardar', exact: true }).click();
  await expect(page.getByText('Elige al menos a una persona.')).toBeVisible();
  await page.getByRole('button', { name: 'Beto', exact: true }).click();
  await page.getByRole('button', { name: 'Lucía', exact: true }).click();
  await time(page, '06', '30');
  await expect(page.getByText('Tendrá que aceptarla antes.')).toBeVisible();
  await page.getByRole('button', { name: 'Guardar para Beto y Lucía' }).click();
  const panel = page.locator('.panel');
  await expect(panel.getByRole('link', { name: /Beto.*Lista en su celular/ })).toBeVisible();
  await expect(panel.getByRole('link', { name: /Lucía.*Esperando que la acepte/ })).toBeVisible();
  await expect(page.locator('.pill', { hasText: 'Esperando que la acepte (1 de 2)' })).toBeVisible();
  await page.getByRole('button', { name: 'Cancelar todas' }).click();
  await page.getByRole('button', { name: 'Sí, cancelar' }).click();
  await expect(panel.locator('.state-line', { hasText: 'Cancelada' })).toHaveCount(2);
});

test('one that repeats waits to be accepted and then only says "Programada"', async ({ page, world }) => {
  await world.until(20);
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.goto(`/nueva?para=${beto.person}`);
  await time(page, '06', '30');
  for (const day of ['Lunes', 'Miércoles', 'Viernes']) await page.getByRole('button', { name: day }).click();
  await expect(page.getByText('Lun, mié y vie')).toBeVisible();
  await expect(page.getByText('Al repetirse, tendrá que aceptarla. Termina sola a los 30 días.')).toBeVisible();
  await expect(page.getByText(NOTE)).toBeVisible();
  await page.getByRole('button', { name: 'Guardar para Beto' }).click();
  await expect(status(page)).toHaveText('Esperando que la acepte');
  const [alarm] = (await api<Snapshot>(page, 'GET', '/v1/sync')).outgoing;
  await beto.call('acceptAlarm', { params: { alarm: alarm!.alarm }, approve: true });
  await expect(status(page)).toHaveText('Programada');
  await expect(page.locator('.panel').getByText(NOTE)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Editar' })).toBeHidden();
});

test('an hour of 12, and the time field with the keyboard', async ({ page, world }) => {
  await world.until(20);
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  await page.goto('/ajustes');
  await page.getByRole('radio', { name: '12 horas' }).check();
  await page.goto(`/nueva?para=${beto.person}`);
  await time(page, '11', '55');
  await page.getByRole('radio', { name: 'p. m.' }).check();
  await page.getByRole('spinbutton', { name: 'Hora' }).press('ArrowUp');
  await expect(page.getByRole('spinbutton', { name: 'Hora' })).toHaveValue('12');
  await page.getByRole('spinbutton', { name: 'Minutos' }).press('PageUp');
  await expect(page.getByRole('spinbutton', { name: 'Minutos' })).toHaveValue('00');
  await page.getByRole('button', { name: 'Guardar para Beto' }).click();
  await expect(page.locator('.when-time')).toHaveText('12:00 p. m.');
});

test('one of two is refused: it says for whom it is already set', async ({ page, world }) => {
  await enter(page);
  const ana = await befriend(page, world, 'Ana');
  const beto = await befriend(page, world, 'Beto');
  await page.goto(`/nueva?para=${ana.person},${beto.person}`);
  const save = page.getByRole('button', { name: 'Guardar para Ana y Beto' });
  await expect(save).toBeEnabled();
  // Beto takes the permission away while the form is open.
  await page.route('**/v1/alarms', async (route) => { await beto.call('revokeGrant', { params: { person: (await api<{ me: { person: string } }>(page, 'GET', '/v1/sync')).me.person } }); await route.continue(); }, { times: 1 });
  await save.click();
  const told = page.getByRole('alert').filter({ hasText: 'Ya se envió a Ana' });
  await expect(told).toBeVisible();
  expect((await told.boundingBox())!.width).toBeGreaterThan(100);
});
