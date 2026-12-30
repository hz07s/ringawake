/** Writes contract/generated: the same contract for whoever does not read TypeScript. `npm run generate` at the root. */
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { createHash, generateKeyPairSync, sign } from 'node:crypto';
import { z } from 'zod';
import { ERROR_CODES, LIMITS, DEFAULT_GRANT } from '../src/index.ts';
import { ROUTES } from '../src/routes.ts';
import type { Route } from '../src/routes.ts';
import * as schemas from '../src/schemas.ts';
import { MAY_RING_AGAIN, REPEAT_TRANSITIONS, STATES, TRANSITIONS } from '../src/states.ts';

const text = (value: unknown) => `${JSON.stringify(value, null, 2)}\n`;

export function generated(): Record<string, string> {
  const registry = z.registry<{ id: string }>();
  const names = new Map<unknown, string>();
  for (const [name, schema] of Object.entries(schemas).sort(([a], [b]) => (a < b ? -1 : 1))) {
    if (!(schema instanceof z.ZodType)) continue;
    registry.add(schema, { id: name });
    names.set(schema, name);
  }
  const { schemas: found } = z.toJSONSchema(registry, { io: 'input', uri: (id) => `#/$defs/${id}` }) as { schemas: Record<string, Record<string, unknown>> };
  const all = Object.fromEntries(Object.entries(found).map(([name, { $schema: _schema, $id: _id, ...rest }]) => [name, rest]));
  const routes = Object.fromEntries((Object.entries(ROUTES) as [string, Route][]).map(([name, r]) =>
    [name, { method: r.method, path: r.path, auth: r.auth, approval: r.approval ?? 'never', body: r.body ? names.get(r.body) : null, answer: names.get(r.answer) }]));
  return {
    'schemas.json': text({ $schema: 'https://json-schema.org/draft/2020-12/schema', $defs: all }),
    'routes.json': text(routes),
    'states.json': text({ states: STATES, transitions: TRANSITIONS, repeat_transitions: REPEAT_TRANSITIONS, may_ring_again: MAY_RING_AGAIN, pushed: schemas.PUSHED_STATES }),
    'limits.json': text({ limits: LIMITS, default_grant: DEFAULT_GRANT, errors: ERROR_CODES }),
  };
}

if (import.meta.main) {
  const folder = new URL('../generated/', import.meta.url);
  mkdirSync(folder, { recursive: true });
  for (const [name, content] of Object.entries(generated())) writeFileSync(new URL(name, folder), content);

  // The signature changes every time, so it is only made if it is missing.
  const file = new URL('../vectors/approval.json', import.meta.url);
  const v = JSON.parse(readFileSync(file, 'utf8')) as Record<string, string>;
  if (!v.signature_der) {
    const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
    v.message = ['wake/approval/1', v.method, v.path, v.person, v.device, v.nonce, createHash('sha256').update(v.body!).digest('hex')].join('\n');
    v.public_key = publicKey.export({ format: 'der', type: 'spki' }).toString('base64');
    v.signature_der = sign('sha256', Buffer.from(v.message), privateKey).toString('base64');
    writeFileSync(file, text(v));
  }
}
