/**
 * Google Play billing: the verifyPlayPurchase callable and the play-rtdn Pub/Sub handler.
 *
 * Product lockin_pro, base plans yearly and monthly, offer trial-7d on yearly. The app sets
 * BillingFlowParams.setObfuscatedAccountId(sha256Hex(uid)) when it launches the purchase, so the account
 * a purchase belongs to is never sent to Google in the clear, and a token can't be redeemed by another account.
 *
 * Every handler re-reads the subscription from purchases.subscriptionsv2.get: a notification or a client only
 * says "look at this token", never what state it's in.
 */
import { HttpsError } from "firebase-functions/v2/https";
import {
  fromPlay, parseEntitlement, playLineItem, PRODUCT_ID, sha256Hex, toStored,
  type Entitlement, type PlaySubscription, type Source,
} from "../entitlement";
import { applyEntitlement, currentEntitlement } from "./apply";
import { safeKey, type Store } from "./store";

/** The Play app (apps/android/app/build.gradle.kts applicationId). */
export const PACKAGE_NAME = "com.lockin.android";
export const RTDN_TOPIC = "play-rtdn";

/** A Play API failure, with the HTTP status when there was one. */
export class PlayApiError extends Error {
  constructor(message: string, readonly status: number | null) { super(message); }
  /** 4xx (bad, unknown or long-expired token): retrying won't help. */
  get permanent() { return this.status !== null && this.status >= 400 && this.status < 500 && this.status !== 429; }
}

export interface PlayApi {
  get(token: string): Promise<PlaySubscription>;
  acknowledge(token: string): Promise<void>;
}

export interface PlayDeps { store: Store; play: PlayApi; now(): number }

/** Sent back to the app. `alreadyActive` means: don't sell, the other store already entitles this account. */
export type VerifyResult =
  | { alreadyActive: true; source: Source }
  | { alreadyActive: false; entitlement: Record<string, unknown> };

function str(v: unknown, max: number): string | null {
  return typeof v === "string" && v.length > 0 && v.length <= max ? v : null;
}

/**
 * Binds the token to uid, unless it's already bound to someone else. Returns false on a clash.
 * `purchaseTokens/$hash = {uid, productId}`; the raw token is never stored.
 */
async function bind(store: Store, hash: string, uid: string): Promise<boolean> {
  const r = await store.transaction(`purchaseTokens/${hash}`, (cur) => {
    const c = cur as { uid?: unknown } | null;
    if (c === null || c === undefined) return { uid, productId: PRODUCT_ID };
    return c.uid === uid ? c : undefined;
  });
  return r.committed && (r.value as { uid?: unknown } | null)?.uid === uid;
}

async function boundUid(store: Store, hash: string): Promise<string | null> {
  const v = await store.get(`purchaseTokens/${hash}`);
  const u = (v as { uid?: unknown } | null)?.uid;
  return typeof u === "string" ? u : null;
}

async function fetchSub(play: PlayApi, token: string): Promise<PlaySubscription> {
  try {
    return await play.get(token);
  } catch (e) {
    if (e instanceof PlayApiError && e.permanent) throw new HttpsError("invalid-argument", "Unknown purchase token.");
    throw new HttpsError("unavailable", "Google Play couldn't be reached. Try again.");
  }
}

function needsAck(sub: PlaySubscription, e: Entitlement) {
  return sub.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING" && e.active;
}

/**
 * verifyPlayPurchase(purchaseToken, productId), called by the app after every purchase and on start-up for any
 * purchase queryPurchasesAsync returns.
 */
export async function verifyPlayPurchase(deps: PlayDeps, uid: string, data: unknown): Promise<VerifyResult> {
  const d = (data ?? {}) as Record<string, unknown>;
  const token = str(d.purchaseToken, 4096);
  if (!token) throw new HttpsError("invalid-argument", "purchaseToken is required.");
  if (d.productId !== PRODUCT_ID) throw new HttpsError("invalid-argument", `productId must be ${PRODUCT_ID}.`);
  const hash = sha256Hex(token);

  // Already entitled by Stripe or legacy: don't take this purchase. It stays unacknowledged, so Play refunds it
  // automatically after 3 days, and the token isn't bound, so its notifications are ignored.
  const cur = await currentEntitlement(deps.store, uid);
  if (cur?.active && cur.source !== "play") return { alreadyActive: true, source: cur.source };

  const sub = await fetchSub(deps.play, token);
  if (!playLineItem(sub)) throw new HttpsError("invalid-argument", "Not a Lock-In Pro subscription.");
  if (sub.externalAccountIdentifiers?.obfuscatedExternalAccountId !== sha256Hex(uid)) {
    throw new HttpsError("permission-denied", "This purchase belongs to another account.");
  }
  if (sub.linkedPurchaseToken) {
    const prev = await boundUid(deps.store, sha256Hex(sub.linkedPurchaseToken));
    if (prev !== null && prev !== uid) throw new HttpsError("permission-denied", "This purchase belongs to another account.");
  }
  if (!(await bind(deps.store, hash, uid))) {
    throw new HttpsError("permission-denied", "This purchase belongs to another account.");
  }

  const next = fromPlay(sub, deps.now());
  await applyEntitlement(deps.store, uid, next, hash);
  await deps.store.update({ [`billing/${uid}/play`]: sub.testPurchase ? { tokenHash: hash, test: true } : { tokenHash: hash } });
  if (needsAck(sub, next)) {
    try {
      await deps.play.acknowledge(token);
    } catch {
      // The entitlement is written; the app calls again on its next start and the ack is retried then.
      throw new HttpsError("unavailable", "Couldn't confirm the purchase with Google Play. Try again.");
    }
  }
  const stored = parseEntitlement(await deps.store.get(`entitlements/${uid}`));
  return { alreadyActive: false, entitlement: stored ? toStored(stored) : {} };
}

/** RTDN subscription notification types (developer.android.com/google/play/billing/rtdn-reference). */
export const RTDN_TYPES: Record<number, string> = {
  1: "RECOVERED", 2: "RENEWED", 3: "CANCELED", 4: "PURCHASED", 5: "ON_HOLD", 6: "IN_GRACE_PERIOD",
  7: "RESTARTED", 8: "PRICE_CHANGE_CONFIRMED", 9: "DEFERRED", 10: "PAUSED", 11: "PAUSE_SCHEDULE_CHANGED",
  12: "REVOKED", 13: "EXPIRED", 17: "ITEMS_CHANGED", 18: "CANCELLATION_SCHEDULED", 19: "PRICE_CHANGE_UPDATED",
  20: "PENDING_PURCHASE_CANCELED", 22: "PRICE_STEP_UP_CONSENT_UPDATED",
};
const REVOKED = 12;

export interface RtdnMessage {
  version?: string;
  packageName?: string;
  eventTimeMillis?: string;
  subscriptionNotification?: { version?: string; notificationType?: number; purchaseToken?: string; subscriptionId?: string };
  voidedPurchaseNotification?: { purchaseToken?: string; orderId?: string; productType?: number; refundType?: number };
  oneTimeProductNotification?: object;
  testNotification?: object;
}

export type RtdnOutcome =
  | "applied" | "stale" | "conflict" | "duplicate" | "test" | "wrong-package" | "not-subscription"
  | "unknown-token" | "gone";

function revoked(cur: Entitlement | null, now: number): Entitlement {
  return {
    active: false, plan: cur?.plan ?? null, source: "play", status: "expired", trialUsed: cur?.trialUsed ?? false,
    trialEndsAt: null, currentPeriodEnd: now, updatedAt: now,
  };
}

/**
 * The play-rtdn handler. Re-reads the subscription for every notification type and rewrites the entitlement;
 * REVOKED and voided purchases end it immediately. Duplicates (Pub/Sub is at-least-once) are skipped by
 * message id. Throws only for transient failures, so Pub/Sub retries them.
 */
export async function handleRtdn(deps: PlayDeps, messageId: string, msg: RtdnMessage | null): Promise<RtdnOutcome> {
  const seenPath = `rtdnSeen/${safeKey(messageId)}`;
  if (!msg || msg.packageName !== PACKAGE_NAME) return "wrong-package";
  if (msg.testNotification) return "test";
  if (await deps.store.get(seenPath)) return "duplicate";
  const done = async (outcome: RtdnOutcome, type: string) => {
    await deps.store.update({ [seenPath]: { at: deps.now(), type, outcome } });
    return outcome;
  };

  const voided = msg.voidedPurchaseNotification;
  const sn = msg.subscriptionNotification;
  if (voided) {
    if (voided.productType !== undefined && voided.productType !== 1) return done("not-subscription", "VOIDED");
    const token = voided.purchaseToken;
    const uid = token ? await boundUid(deps.store, sha256Hex(token)) : null;
    if (!token || !uid) return done("unknown-token", "VOIDED");
    const cur = await currentEntitlement(deps.store, uid);
    return done(await applyEntitlement(deps.store, uid, revoked(cur, deps.now()), sha256Hex(token)) === "written"
      ? "applied" : "stale", "VOIDED");
  }
  if (!sn?.purchaseToken) return done("not-subscription", "OTHER");
  if (sn.subscriptionId !== undefined && sn.subscriptionId !== PRODUCT_ID) return done("not-subscription", "OTHER");
  const token = sn.purchaseToken;
  const type = RTDN_TYPES[sn.notificationType ?? -1] ?? `TYPE_${sn.notificationType}`;
  const hash = sha256Hex(token);

  let sub: PlaySubscription;
  try {
    sub = await deps.play.get(token);
  } catch (e) {
    if (e instanceof PlayApiError && e.permanent) return done("gone", type);
    throw e;
  }

  let uid = await boundUid(deps.store, hash);
  if (!uid && sub.linkedPurchaseToken) {
    // A re-subscribe or plan change: a new token whose predecessor is bound. Same account only.
    const prev = await boundUid(deps.store, sha256Hex(sub.linkedPurchaseToken));
    if (prev && sub.externalAccountIdentifiers?.obfuscatedExternalAccountId === sha256Hex(prev)
      && await bind(deps.store, hash, prev)) uid = prev;
  }
  // Unbound: the app hasn't verified it yet (it does on its next start). Nothing to attach it to.
  if (!uid) return done("unknown-token", type);

  const now = deps.now();
  const next = sn.notificationType === REVOKED
    ? revoked(await currentEntitlement(deps.store, uid), now) : fromPlay(sub, now);
  const r = await applyEntitlement(deps.store, uid, next, hash);
  if (r === "written") {
    await deps.store.update({ [`billing/${uid}/play`]: sub.testPurchase ? { tokenHash: hash, test: true } : { tokenHash: hash } });
    if (needsAck(sub, next)) await deps.play.acknowledge(token);
  }
  return done(r === "written" ? "applied" : r, type);
}

/** The real API, with the Function's default credentials (its runtime service account, invited in Play Console). */
export async function googlePlayApi(): Promise<PlayApi> {
  const { androidpublisher } = await import("@googleapis/androidpublisher");
  const { GoogleAuth } = await import("google-auth-library");
  const auth = new GoogleAuth({ scopes: ["https://www.googleapis.com/auth/androidpublisher"] });
  const api = androidpublisher({ version: "v3", auth });
  const wrap = async <T>(f: () => Promise<T>): Promise<T> => {
    try {
      return await f();
    } catch (e) {
      const x = e as { status?: number; code?: number | string; response?: { status?: number }; message?: string };
      const status = x.response?.status ?? x.status ?? (typeof x.code === "number" ? x.code : null);
      throw new PlayApiError(x.message ?? "Play API error", status ?? null);
    }
  };
  return {
    get: (token) => wrap(async () =>
      (await api.purchases.subscriptionsv2.get({ packageName: PACKAGE_NAME, token })).data as PlaySubscription),
    acknowledge: (token) => wrap(async () => {
      await api.purchases.subscriptions.acknowledge({
        packageName: PACKAGE_NAME, subscriptionId: PRODUCT_ID, token, requestBody: {},
      });
    }),
  };
}
