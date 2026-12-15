import { test } from "node:test";
import assert from "node:assert/strict";
import Stripe from "stripe";
import { HttpsError } from "firebase-functions/v2/https";
import { fromStripe, toStored, type StripeSubscription } from "../src/entitlement";
import {
  CANCEL_URL, createCheckoutSession, createPortalSession, handleStripeWebhook, PORTAL_RETURN_URL, SUCCESS_URL,
  type CheckoutParams, type StripeApi, type StripeDeps, type StripeEvent,
} from "../src/billing/stripe";
import { MemStore } from "./memStore";

// Test-mode price ids (docs and tests only; production reads params STRIPE_PRICE_YEARLY / STRIPE_PRICE_MONTHLY).
const PRICES = { yearly: "price_1Ukcj3Q0JHiR8QSQDzB3RJan", monthly: "price_1UkcjmQ0JHiR8QSQsqxZTj95" };
const NOW = Date.parse("2026-12-09T04:00:00Z");
const S = Math.floor(NOW / 1000);
const DAY_S = 24 * 60 * 60;
/** A made-up signing secret: signatures are computed and checked locally by the real SDK, no network. */
const WHSEC = "whsec_test_only_not_a_real_secret";
const sdk = new Stripe("sk_test_dummy_never_used_for_network");

function sub(o: Partial<StripeSubscription> & { price?: string; end?: number } = {}): StripeSubscription {
  const { price, end, ...rest } = o;
  return {
    id: "sub_1", status: "active", customer: "cus_1", cancel_at_period_end: false,
    trial_start: null, trial_end: null, metadata: { uid: "alice", plan: "yearly" },
    items: { data: [{ price: { id: price ?? PRICES.yearly }, current_period_end: end ?? S + 365 * DAY_S }] },
    ...rest,
  };
}

/** Records calls; subscriptions come from `subs`. constructEvent is the real SDK check. */
class FakeStripe implements StripeApi {
  customers: Array<[{ email?: string; metadata: Record<string, string> }, string]> = [];
  sessions: CheckoutParams[] = [];
  portals: Array<{ customer: string; return_url: string }> = [];
  retrieved: string[] = [];
  subs = new Map<string, StripeSubscription>();
  down = false;
  async createCustomer(p: { email?: string; metadata: Record<string, string> }, key: string) {
    this.customers.push([p, key]);
    return { id: `cus_${this.customers.length}` };
  }
  async createCheckoutSession(p: CheckoutParams) {
    this.sessions.push(p);
    return { id: `cs_test_${this.sessions.length}`, url: `https://checkout.stripe.com/c/pay/cs_test_${this.sessions.length}` };
  }
  async createPortalSession(p: { customer: string; return_url: string }) {
    this.portals.push(p);
    return { url: "https://billing.stripe.com/p/session/test_1" };
  }
  async retrieveSubscription(id: string) {
    this.retrieved.push(id);
    if (this.down) throw new Error("ECONNRESET");
    const s = this.subs.get(id);
    if (!s) throw new Error("No such subscription");
    return JSON.parse(JSON.stringify(s)) as StripeSubscription;
  }
  constructEvent(raw: Buffer, sig: string) {
    return sdk.webhooks.constructEvent(raw, sig, WHSEC) as unknown as StripeEvent;
  }
}

function setup(seed: Record<string, unknown> = {}, email: string | null = "alice@example.com") {
  const store = new MemStore(seed);
  const stripe = new FakeStripe();
  const deps: StripeDeps = { store, stripe, prices: PRICES, email: async () => email, now: () => NOW };
  return { store, stripe, deps };
}

async function rejects(p: Promise<unknown>, code: string) {
  await assert.rejects(p, (e: unknown) => e instanceof HttpsError && e.code === code);
}

function signed(ev: { id: string; type: string; object: Record<string, unknown> }) {
  const payload = JSON.stringify({ id: ev.id, object: "event", type: ev.type, livemode: false, data: { object: ev.object } });
  return { raw: Buffer.from(payload), sig: sdk.webhooks.generateTestHeaderString({ payload, secret: WHSEC }) };
}
async function deliver(deps: StripeDeps, ev: { id: string; type: string; object: Record<string, unknown> }) {
  const { raw, sig } = signed(ev);
  return handleStripeWebhook(deps, raw, sig);
}
const completed = (id = "evt_1") => ({
  id, type: "checkout.session.completed",
  object: { id: "cs_test_1", object: "checkout.session", mode: "subscription", client_reference_id: "alice",
    metadata: { uid: "alice", plan: "yearly" }, customer: "cus_1", subscription: "sub_1" },
});
const subEvent = (type: string, id: string, s: StripeSubscription) => ({ id, type, object: { ...s, object: "subscription" } as Record<string, unknown> });
const ent = (store: MemStore, uid = "alice") => store.read(`entitlements/${uid}`) as Record<string, unknown> | null;

// ── fromStripe ─────────────────────────────────────────────────────────────────────────────────────────────

test("fromStripe: every status", () => {
  const cases: Array<[string, boolean, boolean, string]> = [
    ["trialing", false, true, "trial"], ["trialing", true, true, "canceled"],
    ["active", false, true, "active"], ["active", true, true, "canceled"],
    ["past_due", false, true, "grace"], ["unpaid", false, false, "on_hold"], ["paused", false, false, "on_hold"],
    ["canceled", false, false, "expired"], ["incomplete", false, false, "expired"],
    ["incomplete_expired", false, false, "expired"], ["something_new", false, false, "expired"],
  ];
  for (const [status, cancel, active, want] of cases) {
    const e = fromStripe(sub({ status, cancel_at_period_end: cancel }), PRICES, NOW);
    assert.equal(e.active, active, status);
    assert.equal(e.status, want, `${status} cancel=${cancel}`);
  }
});

test("fromStripe: plan from the price, period end from the item (or the old top-level field), trial fields", () => {
  const t = fromStripe(sub({ status: "trialing", trial_start: S, trial_end: S + 7 * DAY_S, end: S + 7 * DAY_S }), PRICES, NOW);
  assert.deepEqual(t, {
    active: true, plan: "yearly", source: "stripe", status: "trial", trialUsed: true,
    trialEndsAt: (S + 7 * DAY_S) * 1000, currentPeriodEnd: (S + 7 * DAY_S) * 1000, updatedAt: NOW,
  });
  assert.equal(fromStripe(sub({ price: PRICES.monthly }), PRICES, NOW).plan, "monthly");
  const old = sub();
  old.items = { data: [{ price: { id: PRICES.yearly } }] };
  old.current_period_end = S + 10;
  assert.equal(fromStripe(old, PRICES, NOW).currentPeriodEnd, (S + 10) * 1000);
  const after = fromStripe(sub({ trial_start: S - 8 * DAY_S, trial_end: S - DAY_S }), PRICES, NOW);
  assert.equal(after.trialUsed, true);
  assert.equal(after.trialEndsAt, null);
});

test("fromStripe: a price this app doesn't sell never entitles", () => {
  const e = fromStripe(sub({ price: "price_something_else" }), PRICES, NOW);
  assert.equal(e.active, false);
  assert.equal(e.plan, null);
  assert.equal(fromStripe(sub(), { yearly: "", monthly: "" }, NOW).active, false, "unset params");
});

// ── createCheckoutSession ──────────────────────────────────────────────────────────────────────────────────

test("checkout: yearly, never trialed → 7-day trial, uid in client_reference_id and metadata, Auth email", async () => {
  const { store, stripe, deps } = setup();
  const r = await createCheckoutSession(deps, "alice", { plan: "yearly" });
  assert.deepEqual(r, { alreadyActive: false, url: "https://checkout.stripe.com/c/pay/cs_test_1", id: "cs_test_1", trial: true });
  assert.deepEqual(stripe.customers, [[{ email: "alice@example.com", metadata: { uid: "alice" } }, "lockin-customer-alice"]]);
  assert.deepEqual(stripe.sessions[0], {
    mode: "subscription", customer: "cus_1", client_reference_id: "alice", metadata: { uid: "alice", plan: "yearly" },
    line_items: [{ price: PRICES.yearly, quantity: 1 }],
    subscription_data: { metadata: { uid: "alice", plan: "yearly" }, trial_period_days: 7 },
    success_url: "https://lockinme.com/pro/done", cancel_url: "https://lockinme.com/pro/cancel",
  });
  assert.equal(SUCCESS_URL, "https://lockinme.com/pro/done");
  assert.equal(CANCEL_URL, "https://lockinme.com/pro/cancel");
  assert.equal(store.read("billing/alice/stripe/customerId"), "cus_1");
  assert.equal(store.read("stripeCustomers/cus_1"), "alice");
});

test("checkout: yearly after a trial was used (on either store) → no trial", async () => {
  const lapsed = toStored({ active: false, plan: "yearly", source: "play", status: "expired", trialUsed: true,
    trialEndsAt: null, currentPeriodEnd: NOW - 1, updatedAt: NOW });
  const { stripe, deps } = setup({ entitlements: { alice: lapsed } });
  const r = await createCheckoutSession(deps, "alice", { plan: "yearly" });
  assert.equal(r.trial, false);
  assert.deepEqual(stripe.sessions[0].subscription_data, { metadata: { uid: "alice", plan: "yearly" } });
});

test("checkout: monthly never has a trial", async () => {
  const { stripe, deps } = setup();
  const r = await createCheckoutSession(deps, "alice", { plan: "monthly" });
  assert.equal(r.trial, false);
  assert.equal(stripe.sessions[0].line_items[0].price, PRICES.monthly);
  assert.equal("trial_period_days" in stripe.sessions[0].subscription_data, false);
});

test("checkout: the customer is created once and reused", async () => {
  const { stripe, deps } = setup();
  await createCheckoutSession(deps, "alice", { plan: "yearly" });
  await createCheckoutSession(deps, "alice", { plan: "monthly" });
  assert.equal(stripe.customers.length, 1);
  assert.equal(stripe.sessions[1].customer, "cus_1");
});

test("checkout: an account with no email still gets a customer (Checkout asks for it)", async () => {
  const { stripe, deps } = setup({}, null);
  await createCheckoutSession(deps, "alice", { plan: "monthly" });
  assert.deepEqual(stripe.customers[0][0], { metadata: { uid: "alice" } });
});

test("checkout: bad plan → invalid-argument; prices not configured → failed-precondition; nothing created", async () => {
  const { stripe, deps } = setup();
  for (const d of [{}, { plan: "weekly" }, { plan: "legacy" }, null, "yearly"]) {
    await rejects(createCheckoutSession(deps, "alice", d), "invalid-argument");
  }
  await rejects(createCheckoutSession({ ...deps, prices: { yearly: "", monthly: "" } }, "alice", { plan: "yearly" }), "failed-precondition");
  assert.equal(stripe.customers.length + stripe.sessions.length, 0);
});

// ── createPortalSession ────────────────────────────────────────────────────────────────────────────────────

test("portal: needs a Stripe customer; returns the portal URL", async () => {
  const { stripe, deps } = setup();
  await rejects(createPortalSession(deps, "alice"), "failed-precondition");
  await createCheckoutSession(deps, "alice", { plan: "yearly" });
  assert.deepEqual(await createPortalSession(deps, "alice"), { url: "https://billing.stripe.com/p/session/test_1" });
  assert.deepEqual(stripe.portals, [{ customer: "cus_1", return_url: PORTAL_RETURN_URL }]);
});

test("portal: bob can't open alice's portal (it's keyed by the caller's own uid)", async () => {
  const { deps } = setup({ billing: { alice: { stripe: { customerId: "cus_1" } } } });
  await rejects(createPortalSession(deps, "bob"), "failed-precondition");
});

// ── stripeWebhook ──────────────────────────────────────────────────────────────────────────────────────────

test("webhook: missing or bad signature → 400, nothing written", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub());
  const { raw, sig } = signed(completed());
  assert.equal((await handleStripeWebhook(deps, raw, undefined)).status, 400);
  assert.equal((await handleStripeWebhook(deps, undefined, sig)).status, 400);
  assert.equal((await handleStripeWebhook(deps, raw, "t=1,v1=deadbeef")).status, 400);
  const other = sdk.webhooks.generateTestHeaderString({ payload: raw.toString(), secret: "whsec_someone_else" });
  assert.equal((await handleStripeWebhook(deps, raw, other)).status, 400, "signed with another secret");
  const tampered = Buffer.from(raw.toString().replace("\"alice\"", "\"mallory\""));
  assert.equal((await handleStripeWebhook(deps, tampered, sig)).status, 400, "body changed after signing");
  assert.deepEqual(store.root, {});
  assert.deepEqual(stripe.retrieved, []);
});

test("webhook: checkout.session.completed (yearly trial) writes the entitlement from the re-read subscription", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub({ status: "trialing", trial_start: S, trial_end: S + 7 * DAY_S, end: S + 7 * DAY_S }));
  const r = await deliver(deps, completed());
  assert.deepEqual(r, { status: 200, body: { received: true, outcome: "applied" } });
  assert.deepEqual(ent(store), {
    active: true, plan: "yearly", source: "stripe", status: "trial", trialUsed: true,
    trialEndsAt: (S + 7 * DAY_S) * 1000, currentPeriodEnd: (S + 7 * DAY_S) * 1000, updatedAt: NOW,
  });
  assert.equal(store.read("stripeCustomers/cus_1"), "alice");
  assert.equal(store.read("billing/alice/stripe/subscriptionId"), "sub_1");
  assert.deepEqual(store.read("stripeEvents/evt_1"), { type: "checkout.session.completed", at: NOW, outcome: "applied" });
});

test("webhook: the same event twice is processed once (idempotent by event id)", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub());
  await deliver(deps, completed());
  const writes = store.writes;
  const r = await deliver(deps, completed());
  assert.deepEqual(r, { status: 200, body: { received: true, outcome: "duplicate" } });
  assert.equal(stripe.retrieved.length, 1);
  assert.equal(store.writes, writes);
});

test("webhook: subscription created / updated / deleted follow Stripe's current state", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub());
  await deliver(deps, subEvent("customer.subscription.created", "evt_c", sub()));
  assert.equal(ent(store)!.status, "active");

  stripe.subs.set("sub_1", sub({ cancel_at_period_end: true }));
  await deliver(deps, subEvent("customer.subscription.updated", "evt_u", sub({ cancel_at_period_end: true })));
  assert.equal(ent(store)!.status, "canceled");
  assert.equal(ent(store)!.active, true);

  stripe.subs.set("sub_1", sub({ status: "canceled" }));
  await deliver(deps, subEvent("customer.subscription.deleted", "evt_d", sub({ status: "canceled" })));
  assert.equal(ent(store)!.status, "expired");
  assert.equal(ent(store)!.active, false);
});

test("webhook: an out-of-order event can't roll the state back (it re-reads the subscription)", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub({ status: "canceled" }));
  await deliver(deps, subEvent("customer.subscription.deleted", "evt_late1", sub({ status: "canceled" })));
  // An older "active" update arrives after the deletion.
  await deliver(deps, subEvent("customer.subscription.updated", "evt_late0", sub({ status: "active" })));
  assert.equal(ent(store)!.active, false);
});

test("webhook: invoice.payment_failed → grace while Stripe retries, on_hold once it gives up (both invoice shapes)", async () => {
  const { store, stripe, deps } = setup({ stripeCustomers: { cus_1: "alice" } });
  stripe.subs.set("sub_1", sub({ status: "past_due" }));
  await deliver(deps, { id: "evt_f1", type: "invoice.payment_failed", object: {
    object: "invoice", customer: "cus_1",
    parent: { type: "subscription_details", subscription_details: { subscription: "sub_1", metadata: { uid: "alice" } } },
  } });
  assert.equal(ent(store)!.status, "grace");
  assert.equal(ent(store)!.active, true);

  stripe.subs.set("sub_1", sub({ status: "unpaid" }));
  await deliver(deps, { id: "evt_f2", type: "invoice.payment_failed", object: { object: "invoice", customer: "cus_1", subscription: "sub_1" } });
  assert.equal(ent(store)!.status, "on_hold");
  assert.equal(ent(store)!.active, false);
});

test("webhook: other event types are acknowledged and ignored", async () => {
  const { store, stripe, deps } = setup();
  const r = await deliver(deps, { id: "evt_x", type: "invoice.paid", object: { object: "invoice", subscription: "sub_1" } });
  assert.deepEqual(r, { status: 200, body: { received: true, outcome: "ignored" } });
  assert.equal(ent(store), null);
  assert.deepEqual(stripe.retrieved, []);
  const pay = await deliver(deps, { ...completed("evt_p"), object: { ...completed().object, mode: "payment", subscription: null } });
  assert.equal(pay.body.outcome, "ignored");
});

test("webhook: an event for a customer we can't tie to an account is recorded and changes nothing", async () => {
  const { store, stripe, deps } = setup();
  const orphan = sub({ metadata: {}, customer: "cus_unknown" });
  stripe.subs.set("sub_1", orphan);
  const r = await deliver(deps, subEvent("customer.subscription.updated", "evt_o", orphan));
  assert.equal(r.body.outcome, "unknown-customer");
  assert.equal(ent(store), null);
});

test("webhook: a subscription whose metadata names another account is refused", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub({ metadata: { uid: "bob" } }));
  const r = await deliver(deps, completed());
  assert.equal(r.body.outcome, "uid-mismatch");
  assert.equal(ent(store), null);
  assert.equal(ent(store, "bob"), null);
});

test("webhook: a customer already tied to another account is refused", async () => {
  const { store, stripe, deps } = setup({ stripeCustomers: { cus_1: "bob" } });
  stripe.subs.set("sub_1", sub());
  assert.equal((await deliver(deps, completed())).body.outcome, "uid-mismatch");
  assert.equal(ent(store), null);
});

test("webhook: Stripe unreachable → 500 and not marked seen, so Stripe's retry is processed", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub());
  stripe.down = true;
  assert.equal((await deliver(deps, completed())).status, 500);
  assert.equal(store.read("stripeEvents/evt_1"), null);
  stripe.down = false;
  assert.equal((await deliver(deps, completed())).body.outcome, "applied");
});

test("webhook: trialUsed survives the subscription ending, so a later yearly checkout has no trial", async () => {
  const { store, stripe, deps } = setup();
  stripe.subs.set("sub_1", sub({ status: "trialing", trial_start: S, trial_end: S + 7 * DAY_S }));
  await deliver(deps, completed());
  stripe.subs.set("sub_1", sub({ status: "canceled", trial_start: null, trial_end: null }));
  await deliver(deps, subEvent("customer.subscription.deleted", "evt_d", sub({ status: "canceled" })));
  assert.equal(ent(store)!.active, false);
  assert.equal(ent(store)!.trialUsed, true);
  assert.equal((await createCheckoutSession(deps, "alice", { plan: "yearly" })).trial, false);
});
