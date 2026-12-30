/** What somebody pastes or writes to link: the code, the secret or the whole link. */
export type Secret = { kind: 'friend' | 'login'; text: string };

/** After `#`, because the browser does not send that part: it is in no log. */
export const inviteUrl = (origin: string, secret: string): string => `${origin}/i#${secret}`;

export function readSecret(input: string): Secret | null {
  const text = input.trim();
  const long = /(?:^|#)([fd])_([A-Za-z0-9_-]{22})$/.exec(text);
  if (long) return { kind: long[1] === 'f' ? 'friend' : 'login', text: `${long[1]}_${long[2]}` };
  // The same confusions that the server forgives.
  const code = text.toUpperCase().replace(/[\s_-]/g, '').replaceAll('O', '0').replace(/[IL]/g, '1');
  return /^[0-9A-HJKMNP-TV-Z]{8}$/.test(code) ? { kind: 'friend', text: `${code.slice(0, 4)}-${code.slice(4)}` } : null;
}

/** Text as people count it, which is how the contract limits it: an accent or an emoji is not two. */
export const lengthOf = (text: string): number => [...text].length;
export const cut = (text: string, max: number): string => (lengthOf(text) <= max ? text : [...text].slice(0, max).join(''));
