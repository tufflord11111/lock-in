/**
 * The one place an entitlement from a store is written. Both stores, notifications that arrive late or out of
 * order, and a replaced purchase all go through `applyEntitlement`, which decides whether the update wins:
 *
 *  - It comes from the purchase the entitlement already comes from (same source and key) → written.
 *  - There is no entitlement yet → written.
 *  - The current one is inactive: an active update is written (a new purchase); an inactive one is stale → ignored.
 *  - The current one is active:
 *      an inactive update from another purchase is stale (an old token expiring) → ignored;
 *      an active update from the same store is a replacement (re-subscribe, upgrade) → written;
 *      an active update from the other store (or over legacy) is a double purchase → not written, recorded under
 *      /billingConflicts/$uid for a human to refund. The callables refuse to sell it in the first place.
 *
 * trialUsed is sticky across all of these: once either store reports a trial, the account never gets another.
 *
 * Concurrency. The decision is made inside an RTDB transaction on /entitlements/$uid, so it always sees the
 * value it replaces: two updates (Play verify, an RTDN, a Stripe webhook) can't both decide from the same old
 * state. Which purchase the entitlement belongs to lives outside that node, at /billing/$uid/owner =
 * {source, key, sig}, where sig is a hash of the entitlement that owner wrote. Inside the transaction, an owner
 * whose sig doesn't match the current entitlement was read before another writer finished (it commits the
 * entitlement, then the owner), so the attempt is retried with a fresh owner. If the owner never catches up
 * (a writer died between its two writes), the last attempt treats the purchase as unknown; that is the
 * conservative reading, and a write it makes repairs the owner.
 */
import { createHash } from "node:crypto";
import { parseEntitlement, toStored, type Entitlement } from "../entitlement";
import type { Store } from "./store";

export type ApplyResult = "written" | "stale" | "conflict";

export const MAX_ATTEMPTS = 6;

function obj(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}

/** A stable hash of a stored entitlement (key order doesn't matter: the database returns keys sorted). */
export function entitlementSig(v: unknown): string | null {
  const o = obj(v);
  if (!o) return null;
  const canon = JSON.stringify(Object.keys(o).sort().map((k) => [k, o[k]]));
  return createHash("sha256").update(canon).digest("hex").slice(0, 32);
}

export async function currentEntitlement(store: Store, uid: string): Promise<Entitlement | null> {
  return parseEntitlement(await store.get(`entitlements/${uid}`));
}

/** What to do given the current entitlement and whether it comes from this purchase. Pure. */
export function decide(cur: Entitlement | null, next: Entitlement, sameOwner: boolean): ApplyResult {
  if (sameOwner || !cur) return "written";
  if (!cur.active) return next.active ? "written" : "stale";
  if (!next.active) return "stale";
  return next.source === cur.source ? "written" : "conflict";
}

interface Owner { source?: unknown; key?: unknown; sig?: unknown }

/** Whether `owner` describes `raw` (the entitlement as stored). Legacy and missing entitlements need no owner. */
function ownerMatches(owner: Owner | null, raw: unknown): boolean {
  const cur = parseEntitlement(raw);
  if (!cur || cur.source === "legacy") return true;
  return owner !== null && owner.sig === entitlementSig(raw);
}

const pause = (ms: number) => new Promise((r) => setTimeout(r, ms));

export async function applyEntitlement(
  store: Store, uid: string, next: Entitlement, key: string,
): Promise<ApplyResult> {
  const path = `entitlements/${uid}`;
  for (let attempt = 1; ; attempt++) {
    const owner = obj(await store.get(`billing/${uid}/owner`)) as Owner | null;
    const last = attempt >= MAX_ATTEMPTS;
    let decision = "stale" as ApplyResult;
    let mismatch = false as boolean;
    let trialOnly = false as boolean;

    // May run several times (RTDB re-runs it against the server's value); the last run's verdict is what commits.
    const r = await store.transaction(path, (raw) => {
      decision = "stale"; mismatch = false; trialOnly = false;
      const consistent = ownerMatches(owner, raw);
      if (!consistent && !last) {
        mismatch = true;
        return raw ?? null; // commit nothing new; RTDB re-runs this if the server's value differs
      }
      const cur = parseEntitlement(raw);
      // Exact match only: an old owner record never claims an entitlement written over it (e.g. by legacy).
      const sameOwner = raw !== null && owner?.sig === entitlementSig(raw)
        && owner?.source === next.source && owner?.key === key;
      decision = decide(cur, next, sameOwner);
      const trialUsed = next.trialUsed || cur?.trialUsed === true;
      if (decision === "written") return toStored({ ...next, trialUsed });
      if (cur && trialUsed && !cur.trialUsed) {
        trialOnly = consistent;
        return { ...(raw as Record<string, unknown>), trialUsed: true };
      }
      return raw ?? null;
    });

    if (mismatch) { await pause(25 * attempt); continue; }
    if (!r.committed) throw new Error("entitlement transaction did not commit");

    const sig = entitlementSig(r.value);
    const updates: Record<string, unknown> = {};
    if (decision === "written") updates[`billing/${uid}/owner`] = { source: next.source, key, sig };
    else if (trialOnly && owner) updates[`billing/${uid}/owner/sig`] = sig;
    if (decision === "conflict") {
      updates[`billingConflicts/${uid}/${next.source}`] = { key, at: next.updatedAt, status: next.status };
    }
    if (Object.keys(updates).length) await store.update(updates);
    return decision;
  }
}
