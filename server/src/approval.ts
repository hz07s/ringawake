import { sha256, toHex, utf8 } from './bytes.ts';
import type { Bytes } from './bytes.ts';

/**
 * Proof that someone put their fingerprint or PIN on the phone that rings (S3): a signature with an EC P-256 key of
 * Android Keystore that asks for it at every use. What it proves and what it does not is in contract/README.md.
 */
export async function approvalMessage(o: { method: string; path: string; person: string; device: string; nonce: string; body: Uint8Array }): Promise<string> {
  return ['wake/approval/1', o.method, o.path, o.person, o.device, o.nonce, toHex(await sha256(o.body as Bytes))].join('\n');
}

/** Header `x-approval: <nonce>.<signature>`, both in base64url without padding. */
export function parseApproval(header: string): { nonce: string; signature: Bytes } | null {
  const match = /^([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{80,110})$/.exec(header);
  if (!match) return null;
  try {
    return { nonce: match[1]!, signature: Uint8Array.from(atob(match[2]!.replaceAll('-', '+').replaceAll('_', '/')), (c) => c.charCodeAt(0)) };
  } catch {
    return null;
  }
}

export async function importApprovalKey(spki: string): Promise<CryptoKey | null> {
  try {
    const bytes = Uint8Array.from(atob(spki), (c) => c.charCodeAt(0));
    return await crypto.subtle.importKey('spki', bytes, { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  } catch {
    return null;
  }
}

export async function verifyApproval(spki: string, message: string, der: Bytes): Promise<boolean> {
  const [key, raw] = [await importApprovalKey(spki), rawSignature(der)];
  return key !== null && raw !== null && crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, raw, utf8(message));
}

/** Java signs in DER; Web Crypto wants the two numbers of 32 bytes, one after the other. */
function rawSignature(der: Bytes): Bytes | null {
  if (der[0] !== 0x30 || der[1] !== der.length - 2) return null;
  const out = new Uint8Array(64);
  let at = 2;
  for (const end of [32, 64]) {
    const length = der[at + 1];
    if (der[at] !== 0x02 || length === undefined || at + 2 + length > der.length) return null;
    let number = der.subarray(at + 2, at + 2 + length);
    while (number.length > 32 && number[0] === 0) number = number.subarray(1);
    if (number.length > 32) return null;
    out.set(number, end - number.length);
    at += 2 + length;
  }
  return at === der.length ? out : null;
}
