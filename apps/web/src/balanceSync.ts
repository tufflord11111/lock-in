/**
 * users/$uid/balance/minutes: the account's focused minutes, mirrored from this
 * desktop. The sync used to read the server and write the local value in the
 * same effect, which ran again on every value the read brought back. Whenever
 * the two differed (any session's minutes added, or a fresh launch whose 0 met
 * a stored total) each run wrote one value and read back the other, for ever:
 * about ten writes a second to users/$uid, each one firing every listener on the
 * whole node, Web Guard's among them (1.3.2 T9).
 *
 * Now the server is read once per account, and after that only a local change
 * is written. No Firebase here, so it can be tested.
 */
export interface BalanceSync {
  /** The account the value below belongs to, or null until it has been read. */
  uid: string | null;
  /** The server's value as last read or written by this desktop. */
  known: number | null;
}

export const UNREAD: BalanceSync = { uid: null, known: null };

/**
 * The value to write for `local`, or null to write nothing: before the server
 * has been read for this account (a write would overwrite the stored total), and
 * whenever the server already has it.
 */
export function balanceToWrite(sync: BalanceSync, uid: string | undefined, local: number): number | null {
  if (!uid || sync.uid !== uid || sync.known === null) return null;
  if (!Number.isFinite(local) || local === sync.known) return null;
  return local;
}

/** The server's stored minutes, from a balance/minutes snapshot value. */
export function storedMinutes(value: unknown): number {
  return typeof value === "number" && Number.isFinite(value) ? value : 0;
}
