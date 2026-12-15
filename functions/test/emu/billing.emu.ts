/**
 * Billing against the RTDB EMULATOR (project demo-lockin; a demo- project can never reach production), with the
 * production database.rules.json loaded by the emulator (repo-root firebase.json). Run: `npm run test:emu`.
 *
 * The handlers write through the real Admin SDK (adminStore). Google Play and Stripe are fakes: no network.
 * Webhook signatures are made and checked locally by the real Stripe SDK. Then clients, over the emulator's REST
 * API with real rules, try every way to write /entitlements, and fail.
 */
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import Stripe from "stripe";
import { initializeApp, deleteApp, type App } from "firebase-admin/app";
import { getDatabase, type Database } from "firebase-admin/database";
import { sha256Hex, type PlaySubscription, type StripeSubscription } from "../../src/entitlement";
import { adminStore, type Store } from "../../src/billing/store";
import { applyEntitlement, entitlementSig } from "../../src/billing/apply";
import { pruneBillingEvents, RETENTION_MS } from "../../src/billing/prune";
import type { Entitlement } from "../../src/entitlement";
import { handleRtdn, PACKAGE_NAME, verifyPlayPurchase, type PlayApi } from "../../src/billing/play";
import {
  createCheckoutSession, handleStripeWebhook, type CheckoutParams, type StripeApi, type StripeEvent,
} from "../../src/billing/stripe";

const HOST = process.env.FIREBASE_DATABASE_EMULATOR_HOST;
if (!HOST) throw new Error("Run under the emulator: npm run test:emu");
const NS = "demo-lockin-default-rtdb";
const NOW = Date.now();
const DAY = 24 * 60 * 60 * 1000;
const PRICES = { yearly: "price_1Ukcj3Q0JHiR8QSQDzB3RJan", monthly: "price_1UkcjmQ0JHiR8QSQsqxZTj95" };
const WHSEC = "whsec_test_only_not_a_real_secret";
const sdk = new Stripe("sk_test_dummy_never_used_for_network");

let app: App;
let db: Database;
let store: Store;

before(async () => {
  app = initializeApp({ projectId: "demo-lockin", databaseURL: `http://${HOST}?ns=${NS}` }, "billing-emu");
  db = getDatabase(app);
  store = adminStore(db);
  await db.ref().set(null);
});
after(async () => {
  await db.ref().set(null);
  await deleteApp(app);
});

// ── Fakes ──────────────────────────────────────────────────────────────────────────────────────────────────
const playSubs = new Map<string, PlaySubscription>();
const acks: string[] = [];
const play: PlayApi = {
  get: async (t) => { const s = playSubs.get(t); if (!s) throw new Error("unknown"); return structuredClone(s); },
  acknowledge: async (t) => { acks.push(t); const s = playSubs.get(t); if (s) s.acknowledgementState = "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED"; },
};
const playSub = (uid: string, state: string, trial: boolean, expiry: number): PlaySubscription => ({
  subscriptionState: state, acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
  externalAccountIdentifiers: { obfuscatedExternalAccountId: sha256Hex(uid) },
  lineItems: [{ productId: "lockin_pro", expiryTime: new Date(expiry).toISOString(),
    offerDetails: { basePlanId: "yearly", ...(trial ? { offerId: "trial-7d" } : {}) },
    ...(trial ? { offerPhase: { freeTrial: {} } } : {}) }],
});

const stripeSubs = new Map<string, StripeSubscription>();
const sessions: CheckoutParams[] = [];
const stripe: StripeApi = {
  createCustomer: async () => ({ id: "cus_emu_1" }),
  createCheckoutSession: async (p) => { sessions.push(p); return { id: "cs_test_emu", url: "https://checkout.stripe.com/c/pay/cs_test_emu" }; },
  createPortalSession: async () => ({ url: "https://billing.stripe.com/p/session/test_emu" }),
  retrieveSubscription: async (id) => structuredClone(stripeSubs.get(id)!),
  constructEvent: (raw, sig) => sdk.webhooks.constructEvent(raw, sig, WHSEC) as unknown as StripeEvent,
};
const stripeDeps = () => ({ store, stripe, prices: PRICES, email: async () => "carol@example.com", now: () => NOW });
const playDeps = () => ({ store, play, now: () => NOW });
const val = async (p: string) => (await db.ref(p).get()).val();

// ── Handlers on the real database ──────────────────────────────────────────────────────────────────────────

test("emulator: Play purchase → verify → RTDN renew → RTDN duplicate", async () => {
  playSubs.set("tok-alice", playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", true, NOW + 7 * DAY));
  const r = await verifyPlayPurchase(playDeps(), "alice", { purchaseToken: "tok-alice", productId: "lockin_pro" });
  assert.equal(r.alreadyActive, false);
  const e = await val("entitlements/alice");
  assert.deepEqual(Object.keys(e).sort(), ["active", "currentPeriodEnd", "plan", "source", "status", "trialEndsAt", "trialUsed", "updatedAt"]);
  assert.equal(e.status, "trial");
  assert.equal((await val(`purchaseTokens/${sha256Hex("tok-alice")}`)).uid, "alice");
  assert.deepEqual(acks, ["tok-alice"]);

  playSubs.set("tok-alice", { ...playSub("alice", "SUBSCRIPTION_STATE_ACTIVE", false, NOW + 365 * DAY), acknowledgementState: "ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED" });
  const msg = { packageName: PACKAGE_NAME, subscriptionNotification: { notificationType: 2, purchaseToken: "tok-alice", subscriptionId: "lockin_pro" } };
  assert.equal(await handleRtdn(playDeps(), "1234567890", msg), "applied");
  assert.equal(await handleRtdn(playDeps(), "1234567890", msg), "duplicate");
  const renewed = await val("entitlements/alice");
  assert.equal(renewed.status, "active");
  assert.equal(renewed.trialUsed, true);
  assert.notEqual(await val("rtdnSeen/1234567890"), null);
});

test("emulator: a Play subscriber is told alreadyActive by Stripe checkout", async () => {
  assert.deepEqual(await createCheckoutSession(stripeDeps(), "alice", { plan: "yearly" }), { alreadyActive: true, source: "play" });
});

test("emulator: Stripe checkout → signed webhook → entitlement; replay is a duplicate", async () => {
  const c = await createCheckoutSession(stripeDeps(), "carol", { plan: "yearly" });
  assert.equal(c.alreadyActive, false);
  assert.equal(sessions[0].subscription_data.trial_period_days, 7);
  assert.equal(await val("stripeCustomers/cus_emu_1"), "carol");

  const s = Math.floor(NOW / 1000);
  stripeSubs.set("sub_emu_1", {
    id: "sub_emu_1", status: "trialing", customer: "cus_emu_1", trial_start: s, trial_end: s + 7 * 86400,
    metadata: { uid: "carol" }, items: { data: [{ price: { id: PRICES.yearly }, current_period_end: s + 7 * 86400 }] },
  });
  const payload = JSON.stringify({ id: "evt_emu_1", object: "event", type: "checkout.session.completed", data: { object: {
    mode: "subscription", client_reference_id: "carol", metadata: { uid: "carol" }, customer: "cus_emu_1", subscription: "sub_emu_1" } } });
  const sig = sdk.webhooks.generateTestHeaderString({ payload, secret: WHSEC });
  assert.equal((await handleStripeWebhook(stripeDeps(), Buffer.from(payload), sig)).body.outcome, "applied");
  assert.equal((await handleStripeWebhook(stripeDeps(), Buffer.from(payload), sig)).body.outcome, "duplicate");
  const e = await val("entitlements/carol");
  assert.equal(e.source, "stripe");
  assert.equal(e.status, "trial");
  assert.equal(e.active, true);
  assert.notEqual(await val("stripeEvents/evt_emu_1"), null);
});

// ── Concurrency on the real database ───────────────────────────────────────────────────────────────────────

test("emulator: concurrent Stripe expiry and Play purchase from two cold instances → a serial outcome, owner consistent", async () => {
  const ent = (o: Partial<Entitlement>): Entitlement => ({
    active: true, plan: "yearly", source: "stripe", status: "active", trialUsed: false,
    trialEndsAt: null, currentPeriodEnd: NOW + 30 * DAY, updatedAt: NOW, ...o,
  });
  for (let round = 0; round < 8; round++) {
    const uid = `race${round}`;
    await applyEntitlement(store, uid, ent({}), "sub_1");
    // Two fresh Admin apps: empty local caches, so each transaction first runs against null, like a cold Function.
    const a1 = initializeApp({ projectId: "demo-lockin", databaseURL: `http://${HOST}?ns=${NS}` }, `race-a-${round}`);
    const a2 = initializeApp({ projectId: "demo-lockin", databaseURL: `http://${HOST}?ns=${NS}` }, `race-b-${round}`);
    const [r1, r2] = await Promise.all([
      applyEntitlement(adminStore(getDatabase(a1)), uid, ent({ active: false, status: "expired" }), "sub_1"),
      applyEntitlement(adminStore(getDatabase(a2)), uid, ent({ source: "play" }), "tok"),
    ]);
    await Promise.all([deleteApp(a1), deleteApp(a2)]);
    const e = await val(`entitlements/${uid}`);
    const owner = await val(`billing/${uid}/owner`);
    assert.equal(owner.sig, entitlementSig(e), `round ${round}: owner describes the entitlement`);
    assert.equal(r1, "written", `round ${round}: the subscription's own expiry always applies`);
    // Expiry first → the Play purchase is written over it. Purchase first → it's a conflict, then Stripe expires.
    if (r2 === "written") assert.deepEqual([e.source, e.active, owner.key], ["play", true, "tok"]);
    else {
      assert.equal(r2, "conflict");
      assert.deepEqual([e.source, e.active, owner.key], ["stripe", false, "sub_1"]);
      assert.notEqual(await val(`billingConflicts/${uid}/play`), null);
    }
  }
});

test("emulator: pruneBillingEvents pages through the real database by key", async () => {
  const old = NOW - RETENTION_MS - DAY;
  const updates: Record<string, unknown> = {};
  for (let i = 0; i < 25; i++) {
    updates[`stripeEvents/evt_prune_${String(i).padStart(2, "0")}`] = { type: "x", at: i < 10 ? old : NOW };
    updates[`rtdnSeen/${9_000_000_000 + i}`] = { type: "RENEWED", at: i % 5 === 0 ? NOW : old };
  }
  updates["rtdnSeen/noStamp"] = { type: "RENEWED" };
  await db.ref().update(updates);
  const before = { s: Object.keys((await val("stripeEvents")) ?? {}).length, r: Object.keys((await val("rtdnSeen")) ?? {}).length };
  const r = await pruneBillingEvents(store, NOW, 4);
  assert.equal(r.deleted.stripeEvents, 10);
  assert.equal(r.deleted.rtdnSeen, 20);
  assert.equal(r.stamped.rtdnSeen, 1);
  assert.equal(Object.keys(await val("stripeEvents")).length, before.s - 10);
  assert.equal(Object.keys(await val("rtdnSeen")).length, before.r - 20);
  assert.equal(await val("rtdnSeen/noStamp/at"), NOW);
  assert.notEqual(await val("entitlements/alice"), null);
});

// ── Clients, through the real rules ────────────────────────────────────────────────────────────────────────

const b64 = (o: object) => Buffer.from(JSON.stringify(o)).toString("base64url");
/** An unsigned ID token: the emulator accepts it and applies the rules as that user. */
function idToken(uid: string) {
  const t = Math.floor(Date.now() / 1000);
  return `${b64({ alg: "none", typ: "JWT" })}.${b64({
    sub: uid, user_id: uid, aud: "demo-lockin", iss: "https://securetoken.google.com/demo-lockin",
    iat: t, exp: t + 3600, auth_time: t, email_verified: true, firebase: { sign_in_provider: "custom", identities: {} },
  })}.`;
}
async function rest(method: string, path: string, uid: string | null, body?: unknown) {
  const auth = uid ? `&auth=${idToken(uid)}` : "";
  const r = await fetch(`http://${HOST}/${path}.json?ns=${NS}${auth}`, {
    method, ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  return r.status;
}

const GRANT = { active: true, plan: "yearly", source: "stripe", status: "active", trialUsed: false, currentPeriodEnd: NOW + 3650 * DAY, updatedAt: NOW };

test("emulator: a client can never write /entitlements, in any form", async () => {
  const before = { alice: await val("entitlements/alice"), carol: await val("entitlements/carol") };
  const attempts: Array<[string, string, string | null, unknown]> = [];
  for (const who of ["alice", "carol", "mallory", null]) {
    for (const target of ["alice", "carol", "mallory"]) {
      attempts.push(
        ["PUT", `entitlements/${target}`, who, GRANT],
        ["PATCH", `entitlements/${target}`, who, { active: true, status: "active" }],
        ["PUT", `entitlements/${target}/active`, who, true],
        ["PUT", `entitlements/${target}/trialUsed`, who, false],
        ["PUT", `entitlements/${target}/currentPeriodEnd`, who, NOW + 3650 * DAY],
        ["PUT", `entitlements/${target}/plan`, who, "legacy"],
        ["DELETE", `entitlements/${target}`, who, undefined],
        ["PATCH", "", who, { [`entitlements/${target}/active`]: true }],
        ["PATCH", "", who, { [`entitlements/${target}`]: GRANT, ...(who ? { [`users/${who}/config/theme`]: "bento" } : {}) }],
      );
    }
    attempts.push(["PUT", "entitlements", who, { [who ?? "x"]: GRANT }], ["DELETE", "entitlements", who, undefined]);
  }
  for (const [method, path, who, body] of attempts) {
    const status = await rest(method, path, who, body);
    assert.ok(status === 401 || status === 403, `${who ?? "signed-out"} ${method} /${path} → ${status}`);
  }
  assert.deepEqual({ alice: await val("entitlements/alice"), carol: await val("entitlements/carol") }, before);
  assert.equal(await val("entitlements/mallory"), null);
  assert.equal(await rest("PUT", "users/mallory/config/theme", "mallory", "bento"), 200, "control: own data still writable");
});

test("emulator: the owner reads their entitlement; nobody reads another's or any server node", async () => {
  assert.equal(await rest("GET", "entitlements/alice", "alice", undefined), 200);
  assert.equal(await rest("GET", "entitlements/alice", "carol", undefined), 401);
  assert.equal(await rest("GET", "entitlements/alice", null, undefined), 401);
  for (const p of ["billing/alice", "billing/carol", "purchaseTokens", "rtdnSeen", "stripeCustomers", "stripeEvents", "billingConflicts"]) {
    assert.equal(await rest("GET", p, "alice", undefined), 401, `GET /${p}`);
    assert.equal(await rest("GET", p, "carol", undefined), 401, `GET /${p}`);
    assert.equal(await rest("PUT", `${p}/x`, "alice", "alice"), 401, `PUT /${p}/x`);
  }
});
