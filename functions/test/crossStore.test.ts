/**
 * One subscription per account: someone already entitled by one store is never sold the other. Both callables
 * answer {alreadyActive: true, source} and touch nothing.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { legacy, sha256Hex, toStored, type Entitlement } from "../src/entitlement";
import { verifyPlayPurchase, type PlayApi } from "../src/billing/play";
import { createCheckoutSession, type StripeApi } from "../src/billing/stripe";
import { MemStore } from "./memStore";

const NOW = Date.parse("2026-12-09T04:00:00Z");
const PRICES = { yearly: "price_1Ukcj3Q0JHiR8QSQDzB3RJan", monthly: "price_1UkcjmQ0JHiR8QSQsqxZTj95" };
const e = (o: Partial<Entitlement>): Entitlement => ({
  active: true, plan: "yearly", source: "play", status: "active", trialUsed: false,
  trialEndsAt: null, currentPeriodEnd: NOW + 1e10, updatedAt: NOW, ...o,
});

/** Any call fails the test: an already-entitled account must not reach either store. */
const noPlay: PlayApi = {
  get: async () => { throw new Error("Play must not be called"); },
  acknowledge: async () => { throw new Error("must not acknowledge"); },
};
const noStripe: StripeApi = {
  createCustomer: async () => { throw new Error("must not create a customer"); },
  createCheckoutSession: async () => { throw new Error("must not create a session"); },
  createPortalSession: async () => { throw new Error("no"); },
  retrieveSubscription: async () => { throw new Error("no"); },
  constructEvent: () => { throw new Error("no"); },
};

const stripeDeps = (store: MemStore) => ({ store, stripe: noStripe, prices: PRICES, email: async () => "a@example.com", now: () => NOW });
const playDeps = (store: MemStore) => ({ store, play: noPlay, now: () => NOW });

for (const status of ["trial", "active", "grace", "canceled"] as const) {
  test(`Play subscriber (${status}) → Stripe checkout answers alreadyActive play`, async () => {
    const store = new MemStore({ entitlements: { alice: toStored(e({ status })) } });
    const before = JSON.stringify(store.root);
    for (const plan of ["yearly", "monthly"]) {
      assert.deepEqual(await createCheckoutSession(stripeDeps(store), "alice", { plan }), { alreadyActive: true, source: "play" });
    }
    assert.equal(JSON.stringify(store.root), before);
  });

  test(`Stripe subscriber (${status}) → verifyPlayPurchase answers alreadyActive stripe, binds and acks nothing`, async () => {
    const store = new MemStore({ entitlements: { alice: toStored(e({ source: "stripe", status })) } });
    const before = JSON.stringify(store.root);
    const r = await verifyPlayPurchase(playDeps(store), "alice", { purchaseToken: "tok", productId: "lockin_pro" });
    assert.deepEqual(r, { alreadyActive: true, source: "stripe" });
    assert.equal(JSON.stringify(store.root), before);
    assert.equal(store.read(`purchaseTokens/${sha256Hex("tok")}`), null, "unbound, so its RTDNs are ignored");
  });
}

test("legacy accounts are told alreadyActive legacy by both", async () => {
  const store = new MemStore({ entitlements: { alice: toStored(legacy(NOW)) } });
  assert.deepEqual(await createCheckoutSession(stripeDeps(store), "alice", { plan: "yearly" }), { alreadyActive: true, source: "legacy" });
  assert.deepEqual(await verifyPlayPurchase(playDeps(store), "alice", { purchaseToken: "tok", productId: "lockin_pro" }),
    { alreadyActive: true, source: "legacy" });
});

test("a Stripe subscriber asking Stripe again gets alreadyActive stripe (use the portal)", async () => {
  const store = new MemStore({ entitlements: { alice: toStored(e({ source: "stripe" })) } });
  assert.deepEqual(await createCheckoutSession(stripeDeps(store), "alice", { plan: "monthly" }), { alreadyActive: true, source: "stripe" });
});

test("lapsed or on-hold entitlements don't block a purchase in the other store", async () => {
  for (const [active, status] of [[false, "expired"], [false, "on_hold"]] as const) {
    const store = new MemStore({ entitlements: { alice: toStored(e({ active, status })) } });
    let created = false;
    const stripe = { ...noStripe,
      createCustomer: async () => ({ id: "cus_1" }),
      createCheckoutSession: async () => { created = true; return { id: "cs_1", url: "https://checkout.stripe.com/x" }; } };
    const r = await createCheckoutSession({ ...stripeDeps(store), stripe }, "alice", { plan: "monthly" });
    assert.equal(r.alreadyActive, false, status);
    assert.equal(created, true);
  }
});

test("another account's entitlement doesn't block alice", async () => {
  const store = new MemStore({ entitlements: { bob: toStored(e({ source: "stripe" })) } });
  await assert.rejects(verifyPlayPurchase(playDeps(store), "alice", { purchaseToken: "tok", productId: "lockin_pro" }),
    /Play must not be called|Google Play/);
});
