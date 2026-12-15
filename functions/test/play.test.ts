import { test } from "node:test";
import assert from "node:assert/strict";
import { HttpsError } from "firebase-functions/v2/https";
import { sha256Hex, type PlaySubscription } from "../src/entitlement";
import {
  handleRtdn, PACKAGE_NAME, PlayApiError, RTDN_TYPES, verifyPlayPurchase, type PlayApi, type PlayDeps, type RtdnMessage,
} from "../src/billing/play";
import { entitlementSig } from "../src/billing/apply";
import { MemStore } from "./memStore";

const NOW = Date.parse("2026-12-09T04:00:00Z");
const DAY = 24 * 60 * 60 * 1000;
const iso = (ms: number) => new Date(ms).toISOString();

function playSub(uid: string, state = "SUBSCRIPTION_STATE_ACTIVE", o: {
  base?: string; trial?: boolean; expiry?: number; ack?: boolean; linked?: string; product?: string; test?: boolean;
} = {}): PlaySubscription {
  return {
    subscriptionState: state,
    acknowledgementState: o.ack ? "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED" : "ACKNOWLEDGEMENT_STATE_PENDING",
    externalAccountIdentifiers: { obfuscatedExternalAccountId: sha256Hex(uid) },
    ...(o.linked ? { linkedPurchaseToken: o.linked } : {}),
    ...(o.test ? { testPurchase: {} } : {}),
    lineItems: [{
      productId: o.product ?? "lockin_pro",
      expiryTime: iso(o.expiry ?? NOW + (o.trial ? 7 : 365) * DAY),
      autoRenewingPlan: { autoRenewEnabled: true },
      offerDetails: { basePlanId: o.base ?? "yearly", ...(o.trial ? { offerId: "trial-7d" } : {}) },
      ...(o.trial ? { offerPhase: { freeTrial: {} } } : {}),
    }],
  };
}

/** A fake Play API: tokens → subscriptions; records calls; acknowledging flips the state like Play does. */
class FakePlay implements PlayApi {
  subs = new Map<string, PlaySubscription>();
  errors = new Map<string, PlayApiError>();
  ackFails = false;
  gets: string[] = [];
  acks: string[] = [];
  async get(token: string) {
    this.gets.push(token);
    const e = this.errors.get(token);
    if (e) throw e;
    const s = this.subs.get(token);
    if (!s) throw new PlayApiError("not found", 404);
    return JSON.parse(JSON.stringify(s)) as PlaySubscription;
  }
  async acknowledge(token: string) {
    if (this.ackFails) throw new PlayApiError("boom", 503);
    this.acks.push(token);
    const s = this.subs.get(token);
    if (s) s.acknowledgementState = "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED";
  }
}

function setup(seed: Record<string, unknown> = {}) {
  const store = new MemStore(seed);
  const play = new FakePlay();
  const deps: PlayDeps = { store, play, now: () => NOW };
  return { store, play, deps };
}

async function rejects(p: Promise<unknown>, code: string) {
  await assert.rejects(p, (e: unknown) => e instanceof HttpsError && e.code === code);
}

const args = (purchaseToken: string) => ({ purchaseToken, productId: "lockin_pro" });

// ── verifyPlayPurchase ─────────────────────────────────────────────────────────────────────────────────────

test("verify: a yearly trial writes the entitlement, binds the token and acknowledges", async () => {
  const { store, play, deps } = setup();
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { trial: true }));
  const r = await verifyPlayPurchase(deps, "alice", args("tok"));
  const want = {
    active: true, plan: "yearly", source: "play", status: "trial", trialUsed: true,
    trialEndsAt: NOW + 7 * DAY, currentPeriodEnd: NOW + 7 * DAY, updatedAt: NOW,
  };
  assert.deepEqual(r, { alreadyActive: false, entitlement: want });
  assert.deepEqual(store.read("entitlements/alice"), want);
  assert.deepEqual(store.read(`purchaseTokens/${sha256Hex("tok")}`), { uid: "alice", productId: "lockin_pro" });
  assert.deepEqual(store.read("billing/alice/owner"),
    { source: "play", key: sha256Hex("tok"), sig: entitlementSig(store.read("entitlements/alice")) });
  assert.deepEqual(play.acks, ["tok"]);
  assert.equal(JSON.stringify(store.root).includes("\"tok\""), false, "the raw token is never stored");
});

test("verify: monthly, no trial", async () => {
  const { store, play, deps } = setup();
  play.subs.set("m", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { base: "monthly", expiry: NOW + 30 * DAY }));
  await verifyPlayPurchase(deps, "alice", args("m"));
  const e = store.read("entitlements/alice") as Record<string, unknown>;
  assert.equal(e.plan, "monthly");
  assert.equal(e.status, "active");
  assert.equal(e.trialUsed, false);
});

test("verify: calling twice is idempotent and acknowledges once", async () => {
  const { store, play, deps } = setup();
  play.subs.set("tok", playSub("alice"));
  await verifyPlayPurchase(deps, "alice", args("tok"));
  const first = store.read("entitlements/alice");
  await verifyPlayPurchase(deps, "alice", args("tok"));
  assert.deepEqual(store.read("entitlements/alice"), first);
  assert.deepEqual(play.acks, ["tok"]);
});

test("verify: bad arguments are refused before Play is called", async () => {
  const { play, deps } = setup();
  await rejects(verifyPlayPurchase(deps, "alice", {}), "invalid-argument");
  await rejects(verifyPlayPurchase(deps, "alice", { purchaseToken: "t", productId: "other" }), "invalid-argument");
  await rejects(verifyPlayPurchase(deps, "alice", { purchaseToken: 5, productId: "lockin_pro" }), "invalid-argument");
  await rejects(verifyPlayPurchase(deps, "alice", { purchaseToken: "x".repeat(4097), productId: "lockin_pro" }), "invalid-argument");
  await rejects(verifyPlayPurchase(deps, "alice", null), "invalid-argument");
  assert.equal(play.gets.length, 0);
});

test("verify: a forged or unknown token is refused, nothing written", async () => {
  const { store, deps } = setup();
  await rejects(verifyPlayPurchase(deps, "alice", args("forged")), "invalid-argument");
  assert.deepEqual(store.root, {});
});

test("verify: Play down → unavailable, nothing written", async () => {
  const { store, play, deps } = setup();
  play.errors.set("tok", new PlayApiError("down", 503));
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "unavailable");
  play.errors.set("tok", new PlayApiError("network", null));
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "unavailable");
  assert.deepEqual(store.root, {});
});

test("verify: bob's purchase redeemed by alice is refused (account id mismatch), nothing written or acked", async () => {
  const { store, play, deps } = setup();
  play.subs.set("bobs", playSub("bob"));
  await rejects(verifyPlayPurchase(deps, "alice", args("bobs")), "permission-denied");
  assert.deepEqual(store.root, {});
  assert.deepEqual(play.acks, []);
});

test("verify: a purchase with no account id is refused", async () => {
  const { play, deps } = setup();
  const s = playSub("alice");
  delete s.externalAccountIdentifiers;
  play.subs.set("tok", s);
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "permission-denied");
});

test("verify: the account id is sha256(uid), never the raw uid", async () => {
  const { play, deps } = setup();
  const s = playSub("alice");
  s.externalAccountIdentifiers = { obfuscatedExternalAccountId: "alice" };
  play.subs.set("tok", s);
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "permission-denied");
});

test("verify: a token already bound to another account is refused", async () => {
  const { store, play, deps } = setup({ purchaseTokens: { [sha256Hex("tok")]: { uid: "bob", productId: "lockin_pro" } } });
  play.subs.set("tok", playSub("alice"));
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "permission-denied");
  assert.equal(store.read("entitlements/alice"), null);
});

test("verify: a replacement whose linked token is someone else's is refused", async () => {
  const { store, play, deps } = setup({ purchaseTokens: { [sha256Hex("old")]: { uid: "bob", productId: "lockin_pro" } } });
  play.subs.set("new", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { linked: "old" }));
  await rejects(verifyPlayPurchase(deps, "alice", args("new")), "permission-denied");
  assert.equal(store.read("entitlements/alice"), null);
});

test("verify: another product's subscription is refused", async () => {
  const { play, deps } = setup();
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { product: "something_else" }));
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "invalid-argument");
});

test("verify: already acknowledged → no second acknowledge", async () => {
  const { play, deps } = setup();
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { ack: true }));
  await verifyPlayPurchase(deps, "alice", args("tok"));
  assert.deepEqual(play.acks, []);
});

test("verify: a pending (not yet paid) purchase is recorded inactive and not acknowledged", async () => {
  const { store, play, deps } = setup();
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_PENDING"));
  const r = await verifyPlayPurchase(deps, "alice", args("tok"));
  assert.equal((r as { entitlement: Record<string, unknown> }).entitlement.active, false);
  assert.equal((store.read("entitlements/alice") as Record<string, unknown>).active, false);
  assert.deepEqual(play.acks, []);
});

test("verify: acknowledge failing → unavailable, entitlement kept, the next call acknowledges", async () => {
  const { store, play, deps } = setup();
  play.subs.set("tok", playSub("alice"));
  play.ackFails = true;
  await rejects(verifyPlayPurchase(deps, "alice", args("tok")), "unavailable");
  assert.equal((store.read("entitlements/alice") as Record<string, unknown>).active, true);
  play.ackFails = false;
  await verifyPlayPurchase(deps, "alice", args("tok"));
  assert.deepEqual(play.acks, ["tok"]);
});

test("verify: test purchases are marked under billing, not in the entitlement", async () => {
  const { store, play, deps } = setup();
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { test: true }));
  await verifyPlayPurchase(deps, "alice", args("tok"));
  assert.deepEqual(store.read("billing/alice/play"), { tokenHash: sha256Hex("tok"), test: true });
  assert.equal("test" in (store.read("entitlements/alice") as object), false);
});

// ── play-rtdn ──────────────────────────────────────────────────────────────────────────────────────────────

const note = (type: number, token = "tok"): RtdnMessage => ({
  version: "1.0", packageName: PACKAGE_NAME, eventTimeMillis: String(NOW),
  subscriptionNotification: { version: "1.0", notificationType: type, purchaseToken: token, subscriptionId: "lockin_pro" },
});

async function verified(state = "SUBSCRIPTION_STATE_ACTIVE", o = {}) {
  const s = setup();
  s.play.subs.set("tok", playSub("alice", state, o));
  await verifyPlayPurchase(s.deps, "alice", args("tok"));
  return s;
}

/** What Play reports after each notification type, and the entitlement it should produce. */
const AFTER: Record<number, [string, { expiry?: number; trial?: boolean }, boolean, string]> = {
  1: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],                // RECOVERED
  2: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],                // RENEWED
  3: ["SUBSCRIPTION_STATE_CANCELED", {}, true, "canceled"],            // CANCELED, entitled to period end
  4: ["SUBSCRIPTION_STATE_ACTIVE", { trial: true }, true, "trial"],    // PURCHASED
  5: ["SUBSCRIPTION_STATE_ON_HOLD", { expiry: NOW - DAY }, false, "on_hold"], // ON_HOLD
  6: ["SUBSCRIPTION_STATE_IN_GRACE_PERIOD", { expiry: NOW - DAY }, true, "grace"], // IN_GRACE_PERIOD
  7: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],                // RESTARTED
  8: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],                // PRICE_CHANGE_CONFIRMED
  9: ["SUBSCRIPTION_STATE_ACTIVE", { expiry: NOW + 400 * DAY }, true, "active"], // DEFERRED
  10: ["SUBSCRIPTION_STATE_PAUSED", {}, false, "on_hold"],             // PAUSED
  11: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],               // PAUSE_SCHEDULE_CHANGED
  12: ["SUBSCRIPTION_STATE_ACTIVE", {}, false, "expired"],             // REVOKED: ends now, whatever Play says
  13: ["SUBSCRIPTION_STATE_EXPIRED", { expiry: NOW - DAY }, false, "expired"], // EXPIRED
  17: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],               // ITEMS_CHANGED
  18: ["SUBSCRIPTION_STATE_CANCELED", {}, true, "canceled"],           // CANCELLATION_SCHEDULED
  19: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],               // PRICE_CHANGE_UPDATED
  20: ["SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED", {}, false, "expired"], // PENDING_PURCHASE_CANCELED
  22: ["SUBSCRIPTION_STATE_ACTIVE", {}, true, "active"],               // PRICE_STEP_UP_CONSENT_UPDATED
};

test("rtdn: every notification type re-reads the subscription and rewrites the entitlement", async () => {
  assert.deepEqual(Object.keys(AFTER).sort(), Object.keys(RTDN_TYPES).sort(), "a case for every type");
  for (const [type, [state, o, active, status]] of Object.entries(AFTER)) {
    const { store, play, deps } = await verified();
    play.gets.length = 0;
    play.subs.set("tok", playSub("alice", state, { ack: true, ...o }));
    const out = await handleRtdn(deps, `m-${type}`, note(Number(type)));
    const name = RTDN_TYPES[Number(type)];
    assert.equal(out, "applied", name);
    assert.deepEqual(play.gets, ["tok"], `${name} re-reads`);
    const e = store.read("entitlements/alice") as Record<string, unknown>;
    assert.equal(e.active, active, name);
    assert.equal(e.status, status, name);
    assert.deepEqual(store.read(`rtdnSeen/m-${type}`), { at: NOW, type: name, outcome: "applied" });
  }
});

test("rtdn: a duplicate message is skipped without calling Play", async () => {
  const { play, deps } = await verified();
  assert.equal(await handleRtdn(deps, "m1", note(2)), "applied");
  play.gets.length = 0;
  assert.equal(await handleRtdn(deps, "m1", note(2)), "duplicate");
  assert.deepEqual(play.gets, []);
});

test("rtdn: trialUsed stays true after the trial ends and the plan renews", async () => {
  const { store, play, deps } = await verified("SUBSCRIPTION_STATE_ACTIVE", { trial: true });
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { ack: true }));
  await handleRtdn(deps, "m1", note(2));
  const e = store.read("entitlements/alice") as Record<string, unknown>;
  assert.equal(e.status, "active");
  assert.equal(e.trialUsed, true);
  assert.equal("trialEndsAt" in e, false);
});

test("rtdn: other packages, test notifications and one-time products are ignored", async () => {
  const { store, play, deps } = await verified();
  const before = store.read("entitlements/alice");
  assert.equal(await handleRtdn(deps, "a", { ...note(13), packageName: "com.evil" }), "wrong-package");
  assert.equal(await handleRtdn(deps, "b", null), "wrong-package");
  assert.equal(await handleRtdn(deps, "c", { packageName: PACKAGE_NAME, testNotification: { version: "1.0" } }), "test");
  assert.equal(await handleRtdn(deps, "d", { packageName: PACKAGE_NAME, oneTimeProductNotification: {} }), "not-subscription");
  assert.equal(await handleRtdn(deps, "e", { ...note(13), subscriptionNotification: { notificationType: 13, purchaseToken: "tok", subscriptionId: "other" } }), "not-subscription");
  assert.deepEqual(store.read("entitlements/alice"), before);
  assert.equal(play.gets.length, 1, "only the verify call");
});

test("rtdn: a token nobody verified is recorded as seen and changes nothing", async () => {
  const { store, play, deps } = setup();
  play.subs.set("stray", playSub("alice"));
  assert.equal(await handleRtdn(deps, "m", note(4, "stray")), "unknown-token");
  assert.equal(store.read("entitlements/alice"), null);
  assert.equal((store.read("rtdnSeen/m") as Record<string, unknown>).outcome, "unknown-token");
});

test("rtdn: a re-subscribe (linked token) is bound to the same account and acknowledged", async () => {
  const { store, play, deps } = await verified("SUBSCRIPTION_STATE_EXPIRED", { expiry: NOW - DAY, ack: true });
  play.subs.set("new", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { linked: "tok", base: "monthly" }));
  assert.equal(await handleRtdn(deps, "m", note(4, "new")), "applied");
  assert.equal((store.read(`purchaseTokens/${sha256Hex("new")}`) as Record<string, unknown>).uid, "alice");
  const e = store.read("entitlements/alice") as Record<string, unknown>;
  assert.equal(e.active, true);
  assert.equal(e.plan, "monthly");
  assert.deepEqual(play.acks, ["new"]);
});

test("rtdn: a linked token whose account id isn't the bound account's is not attached", async () => {
  const { store, play, deps } = await verified("SUBSCRIPTION_STATE_EXPIRED", { expiry: NOW - DAY, ack: true });
  play.subs.set("new", playSub("mallory", "SUBSCRIPTION_STATE_ACTIVE", { linked: "tok" }));
  assert.equal(await handleRtdn(deps, "m", note(4, "new")), "unknown-token");
  assert.equal((store.read("entitlements/alice") as Record<string, unknown>).active, false);
});

test("rtdn: the old token expiring after a replacement doesn't end the new one (stale)", async () => {
  const { store, play, deps } = await verified("SUBSCRIPTION_STATE_ACTIVE", { ack: true });
  play.subs.set("new", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", { linked: "tok", base: "monthly", ack: true }));
  await handleRtdn(deps, "m1", note(17, "new"));
  play.subs.set("tok", playSub("alice", "SUBSCRIPTION_STATE_EXPIRED", { expiry: NOW - 1, ack: true }));
  assert.equal(await handleRtdn(deps, "m2", note(13, "tok")), "stale");
  const e = store.read("entitlements/alice") as Record<string, unknown>;
  assert.equal(e.active, true);
  assert.equal(e.plan, "monthly");
});

test("rtdn: a voided purchase (refund, chargeback) ends the entitlement at once", async () => {
  const { store, deps } = await verified();
  const out = await handleRtdn(deps, "v", {
    packageName: PACKAGE_NAME, voidedPurchaseNotification: { purchaseToken: "tok", orderId: "GPA.1", productType: 1, refundType: 1 },
  });
  assert.equal(out, "applied");
  const e = store.read("entitlements/alice") as Record<string, unknown>;
  assert.equal(e.active, false);
  assert.equal(e.status, "expired");
});

test("rtdn: a voided one-time product or unknown token changes nothing", async () => {
  const { store, deps } = await verified();
  const before = store.read("entitlements/alice");
  assert.equal(await handleRtdn(deps, "v1", { packageName: PACKAGE_NAME, voidedPurchaseNotification: { purchaseToken: "tok", productType: 2 } }), "not-subscription");
  assert.equal(await handleRtdn(deps, "v2", { packageName: PACKAGE_NAME, voidedPurchaseNotification: { purchaseToken: "nope", productType: 1 } }), "unknown-token");
  assert.deepEqual(store.read("entitlements/alice"), before);
});

test("rtdn: a token Play no longer knows (4xx) is marked seen; a 5xx throws so Pub/Sub retries", async () => {
  const { store, play, deps } = await verified();
  play.errors.set("tok", new PlayApiError("gone", 410));
  assert.equal(await handleRtdn(deps, "g", note(13)), "gone");
  play.errors.set("tok", new PlayApiError("down", 503));
  await assert.rejects(handleRtdn(deps, "r", note(2)), PlayApiError);
  assert.equal(store.read("rtdnSeen/r"), null, "not marked seen, so the retry runs");
  play.errors.delete("tok");
  assert.equal(await handleRtdn(deps, "r", note(2)), "applied");
});

test("rtdn: odd message ids are stored under a safe key", async () => {
  const { store, deps } = await verified();
  await handleRtdn(deps, "a.b#c$d[e]/f", note(2));
  assert.notEqual(store.read("rtdnSeen/a_b_c_d_e__f"), null);
});
