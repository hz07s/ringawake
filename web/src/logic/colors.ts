/** Colors of --person-* in theme.css. */
export const PALETTE = 5;

const own = (id: string): number => [...id].reduce((sum, c) => (sum * 31 + c.charCodeAt(0)) % 997, 7) % PALETTE;

/**
 * One color for each person, always the same for the same list. Nobody repeats a color while there is one free, and then none is
 * used a third time before the rest are used twice. Whoever comes later never changes the color of those who were there.
 */
export function share(people: readonly string[]): Map<string, number> {
  const colors = new Map<string, number>();
  const used = Array<number>(PALETTE).fill(0);
  for (const id of people) {
    if (colors.has(id)) continue;
    const least = Math.min(...used);
    let color = own(id);
    while (used[color] !== least) color = (color + 1) % PALETTE;
    used[color]!++;
    colors.set(id, color);
  }
  return colors;
}

/** Someone who is not on the list yet, as in the preview of an invitation. */
export const colorOf = (colors: ReadonlyMap<string, number>, id: string): number => colors.get(id) ?? own(id);
