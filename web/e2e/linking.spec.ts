import type { Link } from '@wake/contract';
import { ALWAYS, api, befriend, enter, expect, test } from './world.ts';

test('a new person says a name, invites, chooses the number and is linked', async ({ page, world }) => {
  await page.goto('/');
  await expect(page.getByText('En la web no se te puede despertar')).toBeVisible();
  await page.getByRole('button', { name: 'Empezar' }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByLabel('Tu nombre').fill('Diego');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Todavía no tienes amigos vinculados' })).toBeVisible();

  await page.getByRole('button', { name: 'Invitar' }).click();
  await expect(page.getByText(/\/i#f_/)).toBeVisible();
  await page.getByRole('radio', { name: 'Código' }).check();
  const code = await page.getByText(/^[0-9A-Z]{4}-[0-9A-Z]{4}$/).innerText();
  await page.getByRole('radio', { name: 'QR' }).check();
  await expect(page.getByRole('img', { name: /QR/ })).toBeVisible();

  const beto = await world.phone('Beto');
  const { link } = await beto.call<{ link: Link }>('acceptInvite', { body: { secret: code, grant: ALWAYS }, approve: true });
  // It appears by itself, without reloading.
  await page.getByRole('button', { name: '¿Qué número te dice Beto?' }).click();
  await expect(page.getByRole('button', { name: 'Continuar' })).toHaveAttribute('aria-disabled', 'true');
  await page.getByRole('button', { name: String(link.match), exact: true }).click();
  await page.getByRole('button', { name: `Confirmar el ${link.match}` }).click();
  await expect(page.getByText('Tú y Beto están vinculados')).toBeVisible();
  await page.getByRole('button', { name: 'Ver ficha' }).click();
  await expect(page.getByRole('heading', { name: 'Lo que te permite' })).toBeVisible();
  await expect(page.getByText('a cualquier hora', { exact: true })).toBeVisible();
});

test('a wrong number cancels everything', async ({ page, world }) => {
  await enter(page);
  const { code } = await api<{ code: { secret: string } }>(page, 'POST', '/v1/invites');
  const beto = await world.phone('Beto');
  const { link } = await beto.call<{ link: Link }>('acceptInvite', { body: { secret: code.secret, grant: null }, approve: true });
  await page.goto(`/vincular/${beto.person}`);
  const numbers = page.getByRole('group', { name: /número/ }).getByRole('button');
  const texts = await numbers.allInnerTexts();
  await numbers.nth(texts.findIndex((n) => Number(n) !== link.match)).click();
  await page.getByRole('button', { name: /Confirmar el/ }).click();
  await expect(page.getByText('La vinculación se anuló', { exact: true })).toBeVisible();
  await expect.poll(async () => (await beto.sync()).links.length).toBe(0);
});

test('opening an invitation link accepts nothing until both confirm', async ({ page, world }) => {
  const ana = await world.phone('Ana');
  const { link } = await ana.call<{ link: { secret: string } }>('createInvite');
  await page.goto(`/i#${link.secret}`);
  await expect(page.getByRole('heading', { name: 'Te invitaron a vincularte' })).toBeVisible();
  // The secret does not stay in the address, and a reload does not lose it.
  expect(page.url()).not.toContain('f_');
  await page.reload();
  await page.getByLabel('Tu nombre').fill('Diego');
  await page.getByRole('button', { name: 'Empezar' }).click();
  await expect(page.getByRole('heading', { name: 'Ana quiere vincularse contigo' })).toBeVisible();
  await expect(page.getByText('No podrá despertarte: en la web no suena nada.')).toBeVisible();
  expect((await ana.sync()).links).toHaveLength(0);

  await page.getByRole('button', { name: 'Aceptar' }).click();
  await expect(page.getByRole('heading', { name: 'Dile este número a Ana' })).toBeVisible();
  const said = Number(await page.locator('.match').innerText());
  const [waiting] = (await ana.sync()).links;
  expect(waiting!.match_options).toContain(said);
  await ana.call('confirmLink', { params: { person: waiting!.person }, body: { match: said, grant: ALWAYS }, approve: true });
  await expect(page.getByText('Tú y Ana están vinculados')).toBeVisible();
});

test('codes that do not work are explained', async ({ page }) => {
  await enter(page);
  await page.goto('/vincular/codigo');
  const field = page.getByLabel('Código o enlace');
  await field.fill('ABC');
  await page.keyboard.press('Enter');
  await expect(page.getByText('Ese código no tiene la forma correcta', { exact: false })).toBeVisible();
  await field.fill('d_AbCdEfGhIjKlMnOpQrStUv');
  await page.keyboard.press('Enter');
  await expect(page.getByText('Ese código es para abrir una cuenta')).toBeVisible();
  const own = await api<{ code: { secret: string } }>(page, 'POST', '/v1/invites');
  await field.fill(own.code.secret);
  await page.keyboard.press('Enter');
  await expect(page.getByText('Esa invitación es tuya')).toBeVisible();
  await page.getByRole('button', { name: 'Escribir un código' }).click();
  await page.getByLabel('Código o enlace').fill('0000-0000');
  await page.keyboard.press('Enter');
  await expect(page.getByText('Ese código no existe, ya se usó o venció')).toBeVisible();
});

test('own name, group, block and remove', async ({ page, world }) => {
  await enter(page);
  const beto = await befriend(page, world, 'Beto');
  const ana = await befriend(page, world, 'Ana');
  await page.goto('/amigos');
  const colors = await page.locator('main .avatar').evaluateAll((all) => all.map((a) => getComputedStyle(a).backgroundColor));
  expect(colors).toHaveLength(2);
  expect(new Set(colors).size).toBe(2);
  await page.goto(`/amigos/${beto.person}`);
  await page.getByRole('button', { name: 'Cambiar nombre' }).click();
  await page.getByLabel('Nombre para ti').fill('Betito');
  await page.getByRole('button', { name: 'Guardar' }).click();
  await expect(page.getByRole('heading', { name: 'Betito' })).toBeVisible();

  await page.getByRole('link', { name: 'Nuevo grupo' }).click();
  await page.getByLabel('Nombre del grupo').fill('Exposición');
  await page.getByRole('checkbox', { name: 'Betito' }).check();
  await page.getByRole('checkbox', { name: 'Ana' }).check();
  await page.getByRole('button', { name: 'Guardar' }).click();
  await expect(page.getByRole('link', { name: /Exposición/ })).toContainText('2 amigos');
  await page.reload();
  await expect(page.getByRole('link', { name: /Exposición/ })).toBeVisible();

  await page.goto(`/amigos/${ana.person}`);
  await page.getByRole('button', { name: 'Bloquear' }).click();
  await expect(page.getByRole('dialog')).toContainText('Puedes desbloquear en Ajustes');
  await page.getByRole('dialog').getByRole('button', { name: 'Bloquear' }).click();
  await expect(page.getByRole('link', { name: /Exposición/ })).toContainText('1 amigo');
  await page.goto(`/amigos/${beto.person}`);
  await page.getByRole('button', { name: 'Quitar' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Quitar' }).click();
  await expect(page.getByRole('heading', { name: 'Todavía no tienes amigos vinculados' })).toBeVisible();
  await page.goto('/ajustes');
  await expect(page.getByRole('heading', { name: 'Bloqueados' })).toBeVisible();
  // This account has no phone, so nobody can wake it (D63).
  await page.getByRole('button', { name: 'Desbloquear: Ana' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Desbloquear' }).click();
  await expect(page.getByRole('heading', { name: 'Bloqueados' })).toBeHidden();
});

test('too many invitations: it says what to do', async ({ page }) => {
  await enter(page);
  for (let i = 0; i < 5; i++) await api(page, 'POST', '/v1/invites');
  await page.goto('/vincular');
  await expect(page.getByText('Tienes 5 invitaciones sin usar, que es el máximo.')).toBeVisible();
  await page.getByRole('button', { name: 'Ver invitaciones' }).click();
  await page.getByRole('button', { name: 'Anular' }).first().click();
  await expect(page.getByRole('button', { name: 'Anular' })).toHaveCount(4);
  await page.goto('/vincular');
  await expect(page.getByText(/\/i#f_/)).toBeVisible();
});
