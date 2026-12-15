/**
 * The account that is being deleted or signed out of on this PC. Presence, the
 * Pack's minutes and the shared settings write by themselves, so they ask here
 * first: a write after the delete would put the account's node back (L4).
 */
let closing: string | null = null;
const listeners = new Set<() => void>();

export const isClosing = (uid: string): boolean => closing === uid;

/** null: nothing is closing (the delete was refused, or someone is signed in again). */
export function setClosing(uid: string | null): void {
  if (closing === uid) return;
  closing = uid;
  listeners.forEach((l) => l());
}

export function onClosingChange(l: () => void): () => void {
  listeners.add(l);
  return () => void listeners.delete(l);
}
