import { test } from "node:test";
import assert from "node:assert/strict";
import { pruneBillingEvents, RETENTION_MS } from "../src/billing/prune";
import { handleRtdn, PACKAGE_NAME, type PlayApi } from "../src/billing/play";
import { handleStripeWebhook, type StripeApi } from "../src/billing/stripe";
import { MemStore } from "./memStore";

const NOW = Date.parse("2026-12-09T03:00:00+08:00");
const DAY = 24 * 60 * 60 * 1000;

test("deletes records older than 60 days in both nodes, keeps newer ones and everything else", async () => {
  const s = new MemStore({
    stripeEvents: {
      evt_old: { type: "checkout.session.completed", at: NOW - 61 * DAY, outcome: "applied" },
      evt_new: { type: "invoice.payment_failed", at: NOW - 59 * DAY, outcome: "applied" },
    },
    rtdnSeen: {
      "111": { at: NOW - 400 * DAY, type: "RENEWED", outcome: "applied" },
      "222": { at: NOW - DAY, type: "CANCELED", outcome: "applied" },
    },
    entitlements: { alice: { active: true, source: "play", updatedAt: NOW - 500 * DAY } },
    purchaseTokens: { h: { uid: "alice", productId: "lockin_pro" } },
    billing: { alice: { owner: { source: "play", key: "h", sig: "x" } } },
  });
  const r = await pruneBillingEvents(s, NOW);
  assert.deepEqual(r.deleted, { stripeEvents: 1, rtdnSeen: 1 });
  assert.deepEqual(r.kept, { stripeEvents: 1, rtdnSeen: 1 });
  assert.deepEqual(Object.keys(s.read("stripeEvents") as object), ["evt_new"]);
  assert.deepEqual(Object.keys(s.read("rtdnSeen") as object), ["222"]);
  assert.notEqual(s.read("entitlements/alice"), null, "never touches entitlements");
  assert.notEqual(s.read("purchaseTokens/h"), null, "never touches token bindings");
  assert.notEqual(s.read("billing/alice/owner"), null);
});

test("the boundary: exactly 60 days old is kept, a millisecond older is deleted", async () => {
  const s = new MemStore({ stripeEvents: { edge: { at: NOW - RETENTION_MS }, over: { at: NOW - RETENTION_MS - 1 } } });
  await pruneBillingEvents(s, NOW);
  assert.deepEqual(Object.keys(s.read("stripeEvents") as object), ["edge"]);
});

test("a record with no usable timestamp is stamped now, not deleted; it goes 60 days later", async () => {
  const s = new MemStore({
    rtdnSeen: { "1": true, "2": { outcome: "applied" }, "3": { at: "yesterday" } },
    stripeEvents: { evt_x: "seen" },
  });
  const r = await pruneBillingEvents(s, NOW);
  assert.deepEqual(r.stamped, { stripeEvents: 1, rtdnSeen: 3 });
  assert.deepEqual(s.read("rtdnSeen/2"), { outcome: "applied", at: NOW });
  assert.deepEqual(s.read("rtdnSeen/1"), { value: true, at: NOW });
  assert.deepEqual(s.read("stripeEvents/evt_x"), { value: "seen", at: NOW });
  assert.equal(s.read("rtdnSeen/3/at"), NOW);

  const again = await pruneBillingEvents(s, NOW + 59 * DAY);
  assert.equal(again.deleted.rtdnSeen + again.deleted.stripeEvents, 0);
  const later = await pruneBillingEvents(s, NOW + 61 * DAY);
  assert.deepEqual(later.deleted, { stripeEvents: 1, rtdnSeen: 3 });
  assert.equal(s.read("rtdnSeen"), null);
});

test("pages through many records (page size 7) and deletes every old one", async () => {
  const stripeEvents: Record<string, unknown> = {};
  const rtdnSeen: Record<string, unknown> = {};
  for (let i = 0; i < 53; i++) {
    stripeEvents[`evt_${String(i).padStart(3, "0")}`] = { at: i % 2 ? NOW - 90 * DAY : NOW - DAY };
    rtdnSeen[String(1_000_000 + i)] = { at: i % 3 ? NOW - 90 * DAY : NOW };
  }
  const s = new MemStore({ stripeEvents, rtdnSeen });
  const r = await pruneBillingEvents(s, NOW, 7);
  assert.deepEqual(r.deleted, { stripeEvents: 26, rtdnSeen: 35 });
  assert.deepEqual(r.kept, { stripeEvents: 27, rtdnSeen: 18 });
  for (const v of Object.values(s.read("stripeEvents") as object)) assert.equal((v as { at: number }).at, NOW - DAY);
});

test("empty nodes are fine", async () => {
  const r = await pruneBillingEvents(new MemStore(), NOW);
  assert.deepEqual(r.deleted, { stripeEvents: 0, rtdnSeen: 0 });
});

test("records written by the handlers carry `at`, so they're prunable", async () => {
  const s = new MemStore();
  const play: PlayApi = { get: async () => ({}), acknowledge: async () => {} };
  await handleRtdn({ store: s, play, now: () => NOW }, "42", {
    packageName: PACKAGE_NAME, subscriptionNotification: { notificationType: 2, purchaseToken: "t", subscriptionId: "lockin_pro" } });
  const stripe = { constructEvent: () => ({ id: "evt_1", type: "invoice.paid", data: { object: {} } }) } as unknown as StripeApi;
  await handleStripeWebhook({ store: s, stripe, prices: { yearly: "", monthly: "" }, email: async () => null, now: () => NOW },
    Buffer.from("{}"), "sig");
  assert.equal(s.read("rtdnSeen/42/at"), NOW);
  assert.equal(s.read("stripeEvents/evt_1/at"), NOW);
  const r = await pruneBillingEvents(s, NOW + 61 * DAY);
  assert.deepEqual(r.deleted, { stripeEvents: 1, rtdnSeen: 1 });
});
