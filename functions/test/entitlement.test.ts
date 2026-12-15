import { test } from "node:test";
import assert from "node:assert/strict";
import {
  fromPlay, legacy, parseEntitlement, sha256Hex, toStored, type Entitlement, type PlaySubscription,
} from "../src/entitlement";

const NOW = Date.parse("2026-12-02T12:00:00Z");
const DAY = 24 * 60 * 60 * 1000;
const iso = (ms: number) => new Date(ms).toISOString();
type LineItem = NonNullable<PlaySubscription["lineItems"]>[number];

function sub(state: string, expiry: number, extra: Partial<LineItem> = {}): PlaySubscription {
  return {
    subscriptionState: state,
    lineItems: [{
      productId: "lockin_pro", expiryTime: iso(expiry),
      autoRenewingPlan: { autoRenewEnabled: true }, offerDetails: { basePlanId: "yearly" }, ...extra,
    }],
  };
}

const KEYS = ["active", "currentPeriodEnd", "plan", "source", "status", "trialEndsAt", "trialUsed", "updatedAt"];

test("the record has exactly the schema's fields", () => {
  assert.deepEqual(Object.keys(fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + DAY), NOW)).sort(), KEYS);
  assert.deepEqual(Object.keys(legacy(NOW)).sort(), KEYS);
});

test("active yearly is entitled", () => {
  const e = fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + 300 * DAY), NOW);
  assert.deepEqual(e, {
    active: true, plan: "yearly", source: "play", status: "active", trialUsed: false,
    trialEndsAt: null, currentPeriodEnd: NOW + 300 * DAY, updatedAt: NOW,
  });
});

test("a free-trial phase is status trial, with trialEndsAt and trialUsed", () => {
  const e = fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + 5 * DAY,
    { offerDetails: { basePlanId: "yearly", offerId: "trial-7d" }, offerPhase: { freeTrial: {} } }), NOW);
  assert.equal(e.status, "trial");
  assert.equal(e.active, true);
  assert.equal(e.trialUsed, true);
  assert.equal(e.trialEndsAt, NOW + 5 * DAY);
});

test("after the trial converts, the trial offer still marks trialUsed but status is active", () => {
  const e = fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + 300 * DAY,
    { offerDetails: { basePlanId: "yearly", offerId: "trial-7d" } }), NOW);
  assert.equal(e.status, "active");
  assert.equal(e.trialUsed, true);
  assert.equal(e.trialEndsAt, null);
});

test("grace period stays entitled, even past the paid period", () => {
  const e = fromPlay(sub("SUBSCRIPTION_STATE_IN_GRACE_PERIOD", NOW - DAY), NOW);
  assert.equal(e.active, true);
  assert.equal(e.status, "grace");
});

test("canceled is entitled until expiry, then not", () => {
  const before = fromPlay(sub("SUBSCRIPTION_STATE_CANCELED", NOW + DAY), NOW);
  assert.equal(before.active, true);
  assert.equal(before.status, "canceled");
  const after = fromPlay(sub("SUBSCRIPTION_STATE_CANCELED", NOW - 1), NOW);
  assert.equal(after.active, false);
  assert.equal(after.status, "expired");
});

test("hold, pause, expired, pending and unknown states are not entitled", () => {
  const cases: Array<[string, string]> = [
    ["SUBSCRIPTION_STATE_ON_HOLD", "on_hold"],
    ["SUBSCRIPTION_STATE_PAUSED", "on_hold"],
    ["SUBSCRIPTION_STATE_EXPIRED", "expired"],
    ["SUBSCRIPTION_STATE_PENDING", "expired"],
    ["SUBSCRIPTION_STATE_PENDING_PURCHASE_CANCELED", "expired"],
    ["SOMETHING_NEW", "expired"],
  ];
  for (const [s, want] of cases) {
    const e = fromPlay(sub(s, NOW + 30 * DAY), NOW);
    assert.equal(e.active, false, s);
    assert.equal(e.status, want, s);
  }
});

test("ACTIVE with a past expiry is not entitled", () => {
  const e = fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW - 1), NOW);
  assert.equal(e.active, false);
  assert.equal(e.status, "expired");
});

test("missing line items, another product, or a bad expiry never entitle", () => {
  assert.equal(fromPlay({ subscriptionState: "SUBSCRIPTION_STATE_ACTIVE" }, NOW).active, false);
  assert.equal(fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + DAY, { productId: "other" }), NOW).active, false);
  const bad = fromPlay({
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    lineItems: [{ productId: "lockin_pro", expiryTime: "not a date" }],
  }, NOW);
  assert.equal(bad.active, false);
  assert.equal(bad.currentPeriodEnd, null);
});

test("monthly and unknown base plans", () => {
  assert.equal(fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + DAY, { offerDetails: { basePlanId: "monthly" } }), NOW).plan, "monthly");
  assert.equal(fromPlay(sub("SUBSCRIPTION_STATE_ACTIVE", NOW + DAY, { offerDetails: { basePlanId: "weekly" } }), NOW).plan, null);
});

test("legacy: active forever, plan and source legacy", () => {
  assert.deepEqual(legacy(NOW), {
    active: true, plan: "legacy", source: "legacy", status: "active", trialUsed: false,
    trialEndsAt: null, currentPeriodEnd: null, updatedAt: NOW,
  });
  assert.equal(legacy(NOW, true).trialUsed, true);
});

test("toStored drops nulls; parseEntitlement reads it back", () => {
  const e: Entitlement = legacy(NOW);
  const stored = toStored(e);
  assert.equal("trialEndsAt" in stored, false);
  assert.deepEqual(parseEntitlement(stored), e);
});

test("parseEntitlement rejects junk and unknown sources", () => {
  assert.equal(parseEntitlement(null), null);
  assert.equal(parseEntitlement("x"), null);
  assert.equal(parseEntitlement({ active: "yes", source: "play" }), null);
  assert.equal(parseEntitlement({ active: true, source: "gift" }), null);
  assert.equal(parseEntitlement({ active: true, source: "play", status: "weird" })!.status, "active");
});

test("sha256Hex is stable lowercase hex", () => {
  assert.equal(sha256Hex("abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
});
