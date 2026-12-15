import { readFileSync } from "node:fs";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { beforeEach, describe, expect, it, vi } from "vitest";

const callable = vi.fn();
vi.mock("@lock-in/firebase", () => ({ functions: {}, db: {} }));
vi.mock("firebase/functions", () => ({
  httpsCallable: (_fns: unknown, name: string) => (data: unknown) => callable(name, data),
}));
vi.mock("@tauri-apps/api/core", () => ({ invoke: vi.fn() }));

const { SubscriptionSettings, portalUrl, PLAY_MANAGE_TEXT } = await import("./Subscription");
const { parseEntitlement } = await import("./entitlement");
type State = Parameters<typeof SubscriptionSettings>[0]["billing"];

const DAY = 86_400_000;
const billing = (value: unknown, paywallOn = true, state: "ok" | "loading" | "error" = "ok"): State => ({
  paywallOn,
  entitlement: state === "ok" ? { state, value: parseEntitlement(value) } : { state },
  gate: "open",
  cachedEntitlement: null,
  retry: () => {},
});
const render = (b: State) =>
  renderToStaticMarkup(createElement(SubscriptionSettings, { billing: b })).replace(/<!-- -->/g, "").replace(/&#x27;/g, "'");

beforeEach(() => callable.mockReset());

describe("Settings → Subscription", () => {
  it("is absent while the paywall is off (as in 1.3.3)", () => {
    expect(render(billing({ active: true, plan: "yearly", source: "stripe", status: "active" }, false))).toBe("");
  });

  it("Stripe: plan, status, renewal, source, and Manage subscription", () => {
    const html = render(billing({ active: true, plan: "yearly", source: "stripe", status: "active", currentPeriodEnd: Date.now() + 200 * DAY }));
    for (const s of ["Yearly", "Active", "Renews", "Stripe", "Manage subscription"]) expect(html).toContain(s);
    expect(html).not.toContain(PLAY_MANAGE_TEXT.slice(0, 20));
  });

  it("trial: the reminder banner shows from the reminder to the end, with date, price and how to cancel", () => {
    const due = render(billing({ active: true, plan: "yearly", source: "stripe", status: "trial", trialEndsAt: Date.now() + 2 * DAY }));
    expect(due).toMatch(/role="status"[^>]*>Your free week ends on [^<]+\. After that it's S\$44\.98\/year unless you cancel\. Manage or cancel: Settings → Subscription\.</);
    const early = render(billing({ active: true, plan: "yearly", source: "stripe", status: "trial", trialEndsAt: Date.now() + 10 * DAY }));
    expect(early).not.toContain("Your free week ends on");
    expect(readFileSync(new URL("../App.tsx", import.meta.url), "utf8")).toMatch(/useTrialReminder\(user\?\.uid, billing\)/);
  });

  it("trial: shows when the free week ends", () => {
    const html = render(billing({ active: true, plan: "yearly", source: "stripe", status: "trial", trialEndsAt: Date.now() + 4 * DAY }));
    expect(html).toContain("Free week ends");
  });

  it("Google Play: explains it's managed on the phone, no portal button", () => {
    const html = render(billing({ active: true, plan: "monthly", source: "play", status: "active", currentPeriodEnd: Date.now() + 20 * DAY }));
    expect(html).toContain("Google Play");
    expect(html).toContain("Managed in Google Play on your phone");
    expect(html).not.toContain("<button");
  });

  it("legacy: no charge, nothing to manage", () => {
    const html = render(billing({ active: true, plan: "legacy", source: "legacy", status: "active" }));
    expect(html).toContain("Legacy");
    expect(html).not.toContain("Manage subscription");
    expect(html).not.toContain("Renewal");
  });

  it("none or expired: offers Pro", () => {
    expect(render(billing(null))).toContain("Get Lock-In Pro");
    expect(render(billing({ active: false, plan: "monthly", source: "stripe", status: "expired" }))).toContain("Get Lock-In Pro");
  });

  it("loading and read failure", () => {
    expect(render(billing(null, true, "loading"))).toContain("Checking your subscription");
    const html = render(billing(null, true, "error"));
    expect(html).toContain("Couldn't load your subscription.");
    expect(html).toContain("Retry");
  });
});

describe("createPortalSession", () => {
  it("is called by name and returns Stripe's URL", async () => {
    callable.mockResolvedValue({ data: { url: "https://billing.stripe.com/p/session/x" } });
    await expect(portalUrl()).resolves.toBe("https://billing.stripe.com/p/session/x");
    expect(callable).toHaveBeenCalledWith("createPortalSession", undefined);
  });
  it("a missing URL is an error", async () => {
    callable.mockResolvedValue({ data: {} });
    await expect(portalUrl()).rejects.toThrow();
  });
});

describe("where it sits", () => {
  it("in Settings, before the waitlist row, which is hidden while the paywall is on", () => {
    const settings = readFileSync(new URL("../screens/BlockRegistry.tsx", import.meta.url), "utf8");
    expect(settings.indexOf("<SubscriptionSettings")).toBeGreaterThan(0);
    expect(settings.indexOf("<SubscriptionSettings")).toBeLessThan(settings.indexOf("<ProWaitlistRow"));
  });
});
