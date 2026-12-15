import { test } from "node:test";
import assert from "node:assert/strict";
import {
  androidDevices, BATCH, ENDED_TTL_MS, MAX_TTL_MS, meaningful, message, plan, wake, writer, type WakeDeps,
} from "../src/sessionWake";

const NOW = Date.parse("2026-12-03T12:00:00Z");
const MIN = 60_000;

const laptopStart = {
  isActive: true, endTime: NOW + 25 * MIN, startedAt: NOW, lengthMs: 25 * MIN, guard: 2,
  id: "s1", originDeviceId: "win-1", objective: "essay", blockedUrls: ["youtube.com"], v: 2,
};
const devices = {
  "android-a": { platform: "android", fcmToken: "tokA", name: "pixel" },
  "android-b": { platform: "android", fcmToken: "tokB" },
  "win-1": { platform: "windows", fcmToken: "tokW" },
  "web-1": { platform: "web" },
  "android-none": { platform: "android" },
};

test("a laptop session wakes every android device with a token, and nothing else", () => {
  const p = plan(null, laptopStart, devices, NOW)!;
  assert.deepEqual(p.devices.map((d) => d.id).sort(), ["android-a", "android-b"]);
  assert.deepEqual(p.data, { t: "session", id: "s1", active: "1" });
  assert.equal(p.ttlMs, ENDED_TTL_MS); // 25 min left, but never under an hour
});

test("the message is data-only, high priority, and collapses onto the newest", () => {
  const p = plan(null, laptopStart, devices, NOW)!;
  const m = message(p, p.devices[0]);
  assert.deepEqual(Object.keys(m).sort(), ["android", "data", "token"]);
  assert.equal(m.android.priority, "high");
  assert.equal(m.android.collapseKey, "session");
  // Nothing about the session beyond its id travels in the push: the phone reads sessionState itself.
  assert.equal(JSON.stringify(m).includes("youtube"), false);
  assert.equal(JSON.stringify(m).includes("essay"), false);
});

test("the phone that started the session isn't woken for its own write", () => {
  const phoneStart = { ...laptopStart, originDeviceId: "android-a" };
  assert.equal(writer(null, phoneStart), "android-a");
  assert.deepEqual(plan(null, phoneStart, devices, NOW)!.devices.map((d) => d.id), ["android-b"]);
});

test("the phone that bailed out isn't woken for its own fuse; the other devices are", () => {
  const fuse = { ...laptopStart, bailoutEnd: NOW + 5 * MIN, bailoutBy: "android-b" };
  assert.equal(writer(laptopStart, fuse), "android-b");
  assert.deepEqual(plan(laptopStart, fuse, devices, NOW)!.devices.map((d) => d.id), ["android-a"]);
});

test("a laptop bail-out wakes every phone", () => {
  const fuse = { ...laptopStart, bailoutEnd: NOW + 5 * MIN, bailoutBy: "win-1" };
  assert.equal(plan(laptopStart, fuse, devices, NOW)!.devices.length, 2);
});

test("the session ending wakes the phones, with a short ttl and active 0", () => {
  const ended = { ...laptopStart, isActive: false, endReason: "bailed-out", endedAt: NOW };
  const p = plan(laptopStart, ended, devices, NOW)!;
  assert.equal(p.devices.length, 2);
  assert.deepEqual(p.data, { t: "session", id: "s1", active: "0" });
  assert.equal(p.ttlMs, ENDED_TTL_MS);
});

test("a deleted sessionState still wakes the phones, keeping the old id", () => {
  const p = plan(laptopStart, null, devices, NOW)!;
  assert.deepEqual(p.data, { t: "session", id: "s1", active: "0" });
});

test("a 1.3.1 laptop session with no id still wakes the phones, with an empty id", () => {
  const old = { isActive: true, endTime: NOW + 25 * MIN, originDeviceId: "win-1", guard: 2 };
  const p = plan(null, old, devices, NOW)!;
  assert.equal(p.data.id, "");
  assert.equal(p.devices.length, 2);
});

test("writes that change nothing a phone acts on send nothing", () => {
  assert.equal(meaningful(null, null), false);
  assert.equal(meaningful(laptopStart, { ...laptopStart }), false);
  assert.equal(meaningful(laptopStart, { ...laptopStart, v: 3, objective: "other" }), false);
  assert.equal(plan(laptopStart, { ...laptopStart, objective: "x" }, devices, NOW), null);
  assert.equal(meaningful(laptopStart, { ...laptopStart, endTime: NOW + 30 * MIN }), true);
});

test("no android device with a token, nothing to send", () => {
  assert.equal(plan(null, laptopStart, { "win-1": devices["win-1"] }, NOW), null);
  assert.equal(plan(null, laptopStart, null, NOW), null);
  assert.equal(plan(null, laptopStart, "junk", NOW), null);
});

test("ttl is the time left, at least an hour, at most a day", () => {
  assert.equal(plan(null, { ...laptopStart, endTime: NOW + 5 * MIN }, devices, NOW)!.ttlMs, ENDED_TTL_MS);
  assert.equal(plan(null, { ...laptopStart, endTime: NOW + 30 * 60 * MIN }, devices, NOW)!.ttlMs, MAX_TTL_MS);
  assert.equal(plan(null, { ...laptopStart, endTime: "soon" }, devices, NOW)!.ttlMs, ENDED_TTL_MS);
});

test("the same token under two device ids is sent once; malformed entries are skipped", () => {
  const ds = {
    a: { platform: "android", fcmToken: "t" }, b: { platform: "android", fcmToken: "t" },
    c: { platform: "android", fcmToken: 5 }, d: "text", e: null, f: { platform: "android", fcmToken: "x".repeat(4097) },
  };
  assert.deepEqual(androidDevices(ds, null).map((d) => d.id), ["a"]);
});

function fakeDeps(devs: unknown, results: (token: string) => { ok: boolean; code?: string }) {
  const sent: string[][] = [];
  const forgotten: string[] = [];
  const deps: WakeDeps = {
    devices: async () => devs,
    send: async (ms) => { sent.push(ms.map((m) => m.token)); return ms.map((m) => results(m.token)); },
    forget: async (_u, id, token) => { forgotten.push(`${id}:${token}`); },
    now: () => NOW,
  };
  return { deps, sent, forgotten };
}

test("wake sends to each phone and prunes only tokens FCM says are dead", async () => {
  const { deps, sent, forgotten } = fakeDeps(devices, (t) =>
    t === "tokA" ? { ok: false, code: "messaging/registration-token-not-registered" } : { ok: true });
  const r = await wake("u1", null, laptopStart, deps);
  assert.equal(sent.length, 1);
  assert.deepEqual(r, { sent: 1, failed: 1, pruned: ["android-a"] });
  assert.deepEqual(forgotten, ["android-a:tokA"]);
});

test("a transient failure keeps the token", async () => {
  const { deps, forgotten } = fakeDeps(devices, () => ({ ok: false, code: "messaging/internal-error" }));
  const r = await wake("u1", null, laptopStart, deps);
  assert.deepEqual(r, { sent: 0, failed: 2, pruned: [] });
  assert.deepEqual(forgotten, []);
});

test("a meaningless write doesn't even read devices", async () => {
  let reads = 0;
  const { deps } = fakeDeps(devices, () => ({ ok: true }));
  deps.devices = async () => { reads++; return devices; };
  await wake("u1", laptopStart, { ...laptopStart, v: 9 }, deps);
  assert.equal(reads, 0);
});

test("more than 500 phones go out in batches of 500", async () => {
  const many: Record<string, unknown> = {};
  for (let i = 0; i < BATCH + 3; i++) many[`android-${i}`] = { platform: "android", fcmToken: `t${i}` };
  const { deps, sent } = fakeDeps(many, () => ({ ok: true }));
  const r = await wake("u1", null, laptopStart, deps);
  assert.deepEqual(sent.map((s) => s.length), [BATCH, 3]);
  assert.equal(r.sent, BATCH + 3);
});
