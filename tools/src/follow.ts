import type { FakeMessage } from './fake-fcm.ts';
import type { Phone } from './phone.ts';

/** Keeps a simulated phone alive with the real clock: it asks the fake FCM, rings and tells the server. */
export async function follow(phone: Phone, fcmUrl: string, stop: AbortSignal, o: { onRing?: (alarm: string) => void } = {}): Promise<void> {
  let rung = '';
  const ticking = setInterval(() => {
    phone.tick();
    const [id = ''] = phone.sounding;
    if (id !== rung && id) o.onRing?.(id);
    rung = id;
    if (phone.queue.length > 0 || phone.needsSync) void work();
  }, 250);
  let working = false;
  const work = async (): Promise<void> => {
    if (working) return;
    working = true;
    try {
      await (phone.needsSync ? phone.synchronize() : phone.upload());
    } catch {
      // Without a network: it stays in the queue.
    } finally {
      working = false;
    }
  };
  while (!stop.aborted) {
    try {
      const response = await fetch(`${fcmUrl}/devices/${encodeURIComponent(phone.push_id)}/messages?wait=25`, { signal: stop });
      for (const { data } of ((await response.json()) as { messages: FakeMessage[] }).messages) phone.receive(data);
    } catch {
      if (!stop.aborted) await new Promise((resolve) => setTimeout(resolve, 1000));
    }
  }
  clearInterval(ticking);
}
