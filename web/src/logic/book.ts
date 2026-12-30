/**
 * Groups and own names for friends: shortcuts of this browser (D40). The server does not know them and they allow nothing.
 * They are kept by account and deleted when the session is closed on purpose.
 */
export interface Group { id: string; name: string; people: string[] }
export interface Book { names: Record<string, string>; groups: Group[] }
export const EMPTY: Book = { names: {}, groups: [] };

const isText = (value: unknown): value is string => typeof value === 'string';

/** What is on disk may be from another version or have been touched. */
export function readBook(text: string | null): Book {
  try {
    const raw = JSON.parse(text ?? '') as Partial<Book>;
    return {
      names: Object.fromEntries(Object.entries(raw.names ?? {}).filter(([, name]) => isText(name) && name !== '')),
      groups: (raw.groups ?? []).filter((g) => isText(g?.id) && isText(g.name) && Array.isArray(g.people)).map((g) => ({ id: g.id, name: g.name, people: g.people.filter(isText) })),
    };
  } catch {
    return EMPTY;
  }
}

export function rename(book: Book, person: string, name: string): Book {
  const { [person]: _, ...others } = book.names;
  return { ...book, names: name.trim() ? { ...others, [person]: name.trim() } : others };
}
export const saveGroup = (book: Book, group: Group): Book =>
  ({ ...book, groups: book.groups.some((g) => g.id === group.id) ? book.groups.map((g) => (g.id === group.id ? group : g)) : [...book.groups, group] });
export const removeGroup = (book: Book, id: string): Book => ({ ...book, groups: book.groups.filter((g) => g.id !== id) });
/** Whoever is no longer a friend leaves the names and the groups. */
export function forget(book: Book, person: string): Book {
  return { ...rename(book, person, ''), groups: book.groups.map((g) => ({ ...g, people: g.people.filter((p) => p !== person) })).filter((g) => g.people.length > 0) };
}
