/**
 * Stripe billing (web checkout, TEST mode until the founder switches the keys): the createCheckoutSession and
 * createPortalSession callables and the stripeWebhook HTTPS endpoint.
 *
 * The webhook never trusts an event's copy of a subscription: it re-reads the subscription from Stripe, so
 * events arriving late, twice or out of order all converge on Stripe's current state. Events are also
 * de-duplicated by id under /stripeEvents.
 */
import { HttpsError } from "firebase-functions/v2/https";
import { fromStripe, TRIAL_DAYS, type StripePrices, type StripeSubscription } from "../entitlement";
import { applyEntitlement, currentEntitlement } from "./apply";
import { safeKey, type Store } from "./store";

export const SUCCESS_URL = "https://lockinme.com/pro/done";
export const CANCEL_URL = "https://lockinme.com/pro/cancel";
export const PORTAL_RETURN_URL = "https://lockinme.com/pro";

/** The checkout session parameters this code sends (a subset of Stripe.Checkout.SessionCreateParams). */
export interface CheckoutParams {
  mode: "subscription";
  customer: string;
  client_reference_id: string;
  metadata: Record<string, string>;
  line_items: Array<{ price: string; quantity: number }>;
  subscription_data: { metadata: Record<string, string>; trial_period_days?: number };
  success_url: string;
  cancel_url: string;
}

export interface StripeEvent {
  id: string;
  type: string;
  livemode?: boolean;
  data: { object: Record<string, unknown> };
}

/** The Stripe calls this code makes, so tests can replace them. `stripeApi` below is the real one. */
export interface StripeApi {
  createCustomer(p: { email?: string; metadata: Record<string, string> }, idempotencyKey: string): Promise<{ id: string }>;
  createCheckoutSession(p: CheckoutParams): Promise<{ id: string; url: string | null }>;
  createPortalSession(p: { customer: string; return_url: string }): Promise<{ url: string }>;
  retrieveSubscription(id: string): Promise<StripeSubscription>;
  /** Verifies the Stripe-Signature header against the raw body; throws if it doesn't match. */
  constructEvent(rawBody: Buffer, signature: string): StripeEvent;
}

export interface StripeDeps {
  store: Store;
  stripe: StripeApi;
  prices: StripePrices;
  /** The account's email from Firebase Auth, or null. */
  email(uid: string): Promise<string | null>;
  now(): number;
}

function obj(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}
function idOf(v: unknown): string | null {
  if (typeof v === "string" && v) return v;
  const id = obj(v)?.id;
  return typeof id === "string" && id ? id : null;
}

async function customerFor(deps: StripeDeps, uid: string): Promise<string> {
  const existing = await deps.store.get(`billing/${uid}/stripe/customerId`);
  if (typeof existing === "string" && existing) return existing;
  const email = await deps.email(uid);
  const c = await deps.stripe.createCustomer(
    { ...(email ? { email } : {}), metadata: { uid } }, `lockin-customer-${uid}`);
  await deps.store.update({ [`billing/${uid}/stripe/customerId`]: c.id, [`stripeCustomers/${safeKey(c.id)}`]: uid });
  return c.id;
}

function configured(prices: StripePrices) {
  return prices.yearly.startsWith("price_") && prices.monthly.startsWith("price_");
}

/**
 * createCheckoutSession(plan): a Stripe Checkout URL for yearly (7-day trial if never trialed) or monthly, or
 * {alreadyActive: true, source} when the account is already entitled.
 */
export async function createCheckoutSession(deps: StripeDeps, uid: string, data: unknown) {
  const plan = obj(data)?.plan;
  if (plan !== "yearly" && plan !== "monthly") throw new HttpsError("invalid-argument", "plan must be yearly or monthly.");
  if (!configured(deps.prices)) throw new HttpsError("failed-precondition", "Stripe prices aren't configured.");

  // One subscription per account. Already entitled (Play, a Stripe subscription, or legacy): don't sell another.
  // A Stripe subscriber who wants to change or renew uses createPortalSession instead.
  const cur = await currentEntitlement(deps.store, uid);
  if (cur?.active) return { alreadyActive: true as const, source: cur.source };
  const customer = await customerFor(deps, uid);
  const trial = plan === "yearly" && cur?.trialUsed !== true;
  const session = await deps.stripe.createCheckoutSession({
    mode: "subscription",
    customer,
    client_reference_id: uid,
    metadata: { uid, plan },
    line_items: [{ price: deps.prices[plan], quantity: 1 }],
    subscription_data: { metadata: { uid, plan }, ...(trial ? { trial_period_days: TRIAL_DAYS } : {}) },
    success_url: SUCCESS_URL,
    cancel_url: CANCEL_URL,
  });
  if (!session.url) throw new HttpsError("internal", "Stripe returned no checkout URL.");
  return { alreadyActive: false as const, url: session.url, id: session.id, trial };
}

/** createPortalSession(): Stripe's customer portal, to change card, switch plan or cancel. */
export async function createPortalSession(deps: StripeDeps, uid: string) {
  const customer = await deps.store.get(`billing/${uid}/stripe/customerId`);
  if (typeof customer !== "string" || !customer) {
    throw new HttpsError("failed-precondition", "This account has no Stripe subscription.");
  }
  const s = await deps.stripe.createPortalSession({ customer, return_url: PORTAL_RETURN_URL });
  return { url: s.url };
}

export const HANDLED_EVENTS = [
  "checkout.session.completed",
  "customer.subscription.created",
  "customer.subscription.updated",
  "customer.subscription.deleted",
  "invoice.payment_failed",
] as const;

export type WebhookOutcome =
  | "applied" | "stale" | "conflict" | "duplicate" | "ignored" | "unknown-customer" | "uid-mismatch";

export interface WebhookResponse { status: number; body: { received: boolean; outcome?: WebhookOutcome; error?: string } }

/** Which subscription and account an event is about. */
async function target(deps: StripeDeps, ev: StripeEvent): Promise<{ subId: string | null; uid: string | null; customer: string | null }> {
  const o = ev.data.object;
  const byCustomer = async (customer: string | null) => {
    if (!customer) return null;
    const u = await deps.store.get(`stripeCustomers/${safeKey(customer)}`);
    return typeof u === "string" ? u : null;
  };
  const meta = (v: unknown) => {
    const u = obj(obj(v)?.metadata)?.uid;
    return typeof u === "string" && u ? u : null;
  };
  switch (ev.type) {
    case "checkout.session.completed": {
      const customer = idOf(o.customer);
      const ref = typeof o.client_reference_id === "string" && o.client_reference_id ? o.client_reference_id : null;
      return { subId: o.mode === "subscription" ? idOf(o.subscription) : null, uid: ref ?? meta(o), customer };
    }
    case "customer.subscription.created":
    case "customer.subscription.updated":
    case "customer.subscription.deleted": {
      const customer = idOf(o.customer);
      return { subId: idOf(o.id), uid: meta(o) ?? (await byCustomer(customer)), customer };
    }
    case "invoice.payment_failed": {
      // API 2025-03-31 and later: invoice.parent.subscription_details; earlier: invoice.subscription.
      const details = obj(obj(o.parent)?.subscription_details);
      const customer = idOf(o.customer);
      return {
        subId: idOf(details?.subscription) ?? idOf(o.subscription),
        uid: meta(details) ?? (await byCustomer(customer)),
        customer,
      };
    }
    default:
      return { subId: null, uid: null, customer: null };
  }
}

/** POST /stripeWebhook. `rawBody` must be the exact bytes Stripe sent (the signature covers them). */
export async function handleStripeWebhook(
  deps: StripeDeps, rawBody: Buffer | undefined, signature: string | undefined,
): Promise<WebhookResponse> {
  if (!rawBody || !signature) return { status: 400, body: { received: false, error: "missing signature" } };
  let ev: StripeEvent;
  try {
    ev = deps.stripe.constructEvent(rawBody, signature);
  } catch {
    return { status: 400, body: { received: false, error: "bad signature" } };
  }

  const seenPath = `stripeEvents/${safeKey(ev.id)}`;
  if (await deps.store.get(seenPath)) return { status: 200, body: { received: true, outcome: "duplicate" } };
  const done = async (outcome: WebhookOutcome) => {
    await deps.store.update({ [seenPath]: { type: ev.type, at: deps.now(), outcome } });
    return { status: 200, body: { received: true, outcome } };
  };

  if (!(HANDLED_EVENTS as readonly string[]).includes(ev.type)) return done("ignored");
  const t = await target(deps, ev);
  if (!t.subId) return done("ignored");
  if (!t.uid) return done("unknown-customer");

  // Remember the customer for this account (checkout creates it with metadata uid, so this is a backstop).
  if (t.customer) {
    const mapped = await deps.store.get(`stripeCustomers/${safeKey(t.customer)}`);
    if (mapped !== null && mapped !== t.uid) return done("uid-mismatch");
    if (mapped === null) {
      await deps.store.update({
        [`stripeCustomers/${safeKey(t.customer)}`]: t.uid, [`billing/${t.uid}/stripe/customerId`]: t.customer,
      });
    }
  }

  let sub: StripeSubscription;
  try {
    sub = await deps.stripe.retrieveSubscription(t.subId);
  } catch {
    // Not marked seen: Stripe retries the event.
    return { status: 500, body: { received: false, error: "stripe unavailable" } };
  }
  const owner = sub.metadata?.uid;
  if (owner && owner !== t.uid) return done("uid-mismatch");

  const next = fromStripe(sub, deps.prices, deps.now());
  const r = await applyEntitlement(deps.store, t.uid, next, sub.id);
  if (r === "written") await deps.store.update({ [`billing/${t.uid}/stripe/subscriptionId`]: sub.id });
  return done(r === "written" ? "applied" : r);
}

/** The real Stripe client. TEST-mode keys only until the founder switches them (functions/BILLING.md). */
export async function stripeApi(secretKey: string, webhookSecret: string): Promise<StripeApi> {
  const { default: Stripe } = await import("stripe");
  const s = new Stripe(secretKey);
  return {
    createCustomer: async (p, idempotencyKey) => s.customers.create(p, { idempotencyKey }),
    createCheckoutSession: async (p) => {
      const r = await s.checkout.sessions.create(p);
      return { id: r.id, url: r.url };
    },
    createPortalSession: async (p) => s.billingPortal.sessions.create(p),
    retrieveSubscription: async (id) => (await s.subscriptions.retrieve(id)) as unknown as StripeSubscription,
    constructEvent: (raw, sig) => s.webhooks.constructEvent(raw, sig, webhookSecret) as unknown as StripeEvent,
  };
}
