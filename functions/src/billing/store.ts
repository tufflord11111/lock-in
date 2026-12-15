/**
 * The slice of the Realtime Database the billing handlers use, so they unit-test against an in-memory copy
 * (test/memStore.ts) and run against the Admin SDK in production and in the emulator (adminStore).
 *
 * Server-only nodes (database.rules.json denies every client read and write at the root; nothing below is listed):
 *   /entitlements/$uid                  the record clients read (owner only)
 *   /billing/$uid/owner                 {source, key, sig}: which purchase the entitlement comes from; sig =
 *                                       entitlementSig of the entitlement it wrote (see billing/apply.ts)
 *   /billing/$uid/play                  {tokenHash, test?}
 *   /billing/$uid/stripe                {customerId, subscriptionId?}
 *   /billingConflicts/$uid/$source      {key, at}: a second active subscription from the other store
 *   /purchaseTokens/$sha256(token)      {uid, productId}: binds a Play token to one account
 *   /rtdnSeen/$messageId                Play notifications already handled
 *   /stripeCustomers/$customerId        uid
 *   /stripeEvents/$eventId              Stripe webhook events already handled
 */
import type { Database } from "firebase-admin/database";

export interface Store {
  get(path: string): Promise<unknown>;
  /** One atomic multi-path update from the root. A null value deletes. */
  update(values: Record<string, unknown>): Promise<void>;
  /** RTDB transaction: `fn` returns the new value, or undefined to abort. */
  transaction(path: string, fn: (current: unknown) => unknown): Promise<{ committed: boolean; value: unknown }>;
  /** Up to `limit` children of `path` in key order, after `startAfter` (exclusive) when given. */
  page(path: string, startAfter: string | null, limit: number): Promise<Array<[string, unknown]>>;
}

export function adminStore(db: Database): Store {
  return {
    get: async (path) => (await db.ref(path).get()).val(),
    update: async (values) => { await db.ref().update(values); },
    transaction: async (path, fn) => {
      const r = await db.ref(path).transaction(fn);
      return { committed: r.committed, value: r.snapshot.val() };
    },
    page: async (path, startAfter, limit) => {
      let q = db.ref(path).orderByKey();
      if (startAfter !== null) q = q.startAfter(startAfter);
      const snap = await q.limitToFirst(limit).get();
      const out: Array<[string, unknown]> = [];
      snap.forEach((c) => { out.push([c.key as string, c.val()]); });
      return out;
    },
  };
}

/** Database keys can't contain . # $ [ ] / */
export function safeKey(s: string): string {
  return s.replace(/[.#$[\]/]/g, "_").slice(0, 700);
}
