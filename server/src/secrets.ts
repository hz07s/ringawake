import type { Bytes } from './bytes.ts';
import { sha256, toBase64Url, toHex, utf8 } from './bytes.ts';

export const randomHex = (bytes: number): string => toHex(crypto.getRandomValues(new Uint8Array(bytes)));
export const randomText = (bytes: number): string => toBase64Url(crypto.getRandomValues(new Uint8Array(bytes)));

/** The secrets are random and long, so a plain hash is enough: there is nothing to guess by brute force. */
export const fingerprint = async (secret: string): Promise<string> => toHex(await sha256(utf8(secret)));

/** Takes the same time wherever the first difference is. */
export function sameBytes(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let difference = 0;
  for (let i = 0; i < a.length; i++) difference |= a[i]! ^ b[i]!;
  return difference === 0;
}

export const sameText = (a: string, b: string): boolean => sameBytes(utf8(a), utf8(b));

const HALF = 16;

/**
 * Everything that needs the secret TOKEN_KEY.
 *
 * Session secrets are 16 random bytes and 16 of signature. The entrance recognises with the signature that
 * the server made the token, without asking the person: invented tokens do not wake its object.
 * The signature opens nothing by itself, because the person also compares the hash of the whole secret.
 */
export class Keys {
  private readonly secret: string;
  private key: Promise<CryptoKey> | null = null;

  constructor(secret: string) {
    if (secret.length < 32) throw new Error('TOKEN_KEY must have at least 32 characters');
    this.secret = secret;
  }

  private async mac(purpose: string, text: string): Promise<Bytes> {
    this.key ??= crypto.subtle.importKey('raw', utf8(this.secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
    return new Uint8Array(await crypto.subtle.sign('HMAC', await this.key, utf8(`wake/${purpose}/1\n${text}`)));
  }

  /** Name for what must not be stored as it is: codes and addresses. Without the key it cannot be tried by brute force. */
  async hide(purpose: 'code' | 'address', text: string): Promise<string> {
    return toHex((await this.mac(purpose, text)).slice(0, HALF));
  }

  async issue(person: string, device: string): Promise<string> {
    const random = crypto.getRandomValues(new Uint8Array(HALF));
    const secret = new Uint8Array(2 * HALF);
    secret.set(random);
    secret.set((await this.mac('session', `${person}\n${device}\n${toHex(random)}`)).subarray(0, HALF), HALF);
    return toBase64Url(secret);
  }

  async made(session: Session): Promise<boolean> {
    let bytes: Bytes;
    try {
      bytes = Uint8Array.from(atob(session.secret.replaceAll('-', '+').replaceAll('_', '/')), (c) => c.charCodeAt(0));
    } catch {
      return false;
    }
    if (bytes.length !== 2 * HALF) return false;
    const expected = await this.mac('session', `${session.person}\n${session.device}\n${toHex(bytes.subarray(0, HALF))}`);
    return sameBytes(expected.subarray(0, HALF), bytes.subarray(HALF));
  }
}

export interface Session {
  person: string;
  device: string;
  secret: string;
}

export const sessionText = (s: Session): string => `${s.person}.${s.device}.${s.secret}`;

export function parseSession(text: string | null | undefined): Session | null {
  const match = /^([0-9a-f]{32})\.([0-9a-f]{16})\.([A-Za-z0-9_-]{43})$/.exec(text ?? '');
  return match ? { person: match[1]!, device: match[2]!, secret: match[3]! } : null;
}
