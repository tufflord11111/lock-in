import { test } from "node:test";
import assert from "node:assert/strict";

// Loaded as a deploy would load it (not in the emulator), so the trigger must name production explicitly.
delete process.env.FUNCTIONS_EMULATOR;

test("onSessionStateWritten deploys to asia-southeast1 on the production database instance", async () => {
  const m = await import("../src/index");
  const ep = (m.onSessionStateWritten as unknown as { __endpoint: Record<string, any> }).__endpoint;
  assert.deepEqual(ep.region, ["asia-southeast1"]);
  assert.equal(ep.eventTrigger.eventType, "google.firebase.database.ref.v1.written");
  assert.deepEqual(ep.eventTrigger.eventFilters, { instance: "synchrofocus-ac0f2-default-rtdb" });
  assert.deepEqual(ep.eventTrigger.eventFilterPathPatterns, { ref: "users/{uid}/sessionState" });
  assert.equal(ep.eventTrigger.retry, false);
  assert.equal(ep.maxInstances, 5);
  assert.equal(ep.availableMemoryMb, 256);
  assert.equal(ep.timeoutSeconds, 30);
});

test("verifyPlayPurchase is a callable in asia-southeast1", async () => {
  const m = await import("../src/index");
  const ep = (m.verifyPlayPurchase as unknown as { __endpoint: Record<string, any> }).__endpoint;
  assert.deepEqual(ep.region, ["asia-southeast1"]);
  assert.ok(ep.callableTrigger);
  assert.equal(ep.maxInstances, 10);
});

test("onPlayRtdn listens on the play-rtdn topic in asia-southeast1, with retry", async () => {
  const m = await import("../src/index");
  const ep = (m.onPlayRtdn as unknown as { __endpoint: Record<string, any> }).__endpoint;
  assert.deepEqual(ep.region, ["asia-southeast1"]);
  assert.equal(ep.eventTrigger.eventType, "google.cloud.pubsub.topic.v1.messagePublished");
  assert.equal(ep.eventTrigger.eventFilters.topic, "play-rtdn");
  assert.equal(ep.eventTrigger.retry, true);
});

test("Stripe functions: asia-southeast1, secrets by name only, prices as params", async () => {
  const m = await import("../src/index");
  for (const name of ["createCheckoutSession", "createPortalSession", "stripeWebhook"] as const) {
    const ep = (m[name] as unknown as { __endpoint: Record<string, any> }).__endpoint;
    assert.deepEqual(ep.region, ["asia-southeast1"], name);
    assert.deepEqual(ep.secretEnvironmentVariables.map((s: { key: string }) => s.key).sort(),
      ["STRIPE_SECRET_KEY", "STRIPE_WEBHOOK_SECRET"], name);
  }
  assert.ok((m.createCheckoutSession as any).__endpoint.callableTrigger);
  assert.ok((m.createPortalSession as any).__endpoint.callableTrigger);
  assert.ok((m.stripeWebhook as any).__endpoint.httpsTrigger);
});

test("no Stripe key, webhook secret or live price id is in the source", async () => {
  const fs = await import("node:fs");
  const path = await import("node:path");
  const root = path.join(__dirname, "..", "..");
  const files = ["src/index.ts", "src/billing/stripe.ts", "src/entitlement.ts", "src/billing/play.ts"];
  for (const f of files) {
    const text = fs.readFileSync(path.join(root, f), "utf8");
    assert.equal(/sk_(live|test)_[A-Za-z0-9]{8,}|rk_live_|whsec_[A-Za-z0-9]{8,}|price_1/.test(text), false, f);
  }
});

test("pruneBillingEvents runs weekly in asia-southeast1, Singapore time, one instance, no retries", async () => {
  const m = await import("../src/index");
  const ep = (m.pruneBillingEvents as unknown as { __endpoint: Record<string, any> }).__endpoint;
  assert.deepEqual(ep.region, ["asia-southeast1"]);
  assert.equal(ep.scheduleTrigger.schedule, "every monday 03:00");
  assert.equal(ep.scheduleTrigger.timeZone, "Asia/Singapore");
  assert.equal(ep.scheduleTrigger.retryConfig.retryCount, 0);
  assert.equal(ep.maxInstances, 1);
});

test("every Function deploys on nodejs24 (firebase.json)", async () => {
  const fs = await import("node:fs");
  const path = await import("node:path");
  const cfg = JSON.parse(fs.readFileSync(path.join(__dirname, "..", "..", "..", "firebase.json"), "utf8"));
  assert.equal(cfg.functions[0].runtime, "nodejs24");
});
