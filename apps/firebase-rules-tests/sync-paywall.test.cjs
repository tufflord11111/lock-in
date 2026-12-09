/**
 * Rules proof for the sync + paywall foundation (docs/sync-paywall/DESIGN.md, build step 1), against the RTDB
 * EMULATOR only (project demo-lockin: a demo- project id can never reach production).
 *
 *  - Today's desktop/web writes still pass (regression): start, end, partial isActive:false writes, history,
 *    the emergency-disarm record, device heartbeats and the daily device reset (apps/web/src/hooks/...).
 *  - The new Android v2 shapes pass: shared sessionState with id/startedAt/kind/bailoutEnd+bailoutBy, device + FCM token,
 *    history written once per session id.
 *  - Nobody writes or reads another user's data.
 *  - History is write-once: a retried end-of-session update fails as a whole, so minutes never count twice.
 *  - A client can't grant itself an entitlement, anywhere.
 */
const fs = require("node:fs");
const path = require("node:path");
const {
  initializeTestEnvironment, assertSucceeds, assertFails,
} = require("@firebase/rules-unit-testing");
const { ref, set, update, remove, get, push, increment, serverTimestamp } = require("firebase/database");

const RULES_FILE =
  process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const results = [];
async function check(name, expect, fn) {
  try {
    if (expect === "pass") await assertSucceeds(fn());
    else await assertFails(fn());
    results.push({ ok: true, name, expect });
  } catch (e) {
    results.push({ ok: false, name, expect, err: String(e?.message ?? e).slice(0, 160) });
  }
}
function fact(name, ok, detail) {
  results.push({ ok, name, expect: "true", err: ok ? undefined : detail });
}

const MIN = 60_000;
const HOUR = 60 * MIN;

(async () => {
  const env = await initializeTestEnvironment({
    projectId: "demo-lockin",
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });

  const cfg = (name) => ({
    userName: name.toUpperCase(), email: `${name}@example.com`, createdAt: new Date().toISOString(),
    emailVerified: true, onboardingComplete: true, usernameSet: true, username: name,
  });
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    for (const u of ["alice", "bob", "kim"]) {
      await set(ref(db, `users/${u}`), { config: cfg(u), public: { userName: u.toUpperCase() } });
    }
    // Server-written (Admin SDK): what verifyPlayPurchase / the grandfather script will write.
    await set(ref(db, "entitlements/alice"), { active: true, state: "trial", plan: "yearly", source: "play", expiresAt: Date.now() + 7 * 24 * HOUR });
    await set(ref(db, "purchaseTokens/abc"), { uid: "alice", productId: "lockin_pro" });
  });
  const alice = env.authenticatedContext("alice").database();
  const bob = env.authenticatedContext("bob").database();
  const kim = env.authenticatedContext("kim").database();
  const anon = env.unauthenticatedContext().database();

  // ── Desktop / web regression: today's writes must keep passing ──────────────
  await check("desktop: session start (useFocusSession.ts:487-496)", "pass",
    () => update(ref(alice), {
      "users/alice/sessionState": {
        isActive: true, endTime: Date.now() + 25 * MIN, objective: "Essay",
        blockedUrls: ["youtube.com", "discord.exe"], originDeviceId: "win-1",
      },
      "users/alice/config/focusActive": true,
    }));
  await check("desktop: 90-min preset with the PC clock 2 h fast still passes", "pass",
    () => update(ref(alice), { "users/alice/sessionState/endTime": Date.now() + 2 * HOUR + 90 * MIN }));
  await check("desktop: session end overwrite (useFocusSession.ts:352)", "pass",
    () => update(ref(alice), {
      "users/alice/sessionState": { isActive: false, originDeviceId: "win-1" },
      "users/alice/config/focusActive": false,
    }));
  await check("desktop: reconcile partial write (useFocusSession.ts:637)", "pass",
    () => update(ref(alice), { "users/alice/config/focusActive": false, "users/alice/sessionState/isActive": false }));
  await check("desktop: disarm recovery partial write (useDisarmRecovery.ts:77)", "pass",
    () => update(ref(alice, "users/alice/sessionState"), { isActive: false }));
  await check("desktop: completed session + history increment (useFocusSession.ts:374-382)", "pass",
    () => {
      const key = push(ref(alice, "users/alice/sessionHistory")).key;
      return update(ref(alice), {
        [`users/alice/sessionHistory/${key}`]: { objective: "Essay", minutes: 25, timestamp: serverTimestamp(), status: "completed" },
        "users/alice/history/2026-12-02": increment(25),
      });
    });
  await check("desktop: bail-out record (useFocusSession.ts:364-371)", "pass",
    () => push(ref(alice, "users/alice/sessionHistory"), { objective: "x", minutes: 0, timestamp: serverTimestamp(), status: "bailed-out", bailedOut: true }));
  await check("desktop: emergency disarm record (useDisarmRecovery.ts:83)", "pass",
    () => push(ref(alice, "users/alice/sessionHistory"), { objective: "EMERGENCY DISARM", minutes: 0, timestamp: serverTimestamp(), status: "aborted" }));
  await check("desktop: device heartbeat (useOmniSync.ts:94-99)", "pass",
    () => update(ref(alice, "users/alice/devices/win-1"), { name: "Windows Desktop", minutesToday: increment(1), lastSync: Date.now() }));
  await check("desktop: daily device reset (useOmniSync.ts:54)", "pass",
    () => set(ref(alice, "users/alice/devices"), null));

  // ── Android v2 shapes ───────────────────────────────────────────────────
  await check("android: shared session start with id, startedAt, lengthMs, kind, v", "pass",
    () => update(ref(kim), {
      "users/kim/sessionState": {
        isActive: true, endTime: Date.now() + 25 * MIN, startedAt: Date.now(), lengthMs: 25 * MIN,
        objective: "", blockedUrls: ["youtube.com"], originDeviceId: "and-1", id: "s-1", kind: "manual", v: 2,
      },
      "users/kim/config/focusActive": true,
    }));
  await check("android: a scheduled overnight session (18 h) passes", "pass",
    () => update(ref(kim, "users/kim/sessionState"), { endTime: Date.now() + 18 * HOUR, kind: "scheduled" }));
  await check("android: shared bail-out fuse", "pass",
    () => update(ref(kim, "users/kim/sessionState"), { bailoutEnd: Date.now() + 5 * MIN, bailoutBy: "and-1" }));
  await check("android: end with reason", "pass",
    () => update(ref(kim, "users/kim/sessionState"), { isActive: false, endReason: "bailed-out", endedAt: Date.now(), bailoutEnd: null, bailoutBy: null }));
  await check("android: device registration with FCM token", "pass",
    () => set(ref(kim, "users/kim/devices/and-1"), { name: "Pixel", platform: "android", fcmToken: "tok-123", fcmUpdatedAt: serverTimestamp(), lastSync: Date.now() }));
  const androidEnd = () => update(ref(kim), {
    "users/kim/sessionHistory/s-1": { objective: "", minutes: 25, timestamp: Date.now(), status: "completed", device: "android", sessionId: "s-1" },
    "users/kim/history/2026-12-02": increment(25),
  });
  await check("android: session end writes history once (create-once key + increment)", "pass", androidEnd);
  await check("android: the same end retried fails as a whole (no double count)", "fail", androidEnd);
  // Step 3 shapes (SharedHistory.kt): keys are the androidSessionHistory ids, so backfill and new uploads meet.
  await check("android: a bail-out writes the record with 0 minutes and no day", "pass",
    () => update(ref(kim), {
      "users/kim/sessionHistory/android-1794300000000": { objective: "", minutes: 0, timestamp: 1794300000000, status: "bailed-out", device: "android", sessionId: "android-1794300000000", bailedOut: true },
    }));
  await check("android: backfill of an old aborted session (past timestamp, partial minutes)", "pass",
    () => update(ref(kim), {
      "users/kim/sessionHistory/android-1794000000000": { objective: "", minutes: 12, timestamp: 1794000000000, status: "aborted", device: "android", sessionId: "android-1794000000000" },
      "users/kim/history/2026-11-07": increment(12),
    }));
  await check("android: backfill after the upload already wrote it fails as a whole", "fail",
    () => update(ref(kim), {
      "users/kim/sessionHistory/android-1794000000000": { objective: "", minutes: 12, timestamp: 1794000000000, status: "aborted", device: "android", sessionId: "android-1794000000000" },
      "users/kim/history/2026-11-07": increment(12),
    }));
  await check("android: a bail-out claiming minutes is refused", "fail",
    () => set(ref(kim, "users/kim/sessionHistory/android-1794300000001"), { objective: "", minutes: 20, timestamp: 1794300000001, status: "bailed-out", device: "android", sessionId: "android-1794300000001", bailedOut: true }));
  await check("android: the old androidSessionHistory backup still works (kept two releases)", "pass",
    () => set(ref(kim, "users/kim/androidSessionHistory/android-1794300000000"), { minutes: 0, timestamp: 1794300000000, status: "bailed-out", reason: "bailed-out", device: "android", bailedOut: true }));

  // ── Validation ──────────────────────────────────────────────────────────
  await check("sessionState: endTime 3 days out is refused", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { isActive: true, endTime: Date.now() + 72 * HOUR }));
  await check("sessionState: a write with no isActive is refused", "fail",
    () => set(ref(kim, "users/kim/sessionState"), { endTime: Date.now() + MIN }));
  await check("sessionState: a bail-out fuse an hour out is refused", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { bailoutEnd: Date.now() + HOUR, bailoutBy: "and-1" }));
  await check("sessionState: guard other than 2 is refused (1.3.1)", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { guard: 1 }));
  await check("sessionState: guard 2 is accepted (1.3.1)", "pass",
    () => update(ref(kim, "users/kim/sessionState"), { guard: 2 }));
  await check("sessionState: unknown kind is refused", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { kind: "forever" }));
  await check("sessionHistory: rewriting an existing record is refused", "fail",
    () => update(ref(kim, "users/kim/sessionHistory/s-1"), { minutes: 90 }));
  await check("sessionHistory: overwriting an existing record is refused", "fail",
    () => set(ref(kim, "users/kim/sessionHistory/s-1"), { minutes: 90, timestamp: Date.now(), status: "completed", device: "android" }));
  // 24 h, not less: desktop 1.3.1 stamps records with the laptop's clock, which can be a time zone off (v131-compat).
  await check("sessionHistory: a timestamp two days in the future is refused", "fail",
    () => set(ref(kim, "users/kim/sessionHistory/s-2"), { minutes: 5, timestamp: Date.now() + 48 * HOUR, status: "completed", device: "android" }));
  await check("sessionState: a startedAt two days in the future is refused", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { startedAt: Date.now() + 48 * HOUR }));
  await check("sessionHistory: unknown device is refused", "fail",
    () => set(ref(kim, "users/kim/sessionHistory/s-3"), { minutes: 5, timestamp: Date.now(), status: "completed", device: "iphone" }));
  await check("sessionHistory: deleting one record is still allowed (owner)", "pass",
    () => remove(ref(kim, "users/kim/sessionHistory/s-1")));
  await check("history: lowering a day's minutes is refused", "fail",
    () => set(ref(kim, "users/kim/history/2026-12-02"), 5));
  await check("history: a negative value is refused", "fail",
    () => set(ref(kim, "users/kim/history/2026-12-03"), -1));
  await check("history: a key that isn't a date is refused", "fail",
    () => set(ref(kim, "users/kim/history/today"), 5));
  await check("devices: unknown platform is refused", "fail",
    () => update(ref(kim, "users/kim/devices/and-1"), { platform: "iphone" }));
  await check("devices: a client-chosen fcmUpdatedAt is refused (server time only)", "fail",
    () => update(ref(kim, "users/kim/devices/and-1"), { fcmUpdatedAt: 1 }));

  // ── No cross-user reads or writes ───────────────────────────────────────
  await check("cross-user: bob starts a session for alice", "fail",
    () => update(ref(bob), { "users/alice/sessionState": { isActive: true, endTime: Date.now() + MIN, originDeviceId: "b" } }));
  await check("cross-user: bob ends alice's session", "fail",
    () => update(ref(bob, "users/alice/sessionState"), { isActive: false }));
  await check("cross-user: bob registers a device (FCM token) on alice", "fail",
    () => set(ref(bob, "users/alice/devices/evil"), { name: "x", platform: "android", fcmToken: "t" }));
  await check("cross-user: bob writes alice's sessionHistory", "fail",
    () => set(ref(bob, "users/alice/sessionHistory/b1"), { minutes: 5, timestamp: Date.now(), status: "completed" }));
  await check("cross-user: bob increments alice's history", "fail",
    () => update(ref(bob), { "users/alice/history/2026-12-02": increment(60) }));
  await check("cross-user: bob reads alice's sessionState", "fail",
    () => get(ref(bob, "users/alice/sessionState")));
  await check("cross-user: bob reads alice's devices", "fail",
    () => get(ref(bob, "users/alice/devices")));

  // ── Entitlements: server-written only ───────────────────────────────────
  await check("entitlements: alice reads her own", "pass", () => get(ref(alice, "entitlements/alice")));
  await check("entitlements: bob can't read alice's", "fail", () => get(ref(bob, "entitlements/alice")));
  await check("entitlements: signed-out can't read", "fail", () => get(ref(anon, "entitlements/alice")));
  await check("entitlements: bob can't grant himself Pro (set)", "fail",
    () => set(ref(bob, "entitlements/bob"), { active: true, state: "active", plan: "yearly", source: "play", expiresAt: Date.now() + 365 * 24 * HOUR }));
  await check("entitlements: bob can't grant himself Pro (one field)", "fail",
    () => set(ref(bob, "entitlements/bob/active"), true));
  await check("entitlements: bob can't grant himself Pro (multi-path update)", "fail",
    () => update(ref(bob), { "entitlements/bob/active": true, "users/bob/config/focusActive": false }));
  await check("entitlements: alice can't extend her own trial", "fail",
    () => update(ref(alice, "entitlements/alice"), { expiresAt: Date.now() + 365 * 24 * HOUR, state: "active" }));
  await check("entitlements: alice can't delete hers", "fail", () => remove(ref(alice, "entitlements/alice")));
  await check("entitlements: a copy under users/bob/entitlements is refused", "fail",
    () => set(ref(bob, "users/bob/entitlements"), { active: true }));
  await check("entitlements: users/bob/entitlements inside a whole-user write is refused", "fail",
    () => update(ref(bob, "users/bob"), { entitlements: { pro: { active: true } } }));
  await check("purchaseTokens: a client can't read the token map", "fail", () => get(ref(alice, "purchaseTokens/abc")));
  await check("purchaseTokens: a client can't bind a token to itself", "fail",
    () => set(ref(bob, "purchaseTokens/abc"), { uid: "bob", productId: "lockin_pro" }));
  await check("rtdnSeen: a client can't mark notifications seen", "fail",
    () => set(ref(bob, "rtdnSeen/m1"), true));
  await check("account deletion: alice deletes users/alice", "pass", () => set(ref(alice, "users/alice"), null));

  // ── What's left in the database ─────────────────────────────────────────
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    const kimHistory = (await get(ref(db, "users/kim/history/2026-12-02"))).val();
    fact("state: kim's 25-min session counted once after the retry", kimHistory === 25, `history=${kimHistory}`);
    const kimBackfill = (await get(ref(db, "users/kim/history/2026-11-07"))).val();
    fact("state: kim's backfilled 12 min counted once after the second backfill", kimBackfill === 12, `history=${kimBackfill}`);
    const aliceEnt = (await get(ref(db, "entitlements/alice"))).val();
    fact("state: alice's entitlement is untouched by clients (server cleans it up on deletion)",
      aliceEnt?.state === "trial" && aliceEnt?.active === true, JSON.stringify(aliceEnt));
    fact("state: bob has no entitlement", (await get(ref(db, "entitlements/bob"))).val() === null, "bob has one");
    fact("state: the token is still bound to alice", (await get(ref(db, "purchaseTokens/abc/uid"))).val() === "alice", "rebound");
  });

  await env.cleanup();

  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} checks behaved as expected`);
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
