/**
 * The entitlement record, `/entitlements/$uid`, and the pure mappers that build it. No Firebase or network here,
 * so it unit-tests without an emulator. Only the Admin SDK writes it (database.rules.json: owner read, no client
 * write). One record per account: a subscription from either store unlocks phone and PC alike.
 *
 * Billing model: hard paywall. Yearly S$44.98 with a 7-day free trial (once per account); monthly S$7.98, no trial.
 * Windows accounts created before the cutoff are grandfathered (scripts/legacyGrandfather.ts).
 */
import { createHash } from "node:crypto";

export type Plan = "yearly" | "monthly" | "legacy";
export type Source = "play" | "stripe" | "legacy";
export type Status = "trial" | "active" | "grace" | "on_hold" | "canceled" | "expired";

/**
 * `/entitlements/$uid`. Times are epoch ms. RTDB drops nulls, so an absent field reads as null.
 * - `active`: the one thing clients gate on.
 * - `status`: why (trial, active, grace = payment failing but still entitled, on_hold = payment failed and not
 *   entitled, canceled = won't renew but entitled until currentPeriodEnd, expired).
 * - `trialUsed`: sticky. Once true it never goes back to false, whichever store set it.
 */
export interface Entitlement {
  active: boolean;
  plan: Plan | null;
  source: Source;
  status: Status;
  trialUsed: boolean;
  trialEndsAt: number | null;
  currentPeriodEnd: number | null;
  updatedAt: number;
}

export const PRODUCT_ID = "lockin_pro";
export const TRIAL_OFFER_ID = "trial-7d";
export const TRIAL_DAYS = 7;

/** sha256 hex. The Play obfuscatedExternalAccountId is sha256Hex(uid); purchase tokens are keyed by sha256Hex(token). */
export function sha256Hex(s: string): string {
  return createHash("sha256").update(s, "utf8").digest("hex");
}

function obj(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}
function num(v: unknown): number | null {
  return typeof v === "number" && Number.isFinite(v) ? v : null;
}

const STATUSES: Status[] = ["trial", "active", "grace", "on_hold", "canceled", "expired"];

/** Reads a stored record defensively (it came from the database). Null when there is none or it's unusable. */
export function parseEntitlement(v: unknown): Entitlement | null {
  const o = obj(v);
  if (!o || typeof o.active !== "boolean") return null;
  const source = o.source === "play" || o.source === "stripe" || o.source === "legacy" ? o.source : null;
  if (!source) return null;
  const plan = o.plan === "yearly" || o.plan === "monthly" || o.plan === "legacy" ? o.plan : null;
  const status = STATUSES.includes(o.status as Status) ? (o.status as Status) : o.active ? "active" : "expired";
  return {
    active: o.active, plan, source, status, trialUsed: o.trialUsed === true,
    trialEndsAt: num(o.trialEndsAt), currentPeriodEnd: num(o.currentPeriodEnd), updatedAt: num(o.updatedAt) ?? 0,
  };
}

/** The record the legacy script writes for grandfathered Windows accounts. Never expires. */
export function legacy(now: number, trialUsed = false): Entitlement {
  return {
    active: true, plan: "legacy", source: "legacy", status: "active", trialUsed,
    trialEndsAt: null, currentPeriodEnd: null, updatedAt: now,
  };
}

/** The parts of a Play `purchases.subscriptionsv2` resource this code reads. */
export interface PlaySubscription {
  subscriptionState?: string;
  acknowledgementState?: string;
  linkedPurchaseToken?: string;
  testPurchase?: object;
  externalAccountIdentifiers?: { obfuscatedExternalAccountId?: string };
  lineItems?: Array<{
    productId?: string;
    expiryTime?: string;
    autoRenewingPlan?: { autoRenewEnabled?: boolean };
    offerDetails?: { basePlanId?: string; offerId?: string };
    offerPhase?: { freeTrial?: object };
  }>;
}

export function playLineItem(sub: PlaySubscription) {
  return (sub.lineItems ?? []).find((li) => li.productId === PRODUCT_ID);
}

function planOf(id: string | undefined): Plan | null {
  return id === "yearly" || id === "monthly" ? id : null;
}

/**
 * Maps a Play subscription to the entitlement.
 * ACTIVE and IN_GRACE_PERIOD are entitled; CANCELED stays entitled until expiry; ON_HOLD and PAUSED are on_hold;
 * everything else (EXPIRED, PENDING, PENDING_PURCHASE_CANCELED, anything new) is expired. A subscription with no
 * lockin_pro line item is never entitled.
 */
export function fromPlay(sub: PlaySubscription, now: number): Entitlement {
  const item = playLineItem(sub);
  const parsed = item?.expiryTime ? Date.parse(item.expiryTime) : NaN;
  const end = Number.isFinite(parsed) ? parsed : null;
  const notExpired = end !== null && end > now;
  const inTrial = !!item?.offerPhase?.freeTrial;
  const trialOffer = inTrial || item?.offerDetails?.offerId === TRIAL_OFFER_ID;

  let status: Status;
  let active: boolean;
  switch (sub.subscriptionState) {
    case "SUBSCRIPTION_STATE_ACTIVE":
      active = notExpired;
      status = !active ? "expired" : inTrial ? "trial" : "active";
      break;
    case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD":
      status = "grace"; // Play keeps the user entitled through grace, past the paid period.
      active = true;
      break;
    case "SUBSCRIPTION_STATE_CANCELED":
      active = notExpired;
      status = active ? "canceled" : "expired";
      break;
    case "SUBSCRIPTION_STATE_ON_HOLD":
    case "SUBSCRIPTION_STATE_PAUSED":
      status = "on_hold";
      active = false;
      break;
    default:
      status = "expired";
      active = false;
  }
  if (!item) { active = false; status = "expired"; }

  return {
    active, plan: planOf(item?.offerDetails?.basePlanId), source: "play", status,
    trialUsed: trialOffer, trialEndsAt: inTrial ? end : null, currentPeriodEnd: end, updatedAt: now,
  };
}

/** The record as stored: nulls dropped (RTDB would drop them anyway; this keeps writes and tests exact). */
export function toStored(e: Entitlement): Record<string, unknown> {
  return Object.fromEntries(Object.entries(e).filter(([, v]) => v !== null));
}

/** The parts of a Stripe Subscription this code reads (current_period_end moved onto items in 2025; both read). */
export interface StripeSubscription {
  id: string;
  status: string;
  customer: string | { id: string };
  cancel_at_period_end?: boolean;
  trial_start?: number | null;
  trial_end?: number | null;
  current_period_end?: number;
  metadata?: Record<string, string>;
  items?: { data?: Array<{ price?: { id?: string }; current_period_end?: number }> };
}

/** The two Stripe price ids (params STRIPE_PRICE_YEARLY, STRIPE_PRICE_MONTHLY). */
export interface StripePrices { yearly: string; monthly: string }

/**
 * Maps a Stripe subscription to the entitlement. trialing → trial; active → active; either with
 * cancel_at_period_end → canceled (still entitled to the period end); past_due → grace (Stripe is retrying the
 * card); unpaid and paused → on_hold; canceled, incomplete, incomplete_expired and anything new → expired.
 * A price this app doesn't sell never entitles.
 */
export function fromStripe(sub: StripeSubscription, prices: StripePrices, now: number): Entitlement {
  const item = sub.items?.data?.[0];
  const priceId = item?.price?.id;
  const plan: Plan | null = priceId && priceId === prices.yearly ? "yearly"
    : priceId && priceId === prices.monthly ? "monthly" : null;
  const endS = item?.current_period_end ?? sub.current_period_end;
  const end = typeof endS === "number" ? endS * 1000 : null;
  const trialEnd = typeof sub.trial_end === "number" ? sub.trial_end * 1000 : null;

  let status: Status;
  let active: boolean;
  switch (sub.status) {
    case "trialing": status = sub.cancel_at_period_end ? "canceled" : "trial"; active = true; break;
    case "active": status = sub.cancel_at_period_end ? "canceled" : "active"; active = true; break;
    case "past_due": status = "grace"; active = true; break;
    case "unpaid": case "paused": status = "on_hold"; active = false; break;
    default: status = "expired"; active = false;
  }
  if (plan === null) { active = false; status = "expired"; }
  return {
    active, plan, source: "stripe", status,
    trialUsed: typeof sub.trial_start === "number" || trialEnd !== null,
    trialEndsAt: sub.status === "trialing" ? trialEnd : null,
    currentPeriodEnd: end, updatedAt: now,
  };
}
