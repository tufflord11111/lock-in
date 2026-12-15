import { test } from "node:test";
import assert from "node:assert/strict";
import { legacy, toStored, type Entitlement } from "../src/entitlement";
import { applyEntitlement, decide, entitlementSig, MAX_ATTEMPTS } from "../src/billing/apply";
import { MemStore } from "./memStore";

const NOW = 1_800_000_000_000;
const e = (o: Partial<Entitlement>): Entitlement => ({
  active: true, plan: "yearly", source: "play", status: "active", trialUsed: false,
  trialEndsAt: null, currentPeriodEnd: NOW + 1e9, updatedAt: NOW, ...o,
});
/** A store whose entitlement was written by `owner` (so the owner's sig matches it). */
const seeded = (cur: Entitlement | null, owner?: { source: string; key: string }) => {
  const stored = cur ? toStored(cur) : null;
  return new MemStore({
    ...(stored ? { entitlements: { u: stored } } : {}),
    ...(owner ? { billing: { u: { owner: { ...owner, sig: entitlementSig(stored) } } } } : {}),
  });
};
const ent = (s: MemStore) => s.read("entitlements/u") as Entitlement;
/** The invariant every committed write keeps: the owner describes the entitlement exactly. */
const ownerConsistent = (s: MemStore) =>
  (s.read("billing/u/owner") as { sig?: string } | null)?.sig === entitlementSig(s.read("entitlements/u"));

// ── Decision table ─────────────────────────────────────────────────────────────────────────────────────────

test("no entitlement yet → written, owner recorded with the entitlement's sig", async () => {
  const s = seeded(null);
  assert.equal(await applyEntitlement(s, "u", e({}), "k1"), "written");
  assert.deepEqual(s.read("billing/u/owner"), { source: "play", key: "k1", sig: entitlementSig(s.read("entitlements/u")) });
});

test("same purchase → always written, even going inactive", async () => {
  const s = seeded(e({}), { source: "play", key: "k1" });
  assert.equal(await applyEntitlement(s, "u", e({ active: false, status: "expired" }), "k1"), "written");
  assert.equal(ent(s).active, false);
  assert.ok(ownerConsistent(s));
});

test("inactive current: an active purchase wins, an inactive other one is stale", async () => {
  const s = seeded(e({ active: false, status: "expired", source: "stripe" }), { source: "stripe", key: "sub_1" });
  assert.equal(await applyEntitlement(s, "u", e({ active: false, status: "expired" }), "k1"), "stale");
  assert.equal(ent(s).source, "stripe");
  assert.equal(await applyEntitlement(s, "u", e({}), "k1"), "written");
  assert.equal(ent(s).source, "play");
});

test("active current: an inactive update from another purchase is stale", async () => {
  const s = seeded(e({}), { source: "play", key: "new" });
  assert.equal(await applyEntitlement(s, "u", e({ active: false, status: "expired" }), "old"), "stale");
  assert.equal(ent(s).active, true);
});

test("active current: an active replacement from the same store is written", async () => {
  const s = seeded(e({}), { source: "play", key: "old" });
  assert.equal(await applyEntitlement(s, "u", e({ plan: "monthly" }), "new"), "written");
  assert.equal(ent(s).plan, "monthly");
});

test("active current from the other store (or legacy) → conflict: not overwritten, recorded", async () => {
  const s = seeded(e({ source: "stripe" }), { source: "stripe", key: "sub_1" });
  assert.equal(await applyEntitlement(s, "u", e({}), "k1"), "conflict");
  assert.equal(ent(s).source, "stripe");
  assert.deepEqual(s.read("billingConflicts/u/play"), { key: "k1", at: NOW, status: "active" });

  const l = new MemStore({ entitlements: { u: toStored(legacy(NOW)) } });
  assert.equal(await applyEntitlement(l, "u", e({ source: "stripe" }), "sub_1"), "conflict");
  assert.equal(ent(l).source, "legacy");
});

test("an old Play owner record can't claim a legacy entitlement written over it", async () => {
  const s = seeded(e({ active: false, status: "expired" }), { source: "play", key: "tok" });
  await s.update({ "entitlements/u": toStored(legacy(NOW)) }); // the legacy script, later
  assert.equal(await applyEntitlement(s, "u", e({ active: false, status: "expired" }), "tok"), "stale");
  assert.equal(ent(s).source, "legacy");
});

test("trialUsed is sticky: kept when written, and recorded even when an update loses", async () => {
  const s = seeded(e({ trialUsed: true }), { source: "play", key: "k1" });
  await applyEntitlement(s, "u", e({ trialUsed: false }), "k1");
  assert.equal(ent(s).trialUsed, true);

  const t = seeded(e({ source: "stripe" }), { source: "stripe", key: "sub_1" });
  await applyEntitlement(t, "u", e({ trialUsed: true }), "k1");
  assert.equal(ent(t).trialUsed, true);
  assert.equal(ent(t).source, "stripe");
  assert.ok(ownerConsistent(t), "the owner's sig follows the trialUsed change");
  // ...so the real owner's next update is still recognised as its own.
  assert.equal(await applyEntitlement(t, "u", e({ source: "stripe", active: false, status: "expired" }), "sub_1"), "written");
});

test("decide is the documented table", () => {
  const on = e({}), off = e({ active: false, status: "expired" });
  assert.equal(decide(null, off, false), "written");
  assert.equal(decide(on, off, true), "written");
  assert.equal(decide(off, on, false), "written");
  assert.equal(decide(off, off, false), "stale");
  assert.equal(decide(on, off, false), "stale");
  assert.equal(decide(on, e({ plan: "monthly" }), false), "written");
  assert.equal(decide(on, e({ source: "stripe" }), false), "conflict");
});

// ── Interleaving ───────────────────────────────────────────────────────────────────────────────────────────

/** A MemStore that can stop a writer right before its transaction, so another writer runs in between. */
class GatedStore extends MemStore {
  private gate: { reached: () => void; open: Promise<void> } | null = null;
  onTransaction: ((n: number) => Promise<void>) | null = null;
  transactions = 0;
  /** The next transaction waits until `release` is called. `reached` resolves when it's waiting. */
  hold() {
    let reached!: () => void, release!: () => void;
    const reachedP = new Promise<void>((r) => { reached = r; });
    const open = new Promise<void>((r) => { release = r; });
    this.gate = { reached, open };
    return { reached: reachedP, release };
  }
  async transaction(path: string, fn: (cur: unknown) => unknown) {
    this.transactions++;
    if (this.onTransaction) await this.onTransaction(this.transactions);
    const g = this.gate;
    if (g) { this.gate = null; g.reached(); await g.open; }
    return super.transaction(path, fn);
  }
}

test("interleaved: Stripe expiry lands while a Play purchase is deciding → the Play purchase still wins", async () => {
  // Alice's Stripe subscription (sub_1) is active. She lets it lapse and buys on Play at the same moment.
  const s = new GatedStore();
  const stripeOn = toStored(e({ source: "stripe" }));
  await s.update({ "entitlements/u": stripeOn, "billing/u/owner": { source: "stripe", key: "sub_1", sig: entitlementSig(stripeOn) } });

  const g = s.hold();
  const play = applyEntitlement(s, "u", e({ source: "play" }), "tok"); // B: has read the owner, now paused
  await g.reached;
  // A: the Stripe expiry runs start to finish in between.
  assert.equal(await applyEntitlement(s, "u", e({ source: "stripe", active: false, status: "expired" }), "sub_1"), "written");
  g.release();

  // Deciding from what it read (Stripe active) B would have recorded a conflict and dropped the purchase.
  // Inside the transaction it sees Stripe expired, so the purchase is written.
  assert.equal(await play, "written");
  assert.equal(ent(s).source, "play");
  assert.equal(ent(s).active, true);
  assert.equal(s.read("billingConflicts/u"), null);
  assert.ok(ownerConsistent(s));
});

test("interleaved: two updates for the same Play token → the later commit wins, owner stays consistent", async () => {
  const s = new GatedStore();
  const g = s.hold();
  const first = applyEntitlement(s, "u", e({ status: "grace" }), "tok");
  await g.reached;
  assert.equal(await applyEntitlement(s, "u", e({ status: "on_hold", active: false }), "tok"), "written");
  g.release();
  assert.equal(await first, "written", "same purchase: it re-decides on the current value and writes");
  assert.equal(ent(s).status, "grace");
  assert.ok(ownerConsistent(s));
});

test("interleaved: a writer between its two writes (entitlement done, owner not yet) → retried until the owner lands", async () => {
  // tok2 replaced tok1: its entitlement is committed but the owner still says tok1.
  const s = new GatedStore();
  const tok1 = toStored(e({}));
  const tok2 = toStored(e({ plan: "monthly", currentPeriodEnd: NOW + 2e9 }));
  await s.update({ "entitlements/u": tok2, "billing/u/owner": { source: "play", key: "tok1", sig: entitlementSig(tok1) } });
  // The other writer's owner write lands while this update is retrying.
  s.onTransaction = async (n) => {
    if (n === 2) await s.update({ "billing/u/owner": { source: "play", key: "tok2", sig: entitlementSig(tok2) } });
  };
  // tok2 going on hold: only correct if it's recognised as the owner (else it'd be "stale" and ignored).
  assert.equal(await applyEntitlement(s, "u", e({ plan: "monthly", active: false, status: "on_hold" }), "tok2"), "written");
  assert.equal(ent(s).status, "on_hold");
  assert.ok(s.transactions >= 2, "the first attempt saw a stale owner and retried");
});

test("an owner that never catches up doesn't hang: the last attempt treats the purchase as unknown", async () => {
  const s = new GatedStore();
  await s.update({ "entitlements/u": toStored(e({})), "billing/u/owner": { source: "play", key: "tok", sig: "stale" } });
  assert.equal(await applyEntitlement(s, "u", e({ active: false, status: "expired" }), "tok"), "stale");
  assert.equal(s.transactions, MAX_ATTEMPTS);
  // An active write from the same store repairs the owner.
  assert.equal(await applyEntitlement(s, "u", e({ plan: "monthly" }), "tok"), "written");
  assert.ok(ownerConsistent(s));
});
