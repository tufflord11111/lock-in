import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  manageVia, parseEntitlement, parsePaywallEnabled, planLabel, readCheckoutAnswer, renewalLine, sourceLabel, startGate,
  statusLabel, trialUsedFor,
  type Entitlement, type Read,
} from "./entitlement";

const DAY = 24 * 60 * 60 * 1000;
const now = Date.UTC(2027, 0, 10);
const ok = <T,>(value: T): Read<T> => ({ state: "ok", value });
const loading = { state: "loading" } as const;
const error = { state: "error" } as const;
const ON = ok(true);

const ent = (raw: Record<string, unknown>) => parseEntitlement(raw)!;
const entitled = ent({ active: true, plan: "yearly", source: "stripe", status: "active", trialUsed: true, currentPeriodEnd: now + 300 * DAY });
const trial = ent({ active: true, plan: "yearly", source: "play", status: "trial", trialUsed: true, trialEndsAt: now + 5 * DAY });
const expired = ent({ active: false, plan: "monthly", source: "stripe", status: "expired", trialUsed: true, currentPeriodEnd: now - DAY });
const legacy = ent({ active: true, plan: "legacy", source: "legacy", status: "active", trialUsed: false });
const onHold = ent({ active: false, plan: "yearly", source: "play", status: "on_hold", trialUsed: true });
const grace = ent({ active: true, plan: "monthly", source: "stripe", status: "grace", trialUsed: true });

describe("the start gate, paywall on", () => {
  it("entitled: starts", () => expect(startGate({ paywall: ON, entitlement: ok(entitled) })).toBe("open"));
  it("trial: starts", () => expect(startGate({ paywall: ON, entitlement: ok(trial) })).toBe("open"));
  it("legacy: starts", () => expect(startGate({ paywall: ON, entitlement: ok(legacy) })).toBe("open"));
  it("grace (payment failing, still entitled): starts", () =>
    expect(startGate({ paywall: ON, entitlement: ok(grace) })).toBe("open"));
  it("expired: paywall", () => expect(startGate({ paywall: ON, entitlement: ok(expired) })).toBe("paywall"));
  it("on hold: paywall", () => expect(startGate({ paywall: ON, entitlement: ok(onHold) })).toBe("paywall"));
  it("never subscribed (no record): paywall", () =>
    expect(startGate({ paywall: ON, entitlement: ok<Entitlement | null>(null) })).toBe("paywall"));
  it("read failure: refuses new sessions with a retry, even when this PC once saw it active", () => {
    expect(startGate({ paywall: ON, entitlement: error })).toBe("retry");
    expect(startGate({ paywall: ON, entitlement: error, cachedEntitlement: entitled })).toBe("retry");
  });
  it("no answer yet: goes by what the server last said, else checking", () => {
    expect(startGate({ paywall: ON, entitlement: loading, cachedEntitlement: entitled })).toBe("open");
    expect(startGate({ paywall: ON, entitlement: loading, cachedEntitlement: expired })).toBe("paywall");
    expect(startGate({ paywall: ON, entitlement: loading })).toBe("checking");
  });
  it("the server's answer wins over the cache", () => {
    expect(startGate({ paywall: ON, entitlement: ok(expired), cachedEntitlement: entitled })).toBe("paywall");
    expect(startGate({ paywall: ON, entitlement: ok(entitled), cachedEntitlement: expired })).toBe("open");
  });
});

describe("the start gate, paywall off (behaves like 1.3.3)", () => {
  const every: Read<Entitlement | null>[] = [ok(entitled), ok(expired), ok(null), error, loading];
  it("switch false: always starts, whatever the entitlement", () => {
    for (const e of every) expect(startGate({ paywall: ok(false), entitlement: e })).toBe("open");
  });
  it("switch missing (null) or not a boolean: off", () => {
    expect(parsePaywallEnabled(null)).toBe(false);
    expect(parsePaywallEnabled("true")).toBe(false);
    expect(parsePaywallEnabled(1)).toBe(false);
    expect(parsePaywallEnabled(true)).toBe(true);
    for (const e of every) expect(startGate({ paywall: ok(parsePaywallEnabled(null)), entitlement: e })).toBe("open");
  });
  it("switch unreadable and never seen: off", () => {
    for (const e of every) {
      expect(startGate({ paywall: error, entitlement: e })).toBe("open");
      expect(startGate({ paywall: loading, entitlement: e })).toBe("open");
    }
  });
  it("switch unreadable but last seen on: stays on", () => {
    expect(startGate({ paywall: loading, cachedPaywall: true, entitlement: ok(expired) })).toBe("paywall");
    expect(startGate({ paywall: error, cachedPaywall: true, entitlement: ok(entitled) })).toBe("open");
  });
  it("the server's false beats a cached true", () =>
    expect(startGate({ paywall: ok(false), cachedPaywall: true, entitlement: ok(expired) })).toBe("open"));
});

describe("whether the free week is used (what the paywall may promise)", () => {
  const fresh = ent({ active: false, source: "stripe", status: "expired", trialUsed: false });
  it("the live read decides when there is one", () => {
    expect(trialUsedFor(ok(expired))).toBe(true);
    expect(trialUsedFor(ok(fresh), expired)).toBe(false);
    expect(trialUsedFor(ok(null), expired)).toBe(false);
  });
  it("no live answer: what the server last said", () => {
    expect(trialUsedFor(loading, expired)).toBe(true);
    expect(trialUsedFor(error, expired)).toBe(true);
    expect(trialUsedFor(loading, fresh)).toBe(false);
  });
  it("a failed read never falls back to a cache that says unused", () => {
    expect(trialUsedFor(error, fresh)).toBe(true);
  });
  it("nothing known: counted as used, so no free week is promised", () => {
    expect(trialUsedFor(loading)).toBe(true);
    expect(trialUsedFor(error, null)).toBe(true);
  });
});

describe("reading /entitlements/$uid", () => {
  it("rejects records without active or a known source", () => {
    expect(parseEntitlement(null)).toBeNull();
    expect(parseEntitlement({ source: "stripe" })).toBeNull();
    expect(parseEntitlement({ active: true, source: "paypal" })).toBeNull();
    expect(parseEntitlement([true])).toBeNull();
  });
  it("fills an unknown status from active", () => {
    expect(parseEntitlement({ active: true, source: "play", status: "weird" })!.status).toBe("active");
    expect(parseEntitlement({ active: false, source: "play" })!.status).toBe("expired");
  });
  it("a client-looking extra field changes nothing: active is the only gate", () => {
    const e = parseEntitlement({ active: false, source: "stripe", status: "active", pro: true });
    expect(startGate({ paywall: ON, entitlement: ok(e) })).toBe("paywall");
  });
});

describe("Settings → Subscription wording", () => {
  const fmt = (ms: number) => new Date(ms).toISOString().slice(0, 10);
  it("trial shows its end, active its renewal, canceled until when, legacy nothing", () => {
    expect(renewalLine(trial, fmt)).toBe(`Free week ends ${fmt(now + 5 * DAY)}`);
    expect(renewalLine(entitled, fmt)).toBe(`Renews ${fmt(now + 300 * DAY)}`);
    expect(renewalLine({ ...entitled, status: "canceled" }, fmt)).toBe(`Unlocked until ${fmt(now + 300 * DAY)}`);
    expect(renewalLine(legacy, fmt)).toBeNull();
  });
  it("manage goes to Stripe's portal or explains Google Play", () => {
    expect(manageVia(entitled)).toBe("stripe");
    expect(manageVia(trial)).toBe("play");
    expect(manageVia(legacy)).toBe("none");
    expect(manageVia(null)).toBe("none");
  });
});

// Branches the tests above didn't reach (overnight coverage pass, 10 Dec).
describe("the remaining branches", () => {
  const fmt = (ms: number) => new Date(ms).toISOString().slice(0, 10);
  it("expired and on hold say when it ended; no date known says nothing", () => {
    expect(renewalLine(expired, fmt)).toBe(`Ended ${fmt(now - DAY)}`);
    expect(renewalLine({ ...onHold, currentPeriodEnd: now }, fmt)).toBe(`Ended ${fmt(now)}`);
    expect(renewalLine(onHold, fmt)).toBeNull();
    expect(renewalLine({ ...trial, trialEndsAt: null }, fmt)).toBeNull();
    expect(renewalLine({ ...trial, trialEndsAt: null, currentPeriodEnd: now }, fmt)).toBe(`Renews ${fmt(now)}`);
  });
  it("every status, plan and source has words", () => {
    expect(["trial", "active", "grace", "on_hold", "canceled", "expired"].map((s) => statusLabel(s as Entitlement["status"]))).toEqual([
      "Free week", "Active", "Payment problem: still unlocked", "Payment failed: locked", "Won't renew", "Expired",
    ]);
    expect([planLabel("yearly"), planLabel("monthly"), planLabel("legacy"), planLabel(null)]).toEqual(["Yearly", "Monthly", "Legacy", "None"]);
    expect([sourceLabel("play"), sourceLabel("stripe"), sourceLabel("legacy")]).toEqual(["Google Play", "Stripe", "Legacy account (no charge)"]);
  });
  it("numbers that aren't finite are dropped, unknown plans read as none", () => {
    const e = parseEntitlement({ active: true, source: "stripe", plan: "lifetime", trialEndsAt: Number.NaN, currentPeriodEnd: "soon" })!;
    expect(e.plan).toBeNull();
    expect(e.trialEndsAt).toBeNull();
    expect(e.currentPeriodEnd).toBeNull();
    expect(e.trialUsed).toBe(false);
  });
  it("only a literal true switches the paywall on", () => {
    expect([true, "true", 1, null, undefined, {}].map(parsePaywallEnabled)).toEqual([true, false, false, false, false, false]);
  });
  it("checkout: alreadyActive without a source, a non-object, a url that isn't a string", () => {
    expect(readCheckoutAnswer({ alreadyActive: true })).toEqual({ kind: "alreadyActive", source: "" });
    expect(readCheckoutAnswer("https://checkout.stripe.com").kind).toBe("bad");
    expect(readCheckoutAnswer({ url: 42 }).kind).toBe("bad");
  });
  it("no answer yet with a cached lapsed entitlement shows the paywall, not checking", () => {
    expect(startGate({ paywall: loading, cachedPaywall: true, entitlement: loading, cachedEntitlement: expired })).toBe("paywall");
    expect(startGate({ paywall: error, cachedPaywall: null, entitlement: error })).toBe("open");
  });
});

describe("createCheckoutSession's answer", () => {
  it("url, alreadyActive, or bad", () => {
    expect(readCheckoutAnswer({ url: "https://checkout.stripe.com/c/pay/x" })).toEqual({ kind: "url", url: "https://checkout.stripe.com/c/pay/x" });
    expect(readCheckoutAnswer({ alreadyActive: true, source: "play" })).toEqual({ kind: "alreadyActive", source: "play" });
    expect(readCheckoutAnswer({ url: "http://evil" }).kind).toBe("bad");
    expect(readCheckoutAnswer(null).kind).toBe("bad");
  });
});

// Where the gate is consulted: new starts only. The paths that must always work
// never mention it, so no entitlement state can stop a running session, disarm,
// Bail out, history, sign-out or account deletion.
describe("the gate stops new starts only", () => {
  const app = readFileSync(new URL("../App.tsx", import.meta.url), "utf8");
  it("gatedStartSession checks it before anything else", () => {
    const body = app.slice(app.indexOf("const gatedStartSession"), app.indexOf("desktop-sync: a session from another device"));
    expect(body).toMatch(/startGateRef\.current\(\)/);
    expect(body.indexOf("startGateRef.current()")).toBeLessThan(body.indexOf("lockdown_status"));
  });
  it("only gatedStartSession reads it", () => {
    const uses = app.match(/startGateRef\.current\(\)/g) ?? [];
    expect(uses.length).toBe(1);
  });
  it("the always-allowed paths don't import billing", () => {
    for (const f of [
      "../components/BailOut.tsx", "../components/EnforcerDisarmPanel.tsx", "../components/DeleteAccountButton.tsx",
      "../hooks/useFocusSession.ts", "../hooks/useDisarmRecovery.ts", "../screens/PerformanceLog.tsx", "../signOutGuard.ts",
    ]) {
      expect(readFileSync(new URL(f, import.meta.url), "utf8")).not.toMatch(/billing\//);
    }
  });
});
