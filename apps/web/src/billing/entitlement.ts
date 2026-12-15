/**
 * Lock-In Pro on the desktop (1.4.0). `/entitlements/$uid` is the only truth: the
 * server writes it (Play or Stripe), the owner reads it, and one active
 * subscription unlocks every device on the account. `/config/paywall/enabled`
 * (public read) switches the paywall on; missing or false means no paywall at
 * all, exactly like 1.3.3.
 *
 * The gate only ever decides whether a NEW session may start. A running session
 * always finishes, and emergency disarm, Bail out, history, sign-out and account
 * deletion never consult it.
 *
 * Pure: no Firebase here, so every case is unit-tested (entitlement.test.ts).
 */

/** What the PC paywall and the free week's reminder quote (Stripe's prices). */
export const PRICE_YEARLY = "S$44.98";
export const PRICE_MONTHLY = "S$7.98";

export type Plan = "yearly" | "monthly" | "legacy";
export type Source = "play" | "stripe" | "legacy";
export type Status = "trial" | "active" | "grace" | "on_hold" | "canceled" | "expired";

/** functions/src/entitlement.ts on billing-server, read defensively. */
export interface Entitlement {
  active: boolean;
  plan: Plan | null;
  source: Source;
  status: Status;
  trialUsed: boolean;
  trialEndsAt: number | null;
  currentPeriodEnd: number | null;
}

const STATUSES: Status[] = ["trial", "active", "grace", "on_hold", "canceled", "expired"];

function num(v: unknown): number | null {
  return typeof v === "number" && Number.isFinite(v) ? v : null;
}

/** Null when there is no record or it isn't usable (which gates like "not entitled"). */
export function parseEntitlement(v: unknown): Entitlement | null {
  if (v === null || typeof v !== "object" || Array.isArray(v)) return null;
  const o = v as Record<string, unknown>;
  if (typeof o.active !== "boolean") return null;
  const source = o.source === "play" || o.source === "stripe" || o.source === "legacy" ? o.source : null;
  if (!source) return null;
  const plan = o.plan === "yearly" || o.plan === "monthly" || o.plan === "legacy" ? o.plan : null;
  const status = STATUSES.includes(o.status as Status) ? (o.status as Status) : o.active ? "active" : "expired";
  return {
    active: o.active,
    plan,
    source,
    status,
    trialUsed: o.trialUsed === true,
    trialEndsAt: num(o.trialEndsAt),
    currentPeriodEnd: num(o.currentPeriodEnd),
  };
}

/** The paywall switch: only a literal true turns it on. */
export function parsePaywallEnabled(v: unknown): boolean {
  return v === true;
}

/** One database read as the UI sees it. `loading` = no answer yet (offline looks like this). */
export type Read<T> = { state: "loading" } | { state: "ok"; value: T } | { state: "error" };

/**
 * What pressing Start does:
 * - open: start as in 1.3.3;
 * - paywall: show the paywall;
 * - checking: we haven't heard from the server and know nothing; refuse, offer retry;
 * - retry: the entitlement read failed; refuse, offer retry.
 */
export type StartGate = "open" | "paywall" | "checking" | "retry";

export interface GateInput {
  paywall: Read<boolean>;
  entitlement: Read<Entitlement | null>;
  /** Last values the server gave this PC for this account, for while it hasn't answered yet. */
  cachedPaywall?: boolean | null;
  cachedEntitlement?: Entitlement | null;
}

export function startGate({ paywall, entitlement, cachedPaywall, cachedEntitlement }: GateInput): StartGate {
  // The switch: anything but a known true is "no paywall". An unreadable switch
  // falls back to what this PC last heard, and to off when it never heard.
  const on = paywall.state === "ok" ? paywall.value : cachedPaywall === true;
  if (!on) return "open";

  if (entitlement.state === "ok") return entitlement.value?.active === true ? "open" : "paywall";
  if (entitlement.state === "error") return "retry";
  // No answer yet (offline, or still connecting): what the server last said.
  if (cachedEntitlement) return cachedEntitlement.active ? "open" : "paywall";
  return "checking";
}

/**
 * Whether the free week has been used, for what the paywall promises. The live
 * read when there is one; while there's no answer yet, what the server last said
 * (the gate shows the offer from the cache while offline). A read that failed
 * never falls back to the cache, like startGate, and with nothing known it counts
 * as used: the screen never promises a free week it doesn't know is there.
 */
export function trialUsedFor(entitlement: Read<Entitlement | null>, cached?: Entitlement | null): boolean {
  if (entitlement.state === "ok") return entitlement.value?.trialUsed === true;
  if (entitlement.state === "error") return true;
  return cached ? cached.trialUsed : true;
}

/** Settings → Subscription wording. */
export function sourceLabel(source: Source): string {
  return source === "play" ? "Google Play" : source === "stripe" ? "Stripe" : "Legacy account (no charge)";
}

export function planLabel(plan: Plan | null): string {
  return plan === "yearly" ? "Yearly" : plan === "monthly" ? "Monthly" : plan === "legacy" ? "Legacy" : "None";
}

export function statusLabel(status: Status): string {
  switch (status) {
    case "trial": return "Free week";
    case "active": return "Active";
    case "grace": return "Payment problem: still unlocked";
    case "on_hold": return "Payment failed: locked";
    case "canceled": return "Won't renew";
    case "expired": return "Expired";
  }
}

/** The date line under the plan, or null when there's nothing to say (legacy). */
export function renewalLine(e: Entitlement, fmt: (ms: number) => string): string | null {
  if (e.status === "trial" && e.trialEndsAt) return `Free week ends ${fmt(e.trialEndsAt)}`;
  if (!e.currentPeriodEnd) return null;
  if (e.status === "canceled") return `Unlocked until ${fmt(e.currentPeriodEnd)}`;
  if (e.status === "expired" || e.status === "on_hold") return `Ended ${fmt(e.currentPeriodEnd)}`;
  return `Renews ${fmt(e.currentPeriodEnd)}`;
}

/** Where "Manage subscription" goes. */
export function manageVia(e: Entitlement | null): "stripe" | "play" | "none" {
  if (!e) return "none";
  return e.source === "stripe" ? "stripe" : e.source === "play" ? "play" : "none";
}

/** createCheckoutSession's answer, read defensively. */
export type CheckoutAnswer = { kind: "url"; url: string } | { kind: "alreadyActive"; source: string } | { kind: "bad" };
export function readCheckoutAnswer(v: unknown): CheckoutAnswer {
  if (v === null || typeof v !== "object") return { kind: "bad" };
  const o = v as Record<string, unknown>;
  if (o.alreadyActive === true) return { kind: "alreadyActive", source: typeof o.source === "string" ? o.source : "" };
  if (typeof o.url === "string" && o.url.startsWith("https://")) return { kind: "url", url: o.url };
  return { kind: "bad" };
}
