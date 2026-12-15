import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";
import { deleteAccountFlow, type DeleteSteps } from "./deleteAccountFlow";

function steps(over: Partial<DeleteSteps> = {}) {
  const order: string[] = [];
  const s: DeleteSteps = {
    blocked: vi.fn(async () => { order.push("blocked?"); return false; }),
    reauth: vi.fn(async () => { order.push("reauth"); return "done" as const; }),
    deleteData: vi.fn(async () => { order.push("deleteData"); return true; }),
    deleteAuth: vi.fn(async () => { order.push("deleteAuth"); }),
    ...over,
  };
  return { s, order };
}

describe("account deletion asks for the sign-in first, then deletes everything in one go", () => {
  it("re-authenticates before any data is touched, then deletes the data, then the account", async () => {
    const { s, order } = steps();
    await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "deleted" });
    expect(order).toEqual(["blocked?", "reauth", "deleteData", "deleteAuth"]);
  });

  it("a cancelled Google or password prompt deletes nothing", async () => {
    const { s } = steps({ reauth: vi.fn(async () => "cancelled" as const) });
    await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "cancelled" });
    expect(s.deleteData).not.toHaveBeenCalled();
    expect(s.deleteAuth).not.toHaveBeenCalled();
  });

  it("a refused re-auth (wrong password, other Google account) deletes nothing", async () => {
    for (const code of ["auth/invalid-credential", "auth/user-mismatch", "google/timeout"]) {
      const err = Object.assign(new Error(code), { code });
      const { s } = steps({ reauth: vi.fn(async () => { throw err; }) });
      await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "reauthFailed", error: err });
      expect(s.deleteData).not.toHaveBeenCalled();
      expect(s.deleteAuth).not.toHaveBeenCalled();
    }
  });

  it("a running guarded session stops it before the sign-in is even asked for", async () => {
    const { s } = steps({ blocked: vi.fn(async () => true) });
    await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "blocked" });
    expect(s.reauth).not.toHaveBeenCalled();
    expect(s.deleteData).not.toHaveBeenCalled();
  });

  it("a refused data write keeps the account: the auth user is not deleted", async () => {
    const { s } = steps({ deleteData: vi.fn(async () => false) });
    await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "dataFailed" });
    expect(s.deleteAuth).not.toHaveBeenCalled();
  });

  it("an auth delete refused after the data went is reported, not swallowed", async () => {
    const err = Object.assign(new Error("x"), { code: "auth/network-request-failed" });
    const { s } = steps({ deleteAuth: vi.fn(async () => { throw err; }) });
    await expect(deleteAccountFlow(s)).resolves.toEqual({ kind: "authFailed", error: err });
  });

  it("the button runs this flow, and never deletes before it asks for the sign-in", () => {
    const src = readFileSync(new URL("./DeleteAccountButton.tsx", import.meta.url), "utf8");
    expect(src).toContain("deleteAccountFlow(");
    expect(src).not.toContain("requires-recent-login");
  });

  it("says what goes and how long payment records are kept", () => {
    const src = readFileSync(new URL("./DeleteAccountButton.tsx", import.meta.url), "utf8");
    expect(src).toContain(
      "Permanently removes your sessions, blocklists, history, presence and operator handle. Payment records are kept for up to 7 years after your last payment, because Singapore tax law requires 5 years from the related Year of Assessment. This cannot be undone."
    );
  });

  it("warns that neither a Google Play nor a Stripe subscription is cancelled", () => {
    const src = readFileSync(new URL("./DeleteAccountButton.tsx", import.meta.url), "utf8");
    expect(src).toContain("Deleting your account doesn't cancel a Google Play or Stripe subscription. Cancel it first");
  });
});
