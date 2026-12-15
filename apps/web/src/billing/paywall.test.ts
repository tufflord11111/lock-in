import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { beforeEach, describe, expect, it, vi } from "vitest";

const callable = vi.fn();
const invokeMock = vi.fn();
vi.mock("@lock-in/firebase", () => ({ functions: { region: "asia-southeast1" }, db: {} }));
vi.mock("firebase/functions", () => ({
  httpsCallable: (_fns: unknown, name: string) => (data: unknown) => callable(name, data),
}));
vi.mock("@tauri-apps/api/core", () => ({ invoke: (...a: unknown[]) => invokeMock(...a) }));

const { Paywall, startCheckout, openInBrowser } = await import("./Paywall");
const { parseEntitlement } = await import("./entitlement");

const render = (props: Partial<Parameters<typeof Paywall>[0]>) =>
  renderToStaticMarkup(
    createElement(Paywall, {
      gate: "paywall",
      entitlement: { state: "ok", value: null },
      onRetry: () => {},
      onClose: () => {},
      ...props,
    })
  ).replace(/<!-- -->/g, "");

beforeEach(() => {
  callable.mockReset();
  invokeMock.mockReset();
});

describe("the PC paywall", () => {
  it("says what the sketch says, in order", () => {
    const html = render({});
    const order = [
      "parrot-2x/happy.png",
      "Your free week is waiting",
      "Today:", "Full access on PC and phone",
      "By day 2:", "We remind you, at least 3 working days before you&#x27;re charged",
      "Day 7:", "S$44.98 for the year",
      "Start free week in browser",
      "Monthly S$7.98",
      "Already paying on your phone? You&#x27;re covered: sign in with the same account.",
      "Renews automatically. Cancel anytime in the billing portal.",
      "Payments by Stripe · ",
      'href="https://lockinme.com/terms"', "Terms",
      'href="https://lockinme.com/privacy"', "Privacy",
    ];
    let at = -1;
    for (const s of order) {
      const i = html.indexOf(s, at + 1);
      expect(i, s).toBeGreaterThan(at);
      at = i;
    }
  });

  it("never promises a free week to an account that already had one", () => {
    const used = parseEntitlement({ active: false, source: "stripe", status: "expired", trialUsed: true });
    const html = render({ entitlement: { state: "ok", value: used } });
    expect(html).not.toContain("free week");
    expect(html).not.toContain("Day 7");
    expect(html).toContain("Continue in browser");
    expect(html).toContain("Monthly S$7.98");
  });

  it("offline, gated from the cache: no free week when the cache says it was used", () => {
    const used = parseEntitlement({ active: false, source: "stripe", status: "expired", trialUsed: true });
    const html = render({ entitlement: { state: "loading" }, cachedEntitlement: used });
    expect(html).not.toContain("free week");
    expect(html).toContain("Continue in browser");
    const fresh = parseEntitlement({ active: false, source: "stripe", status: "expired", trialUsed: false });
    expect(render({ entitlement: { state: "loading" }, cachedEntitlement: fresh })).toContain("Start free week in browser");
  });

  it("checking and read failure: a retry, no offer", () => {
    for (const gate of ["checking", "retry"] as const) {
      const html = render({ gate });
      expect(html).toContain("Retry");
      expect(html).toContain("Anything already running keeps running.");
      expect(html).not.toContain("Start free week");
    }
  });
});

describe("checkout", () => {
  it("calls createCheckoutSession by name with the plan, and returns Stripe's URL", async () => {
    callable.mockResolvedValue({ data: { alreadyActive: false, url: "https://checkout.stripe.com/c/pay/cs_test", trial: true } });
    await expect(startCheckout("yearly")).resolves.toEqual({ kind: "url", url: "https://checkout.stripe.com/c/pay/cs_test" });
    expect(callable).toHaveBeenCalledWith("createCheckoutSession", { plan: "yearly" });
    await startCheckout("monthly");
    expect(callable).toHaveBeenLastCalledWith("createCheckoutSession", { plan: "monthly" });
  });

  it("alreadyActive means refresh, not a browser", async () => {
    callable.mockResolvedValue({ data: { alreadyActive: true, source: "play" } });
    await expect(startCheckout("yearly")).resolves.toEqual({ kind: "alreadyActive" });
  });

  it("an answer without an https URL is an error", async () => {
    callable.mockResolvedValue({ data: { url: "javascript:alert(1)" } });
    await expect(startCheckout("yearly")).rejects.toThrow();
  });

  it("opens the page through the Rust command that only allows Stripe", async () => {
    invokeMock.mockResolvedValue(undefined);
    await openInBrowser("https://checkout.stripe.com/c/pay/cs_test");
    expect(invokeMock).toHaveBeenCalledWith("open_billing_url", { url: "https://checkout.stripe.com/c/pay/cs_test" });
  });
});
