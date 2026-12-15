/**
 * The order account deletion runs in (F6). Pure, so the order is tested
 * (deleteAccountFlow.test.ts) apart from Firebase and React.
 *
 *   1. blocked?   a guarded session is running: stop, nothing touched.
 *   2. reauth     password or Google, FIRST. Cancelled or refused: stop,
 *                 nothing deleted. (Before 1.4 the data went first and the
 *                 sign-in was asked for after, so a cancelled prompt left a
 *                 half-deleted account.)
 *   3. deleteData the users/{uid} subtree and every handle, one atomic write.
 *                 Refused: stop, nothing deleted, the account is intact.
 *   4. deleteAuth the Firebase Auth user, right after a fresh sign-in, so
 *                 requires-recent-login can't happen. Removing the auth user is
 *                 also what makes the billing server drop its links
 *                 (onAccountDeleted).
 */
export type DeleteOutcome =
  | { kind: "blocked" }
  | { kind: "cancelled" }
  | { kind: "reauthFailed"; error: unknown }
  | { kind: "dataFailed" }
  | { kind: "authFailed"; error: unknown }
  | { kind: "deleted" };

export interface DeleteSteps {
  /** True when a guarded session runs and deletion must wait. */
  blocked: () => Promise<boolean>;
  /** Confirm the sign-in. "cancelled" when the person backed out. Throws when refused. */
  reauth: () => Promise<"done" | "cancelled">;
  /** The atomic data write; false when it was refused. */
  deleteData: () => Promise<boolean>;
  /** Delete the Firebase Auth user. Throws when refused. */
  deleteAuth: () => Promise<void>;
}

export async function deleteAccountFlow(s: DeleteSteps): Promise<DeleteOutcome> {
  if (await s.blocked()) return { kind: "blocked" };

  try {
    if ((await s.reauth()) === "cancelled") return { kind: "cancelled" };
  } catch (error) {
    return { kind: "reauthFailed", error };
  }

  if (!(await s.deleteData())) return { kind: "dataFailed" };

  try {
    await s.deleteAuth();
  } catch (error) {
    return { kind: "authFailed", error };
  }
  return { kind: "deleted" };
}
