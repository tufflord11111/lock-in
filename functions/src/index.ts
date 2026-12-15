/**
 * Lock-In Cloud Functions. Run against the emulators only (`--project demo-lockin`) until a deploy is explicitly
 * OK'd. Pure logic lives in ./entitlement and ./sessionWake; this file only wires it to Firebase.
 */
import { initializeApp, getApps } from "firebase-admin/app";
import { getDatabase, getDatabaseWithUrl, type Reference } from "firebase-admin/database";
import { getMessaging } from "firebase-admin/messaging";
import { onValueWritten } from "firebase-functions/v2/database";
import { onCall, onRequest, HttpsError, type CallableRequest } from "firebase-functions/v2/https";
import { defineSecret, defineString } from "firebase-functions/params";
import { getAuth } from "firebase-admin/auth";
import { onMessagePublished } from "firebase-functions/v2/pubsub";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { logger } from "firebase-functions";
import { wake, type WakeDeps } from "./sessionWake";
import { adminStore, type Store } from "./billing/store";
import { pruneBillingEvents as prune } from "./billing/prune";
import {
  createCheckoutSession as checkout, createPortalSession as portal, handleStripeWebhook, stripeApi, type StripeDeps,
} from "./billing/stripe";
import { googlePlayApi, handleRtdn, RTDN_TOPIC, verifyPlayPurchase as verifyPlay, type PlayApi, type RtdnMessage } from "./billing/play";

function app() {
  return getApps()[0] ?? initializeApp();
}

/**
 * In the emulator there is no real FCM, so messages are recorded under /emulatorOutbox/{uid} instead of sent
 * (clients can't read or write it: it has no rule). A token starting "dead-" fails as unregistered, so the pruning
 * path can be tested end to end.
 */
const EMULATOR = process.env.FUNCTIONS_EMULATOR === "true";

/** `root` is the root of the database instance the event came from (the emulator's default app points elsewhere). */
function deps(uid: string, root: Reference): WakeDeps {
  const db = { ref: (path: string) => root.child(path) };
  return {
    devices: async (u) => (await db.ref(`users/${u}/devices`).get()).val(),
    send: async (messages) => {
      if (EMULATOR) {
        await Promise.all(messages.map((m) => db.ref(`emulatorOutbox/${uid}`).push({ ...m, at: Date.now() })));
        return messages.map((m) =>
          m.token.startsWith("dead-") ? { ok: false, code: "messaging/registration-token-not-registered" } : { ok: true });
      }
      const r = await getMessaging(app()).sendEach(messages);
      return r.responses.map((x) => ({ ok: x.success, code: x.error?.code }));
    },
    forget: async (u, id, token) => {
      await db.ref(`users/${u}/devices/${id}/fcmToken`).transaction((cur) => (cur === token ? null : cur));
    },
    now: () => Date.now(),
  };
}

/** The production database: region asia-southeast1, instance synchrofocus-ac0f2-default-rtdb. */
export const REGION = "asia-southeast1";
export const PROD_INSTANCE = "synchrofocus-ac0f2-default-rtdb";
/**
 * In the emulator the database is the demo project's (`--project demo-lockin` → demo-lockin-default-rtdb), and the
 * emulator treats it as us-central1: a trigger in any other region "will not trigger" there. Deploys always use
 * REGION and PROD_INSTANCE (test/deployConfig.test.ts).
 */
const INSTANCE = EMULATOR ? `${process.env.GCLOUD_PROJECT}-default-rtdb` : PROD_INSTANCE;
const TRIGGER_REGION = EMULATOR ? "us-central1" : REGION;

/**
 * Laptop → phone: wake the user's Android devices when their shared session changes. Same region as the database.
 * Small and capped: a few sessions per user per day, each run is one read and a few FCM sends.
 */
export const onSessionStateWritten = onValueWritten(
  {
    ref: "/users/{uid}/sessionState",
    instance: INSTANCE,
    region: TRIGGER_REGION,
    retry: false,
    memory: "256MiB",
    timeoutSeconds: 30,
    maxInstances: 5,
  },
  async (event) => {
    const uid = event.params.uid;
    const r = await wake(uid, event.data.before.val(), event.data.after.val(), deps(uid, event.data.after.ref.root));
    if (r.sent || r.failed) logger.info("session wake", { sent: r.sent, failed: r.failed, pruned: r.pruned.length });
  },
);

// ── Billing (functions/BILLING.md) ───────────────────────────────────────────────────────────────────────────

/** The production database URL; in the emulator the Admin SDK finds the emulator from the environment. */
export const PROD_DATABASE_URL = "https://synchrofocus-ac0f2-default-rtdb.asia-southeast1.firebasedatabase.app";

function store(): Store {
  return adminStore(EMULATOR ? getDatabase(app()) : getDatabaseWithUrl(PROD_DATABASE_URL, app()));
}

let playApi: Promise<PlayApi> | null = null;
function play(): Promise<PlayApi> {
  return (playApi ??= googlePlayApi());
}

function uidOf(req: CallableRequest): string {
  const uid = req.auth?.uid;
  if (!uid) throw new HttpsError("unauthenticated", "Sign in first.");
  return uid;
}

/** Callables: same region as the database. The app calls them with getFunctions(app, "asia-southeast1"). */
const CALLABLE = { region: REGION, memory: "256MiB" as const, timeoutSeconds: 30, maxInstances: 10 };

/** The app, after a Play purchase and on start-up: {purchaseToken, productId} → entitlement or {alreadyActive}. */
export const verifyPlayPurchase = onCall(CALLABLE, async (req) => {
  const uid = uidOf(req);
  return verifyPlay({ store: store(), play: await play(), now: Date.now }, uid, req.data);
});

/**
 * Play Real-time Developer Notifications, published by Google Play to the play-rtdn topic. Retried by Pub/Sub on
 * a transient failure (handleRtdn throws only for those); duplicates are skipped by message id.
 */
export const onPlayRtdn = onMessagePublished(
  { topic: RTDN_TOPIC, region: REGION, retry: true, memory: "256MiB", timeoutSeconds: 60, maxInstances: 5 },
  async (event) => {
    const m = event.data.message;
    let msg: RtdnMessage | null = null;
    try {
      msg = JSON.parse(Buffer.from(m.data ?? "", "base64").toString("utf8")) as RtdnMessage;
    } catch {
      logger.warn("play rtdn: unparseable message");
      return;
    }
    const outcome = await handleRtdn({ store: store(), play: await play(), now: Date.now }, m.messageId, msg);
    logger.info("play rtdn", { outcome, type: msg?.subscriptionNotification?.notificationType ?? null });
  },
);

// ── Stripe ───────────────────────────────────────────────────────────────────────────────────────────────────
// Names only: the founder sets the values (functions/BILLING.md). TEST-mode keys until launch.
const STRIPE_SECRET_KEY = defineSecret("STRIPE_SECRET_KEY");
const STRIPE_WEBHOOK_SECRET = defineSecret("STRIPE_WEBHOOK_SECRET");
const STRIPE_PRICE_YEARLY = defineString("STRIPE_PRICE_YEARLY");
const STRIPE_PRICE_MONTHLY = defineString("STRIPE_PRICE_MONTHLY");

async function stripeDeps(): Promise<StripeDeps> {
  return {
    store: store(),
    stripe: await stripeApi(STRIPE_SECRET_KEY.value(), STRIPE_WEBHOOK_SECRET.value()),
    prices: { yearly: STRIPE_PRICE_YEARLY.value(), monthly: STRIPE_PRICE_MONTHLY.value() },
    email: async (uid) => (await getAuth(app()).getUser(uid)).email ?? null,
    now: Date.now,
  };
}

const STRIPE_CALLABLE = { ...CALLABLE, secrets: [STRIPE_SECRET_KEY, STRIPE_WEBHOOK_SECRET] };

/** The web Pro page: {plan: "yearly"|"monthly"} → {url} of a Stripe Checkout page, or {alreadyActive, source}. */
export const createCheckoutSession = onCall(STRIPE_CALLABLE, async (req) => {
  const uid = uidOf(req);
  return checkout(await stripeDeps(), uid, req.data);
});

/** Manage or cancel: {} → {url} of the Stripe customer portal. */
export const createPortalSession = onCall(STRIPE_CALLABLE, async (req) => {
  const uid = uidOf(req);
  return portal(await stripeDeps(), uid);
});

/**
 * Stripe → us. Verifies the Stripe-Signature header on the raw body; 400 on a bad one, 500 (Stripe retries) when
 * Stripe can't be reached to re-read the subscription, 200 otherwise.
 */
export const stripeWebhook = onRequest(
  { region: REGION, memory: "256MiB", timeoutSeconds: 30, maxInstances: 5, secrets: [STRIPE_SECRET_KEY, STRIPE_WEBHOOK_SECRET] },
  async (req, res) => {
    if (req.method !== "POST") { res.status(405).send("POST only"); return; }
    const r = await handleStripeWebhook(await stripeDeps(), req.rawBody, req.header("stripe-signature"));
    if (r.body.outcome) logger.info("stripe webhook", { outcome: r.body.outcome });
    else logger.warn("stripe webhook", { status: r.status, error: r.body.error });
    res.status(r.status).json(r.body);
  },
);

// ── Housekeeping ─────────────────────────────────────────────────────────────────────────────────────────────

/**
 * Weekly, Monday 03:00 Singapore: deletes /stripeEvents and /rtdnSeen records older than 60 days
 * (src/billing/prune.ts). One instance; not retried (next week's run picks up anything left).
 */
export const pruneBillingEvents = onSchedule(
  {
    schedule: "every monday 03:00", timeZone: "Asia/Singapore", region: REGION,
    memory: "256MiB", timeoutSeconds: 300, maxInstances: 1, retryCount: 0,
  },
  async () => {
    const r = await prune(store(), Date.now());
    logger.info("prune billing events", r);
  },
);
