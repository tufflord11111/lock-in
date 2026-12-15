/**
 * pruneBillingEvents: the weekly clean-up of the de-duplication records.
 *
 * /stripeEvents/$eventId and /rtdnSeen/$messageId only exist to skip a redelivered event. Stripe retries a
 * webhook for up to 3 days and Pub/Sub keeps a message for at most 7, so after 60 days a record can't matter
 * any more and is deleted. Every record is written with `at` (ms) when it's handled; one without a usable `at`
 * (written by an older version, or by hand) is stamped with the current time on this run and deleted 60 days
 * later, never deleted blind.
 *
 * Reads each node in key-ordered pages, so memory stays flat however many records there are. No index
 * is needed (and so no rules deploy).
 */
import type { Store } from "./store";

export const RETENTION_MS = 60 * 24 * 60 * 60 * 1000;
export const PRUNED_NODES = ["stripeEvents", "rtdnSeen"] as const;
export const PAGE = 500;

export interface PruneResult {
  deleted: Record<(typeof PRUNED_NODES)[number], number>;
  stamped: Record<(typeof PRUNED_NODES)[number], number>;
  kept: Record<(typeof PRUNED_NODES)[number], number>;
}

function at(v: unknown): number | null {
  const a = v !== null && typeof v === "object" ? (v as { at?: unknown }).at : undefined;
  return typeof a === "number" && Number.isFinite(a) ? a : null;
}

export async function pruneBillingEvents(store: Store, now: number, pageSize = PAGE): Promise<PruneResult> {
  const cutoff = now - RETENTION_MS;
  const result: PruneResult = {
    deleted: { stripeEvents: 0, rtdnSeen: 0 }, stamped: { stripeEvents: 0, rtdnSeen: 0 }, kept: { stripeEvents: 0, rtdnSeen: 0 },
  };
  for (const node of PRUNED_NODES) {
    let after: string | null = null;
    for (;;) {
      const page = await store.page(node, after, pageSize);
      if (page.length === 0) break;
      const updates: Record<string, unknown> = {};
      for (const [key, value] of page) {
        const t = at(value);
        if (t === null) {
          // Not a record this code wrote (or an older shape): start its 60 days now.
          updates[`${node}/${key}`] = { ...(value !== null && typeof value === "object" ? value : { value }), at: now };
          result.stamped[node]++;
        } else if (t < cutoff) {
          updates[`${node}/${key}`] = null;
          result.deleted[node]++;
        } else {
          result.kept[node]++;
        }
      }
      if (Object.keys(updates).length) await store.update(updates);
      if (page.length < pageSize) break;
      after = page[page.length - 1][0];
    }
  }
  return result;
}
