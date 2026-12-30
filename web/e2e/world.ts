/**
 * The real server, in memory and on its own ports, with simulated phones that ring by themselves. The clock of the server and of the
 * phones can be moved forward: waiting ten minutes for "it did not arrive" would take ten minutes.
 */
import { test as base, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import type { Link } from '@wake/contract';
import type { z } from 'zod';
import type { GrantSettings as GrantSchema } from '@wake/contract';
import { readConfig } from '../../server/src/config.ts';
import { NodeServer } from '../../server/src/node-server.ts';
import { FcmV1Sender, readServiceAccount } from '../../server/src/push.ts';
import { Keys, randomText } from '../../server/src/secrets.ts';
import { FakeFcm, fakeServiceAccount } from '../../tools/src/fake-fcm.ts';
import { follow } from '../../tools/src/follow.ts';
import { Phone } from '../../tools/src/phone.ts';
import { ORIGIN, PORTS } from '../playwright.config.ts';

export type Allows = z.input<typeof GrantSchema> | null;
export const ALWAYS: Allows = { start_min: 0, end_min: 1440 };

export class Friend extends Phone {
  private stopping: AbortController | null = null;
  private readonly fcm: string;
  constructor(server: string, fcm: string, clock: () => number) {
    super({ server, clock });
    this.fcm = fcm;
  }
  on(): void {
    if (this.stopping) return;
    this.stopping = new AbortController();
    this.needsSync = true;
    void follow(this, this.fcm, this.stopping.signal);
  }
  /** Turned off, or without a connection: messages wait and nothing is answered. */
  off(): void {
    this.stopping?.abort();
    this.stopping = null;
  }
}

export class World {
  private shift = 0;
  private readonly friends: Friend[] = [];
  private server!: NodeServer;
  private fcm!: Awaited<ReturnType<FakeFcm['listen']>>;
  private web!: { url: string; close(): Promise<void> };
  readonly clock = (): number => Date.now() + this.shift;

  async open(): Promise<this> {
    this.fcm = await new FakeFcm({ now: this.clock }).listen(PORTS.fcm);
    this.server = new NodeServer({
      ...readConfig({ ALLOWED_ORIGINS: ORIGIN, SIGNUPS_PER_ADDRESS: '10000', SIGNUPS_PER_NETWORK: '10000', SIGNUPS_PER_DAY: '10000' }),
      // The limits by minute have their own tests in server/. Here every test comes from the same address.
      brake: async () => true,
      dataDir: null, now: this.clock, keys: new Keys(randomText(32)), push: new FcmV1Sender(readServiceAccount(fakeServiceAccount(this.fcm.url)), { now: this.clock, endpoint: this.fcm.url }),
    });
    this.web = await this.server.listen(PORTS.server);
    return this;
  }
  async close(): Promise<void> {
    for (const friend of this.friends) friend.off();
    await this.web.close();
    await this.fcm.close();
  }

  /** Time passes for the server and for the phones, not for the page, which takes the hour from the server. */
  async pass(ms: number): Promise<void> {
    this.shift += ms;
    await this.server.runDue();
  }
  /** Until this hour of Lima, today or tomorrow. */
  async until(hour: number): Promise<void> {
    const day = 86_400_000;
    const present = (this.clock() - 5 * 3_600_000) % day;
    await this.pass((hour * 3_600_000 - present + day) % day);
  }

  async phone(name: string): Promise<Friend> {
    const friend = new Friend(this.web.url, this.fcm.url, this.clock);
    await friend.register(name);
    this.friends.push(friend);
    friend.on();
    return friend;
  }
}

/** With the session of the page, as the page does it. */
export const api = <T>(page: Page, method: string, path: string, body?: unknown): Promise<T> =>
  page.evaluate(async ([method, path, body]) => {
    const response = await fetch(path as string, { method: method as string, ...(body !== undefined && { body: JSON.stringify(body), headers: { 'content-type': 'application/json' } }) });
    if (!response.ok) throw new Error(`${response.status} ${await response.text()}`);
    return response.json();
  }, [method, path, body] as const) as Promise<T>;

/** An account of the web, already inside. */
export async function enter(page: Page, name = 'Diego'): Promise<void> {
  await page.goto('/ajustes');
  await expect(page.getByLabel('Tu nombre')).toBeVisible();
  await api(page, 'POST', '/v1/people', { kind: 'web', name, label: 'Chrome en Windows', zone: 'America/Lima' });
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Alarmas', level: 1 })).toBeVisible();
}

/** Linked without going through the screens, which have their own test. */
export async function befriend(page: Page, world: World, name: string, allows: Allows = ALWAYS): Promise<Friend> {
  const friend = await world.phone(name);
  const invite = await api<{ code: { secret: string } }>(page, 'POST', '/v1/invites');
  const { link } = await friend.call<{ link: Link }>('acceptInvite', { body: { secret: invite.code.secret, grant: allows }, approve: true });
  await api(page, 'POST', `/v1/links/${friend.person}/confirm`, { match: link.match, grant: null });
  return friend;
}

export const test = base.extend<{ quiet: void }, { world: World }>({
  world: [async ({}, use) => {
    const world = await new World().open();
    await use(world);
    await world.close();
  }, { scope: 'worker', auto: true }],
  /** A broken page or something that the policy stopped fails the test, even if everything looks fine. */
  quiet: [async ({ page }, use) => {
    const found: string[] = [];
    page.on('pageerror', (error) => found.push(error.message));
    page.on('console', (message) => { if (message.type() === 'error' && !/Failed to load resource|WebSocket connection/.test(message.text())) found.push(message.text()); });
    await use();
    expect(found).toEqual([]);
  }, { auto: true }],
});
export { expect };
