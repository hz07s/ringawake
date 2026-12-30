/** That the Worker gives the page as it must: the page, any inner address, its files, their headers, and `/v1` without touching it. */
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

export const DIST = fileURLToPath(new URL('../../web/dist/', import.meta.url));

export async function checkPage(url: string): Promise<void> {
  const block = /^\/\*\n((?: {2}.+\n)+)/.exec(readFileSync(`${DIST}_headers`, 'utf8'))![1]!;
  const wanted = block.trimEnd().split('\n').map((line) => /^\s+([^:]+): (.+)$/.exec(line)!.slice(1) as [string, string]);
  const html = readFileSync(`${DIST}index.html`, 'utf8');
  for (const path of ['/', '/ajustes/sesiones', '/i', '/amigos/0123?x=1']) {
    // As a browser asks for a page. Without this, the answer of a missing file is not always the same.
    const response = await fetch(url + path, { headers: { 'sec-fetch-mode': 'navigate', accept: 'text/html' } });
    assert.equal(response.status, 200, path);
    assert.match(response.headers.get('content-type')!, /^text\/html/, path);
    assert.equal(await response.text(), html, path);
    for (const [name, value] of wanted) assert.equal(response.headers.get(name), value, `${path} ${name}`);
  }
  for (const file of readdirSync(`${DIST}assets`)) {
    const response = await fetch(`${url}/assets/${file}`);
    assert.equal(response.status, 200, file);
    assert.match(response.headers.get('cache-control')!, /immutable/, file);
    assert.doesNotMatch(response.headers.get('content-type')!, /html/, file);
    await response.arrayBuffer();
  }
  const worker = await fetch(`${url}/sw.js`);
  assert.equal(worker.headers.get('cache-control'), 'no-cache');
  assert.match(await worker.text(), /caches\.open/);
  // The API is never answered with the page, not even an address that does not exist.
  for (const [path, status, error] of [['/v1/sync', 401, 'unauthorized'], ['/v1/nothing', 404, 'not_found'], ['/v1', 404, 'not_found']] as const) {
    const response = await fetch(url + path, { headers: { 'sec-fetch-mode': 'navigate', accept: 'text/html' } });
    assert.equal(response.status, status, path);
    assert.deepEqual(await response.json(), { error }, path);
    assert.equal(response.headers.get('cache-control'), 'no-store', path);
  }
}
