import type { FrontConfig } from './front.ts';
import type { SignupLimits } from './gate.ts';

/** Variables, the same names in Cloudflare and in Node. */
export interface Env {
  /** `closed` = nobody new. */
  SIGNUPS?: string | undefined;
  ALLOWED_ORIGINS?: string | undefined;
  SIGNUPS_PER_DAY?: string | undefined;
  SIGNUPS_PER_ADDRESS?: string | undefined;
  SIGNUPS_PER_NETWORK?: string | undefined;
  /** Secret: the JSON of the service account of Firebase. */
  FCM_SERVICE_ACCOUNT?: string | undefined;
  /** Only to test with tools/fake-fcm. */
  FCM_ENDPOINT?: string | undefined;
}

export interface Config extends FrontConfig {
  signupLimits: SignupLimits;
}

export function readConfig(env: Env): Config {
  return {
    allowedOrigins: (env.ALLOWED_ORIGINS ?? '').split(',').map((o) => o.trim()).filter(Boolean),
    signup: env.SIGNUPS === 'closed' ? 'closed' : 'open',
    signupLimits: {
      perDay: positive(env.SIGNUPS_PER_DAY, 200),
      // Several phones share an address in mobile networks.
      perAddressPerDay: positive(env.SIGNUPS_PER_ADDRESS, 10),
      perNetworkPerDay: positive(env.SIGNUPS_PER_NETWORK, 50),
    },
  };
}

function positive(text: string | undefined, fallback: number): number {
  const value = Number(text ?? fallback);
  if (!Number.isFinite(value) || value <= 0) throw new Error('The limits must be positive numbers');
  return value;
}
