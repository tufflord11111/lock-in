/**
 * v131-compat: every write the RELEASED clients make, replayed exactly against database.rules.json in the
 * RTDB emulator (project demo-lockin). Run before any rules deploy: each check here must pass.
 *
 * Released clients and where their writes come from (method, path, shape):
 *  - Desktop v1.3.1 (tag v1.3.1; Rust makes no database writes, the webview and Web Guard do):
 *      useFocusSession.ts startSession  update(root) sessionState{isActive,guard,startedAt,endTime,objective,
 *                                       blockedUrls,originDeviceId} + config/focusActive   (laptop clock)
 *      useFocusSession.ts endSession    update(root) sessionState{isActive:false,originDeviceId} + focusActive,
 *                                       through endWithOneRetry (an identical resend after a refusal)
 *      useFocusSession.ts flush         update(root) sessionHistory/session-<ended_at>{objective,minutes,
 *                                       timestamp(laptop clock),status,bailedOut?} + history/<day> increment
 *                                       [+ the end clear], read-first, endWithOneRetry
 *      useFocusSession.ts reconcile     update(root) config/focusActive + sessionState/isActive, endWithOneRetry
 *      useDisarmRecovery.ts             update config{focusActive}, update sessionState{isActive:false},
 *                                       push sessionHistory{EMERGENCY DISARM, 0, serverTimestamp, aborted}
 *      BailOut.tsx                      set sessionState/bailoutEnd (server time, +5 min)
 *      useOmniSync.ts                   set devices null + update config{lastResetDate} (daily reset);
 *                                       update devices/<uuid>{name, minutesToday increment?, lastSync}
 *      config writers                   theme, baseline, study, follow-up, companion, onboarding, autostart,
 *                                       emailVerified; public/userName; presence; Web Guard extension_state
 *  - Android v0.2.0 (tag android-v0.2.0) and v0.3.0 (ffaf2cb): the same four writes in both:
 *      setValue androidSessionHistory/<id>, setValue proInterest, registration updateChildren,
 *      delete-account updateChildren.
 *
 * Mixed fleet: a phone's shared session (desktop-sync shape) next to a 1.3.1 laptop, plus what 1.3.1's own code
 * (read from the tag: the mirror, Rust's enforcement_decision, the origin checks, Web Guard's real modules) and
 * Android 0.2/0.3 do with a session another device wrote.
 *
 * 1.3.1 never rewrites a session record or lowers a day total: the flush reads sessionHistory/<key> first and
 * skips it when present, endWithOneRetry resends only after a refusal (which wrote nothing), and history is only
 * ever increment()ed. The last section shows what the new rules refuse that no released client does.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, push, get, increment, serverTimestamp } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const results = [];
async function check(name, expect, fn) {
  try {
    if (expect === "pass") await assertSucceeds(fn());
    else await assertFails(fn());
    results.push({ ok: true, name, expect });
  } catch (e) {
    results.push({ ok: false, name, expect, err: String(e?.message ?? e).slice(0, 200) });
  }
}
function fact(name, ok, detail) {
  results.push({ ok, name, expect: "true", err: ok ? undefined : detail });
}

const MIN = 60_000;
const HOUR = 60 * MIN;
const PC = "3f2b6c1e-8d4a-4f7e-9b2c-5a6d7e8f9a0b"; // crypto.randomUUID(), as deviceId.ts makes it
const day = (ms) => new Date(ms).toLocaleDateString("en-CA");
const ufs131 = require("node:child_process").execFileSync("git", ["show", "v1.3.1:apps/web/src/hooks/useFocusSession.ts"],
  { cwd: path.join(__dirname, "../.."), encoding: "utf8" });

(async () => {
  const env = await initializeTestEnvironment({
    projectId: "demo-lockin",
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });
  await env.clearDatabase();

  const cfg = (name) => ({
    userName: name.toUpperCase(), email: `${name}@example.com`, createdAt: new Date().toISOString(),
    emailVerified: true, onboardingComplete: true, usernameSet: true, username: name,
  });
  const users = ["dee", "eve", "fay", "gus", "hal", "ivy", "jo", "kim", "lu"];
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    for (const u of users) {
      await set(ref(db, `users/${u}`), { config: cfg(u), public: { userName: u.toUpperCase() } });
      await set(ref(db, `usernames/${u}`), u);
    }
  });
  const as = (u, verified = true) => env.authenticatedContext(u, { email_verified: verified }).database();
  const admin = async (fn) => env.withSecurityRulesDisabled(async (ctx) => fn(ctx.database()));

  // The 1.3.1 shapes, built as the released code builds them.
  const start = (uid, nowLocal, minutes) => ({
    [`users/${uid}/sessionState`]: {
      isActive: true, guard: 2, startedAt: nowLocal, endTime: nowLocal + minutes * MIN,
      objective: "chapter 3", blockedUrls: ["youtube.com", "reddit.com"], originDeviceId: PC,
    },
    [`users/${uid}/config/focusActive`]: true,
  });
  const endClear = (uid) => ({
    [`users/${uid}/sessionState`]: { isActive: false, originDeviceId: PC },
    [`users/${uid}/config/focusActive`]: false,
  });
  const flush = (uid, rec, withClear) => {
    const u = {
      [`users/${uid}/sessionHistory/session-${rec.ended_at}`]: {
        objective: rec.objective, minutes: rec.minutes, timestamp: rec.ended_at, status: rec.status,
        ...(rec.status === "bailed-out" ? { bailedOut: true } : {}),
      },
    };
    if (rec.minutes > 0) u[`users/${uid}/history/${day(rec.ended_at)}`] = increment(rec.minutes);
    return withClear ? { ...u, ...endClear(uid) } : u;
  };

  // ── Desktop 1.3.1: one session, start to history ─────────────────────────
  const dee = as("dee");
  let now = Date.now();
  await check("1.3.1 start: guarded sessionState + focusActive in one update", "pass",
    () => update(ref(dee), start("dee", now, 25)));
  await check("1.3.1 mid-session: device heartbeat with minutes", "pass",
    () => update(ref(dee, `users/dee/devices/${PC}`), { name: "Windows Desktop", minutesToday: increment(3), lastSync: Date.now() }));
  await check("1.3.1 mid-session: device heartbeat without minutes", "pass",
    () => update(ref(dee, `users/dee/devices/${PC}`), { name: "Windows Desktop", lastSync: Date.now() }));
  await check("1.3.1 mid-session: presence", "pass",
    () => set(ref(dee, "users/dee/presence"), { state: "focusing", lastChanged: serverTimestamp() }));
  await check("1.3.1 mid-session: Web Guard heartbeat (update)", "pass",
    () => update(ref(dee, "users/dee/extension_state"), { last_seen: Date.now(), version: "1.2.6", status: "online" }));
  await check("1.3.1 mid-session: Web Guard keep-alive (set last_seen)", "pass",
    () => set(ref(dee, "users/dee/extension_state/last_seen"), Date.now()));
  await check("1.3.1 mid-session: an early end is refused (the B2 freeze, as live)", "fail",
    () => update(ref(dee), endClear("dee")));
  // The session reaches its end (server side, as time passing would).
  await admin((db) => update(ref(db, "users/dee/sessionState"), { endTime: Date.now() - MIN }));
  await check("1.3.1 end: whole-node clear + focusActive (endSession)", "pass",
    () => update(ref(dee), endClear("dee")));
  now = Date.now();
  const rec1 = { ended_at: now - 2 * MIN, minutes: 25, status: "completed", objective: "chapter 3" };
  await check("1.3.1 flush: completed record + day increment", "pass", () => update(ref(dee), flush("dee", rec1, false)));
  await check("1.3.1 flush: aborted 12 min + day increment + end clear", "pass",
    () => update(ref(dee), flush("dee", { ended_at: now - MIN, minutes: 12, status: "aborted", objective: "" }, true)));
  await check("1.3.1 flush: bailed-out, 0 min, no day write", "pass",
    () => update(ref(dee), flush("dee", { ended_at: now - 30_000, minutes: 0, status: "bailed-out", objective: "x" }, false)));
  await check("1.3.1 flush: 0-minute aborted record, no day write", "pass",
    () => update(ref(dee), flush("dee", { ended_at: now - 20_000, minutes: 0, status: "aborted", objective: "" }, false)));
  const exists = (await get(ref(dee, `users/dee/sessionHistory/session-${rec1.ended_at}`))).exists();
  fact("1.3.1 flush reads first: the record is there, so 1.3.1 skips it and never rewrites", exists, "record missing");
  await check("1.3.1 reconcile: focusActive + sessionState/isActive", "pass",
    () => update(ref(dee), { "users/dee/config/focusActive": false, "users/dee/sessionState/isActive": false }));

  // ── endWithOneRetry: refused first, identical resend later ───────────────
  const eve = as("eve");
  now = Date.now();
  await check("1.3.1 start (eve, 90 min preset)", "pass", () => update(ref(eve), start("eve", now, 90)));
  const recE = { ended_at: now, minutes: 3, status: "aborted", objective: "chapter 3" };
  await check("1.3.1 retry: first end+flush while the server still holds the session is refused", "fail",
    () => update(ref(eve), flush("eve", recE, true)));
  await admin((db) => update(ref(db, "users/eve/sessionState"), { endTime: Date.now() + MIN })); // inside the 120 s grace
  await check("1.3.1 retry: the identical resend passes once the server lets the end through", "pass",
    () => update(ref(eve), flush("eve", recE, true)));
  const eveDay = (await get(ref(eve, `users/eve/history/${day(recE.ended_at)}`))).val();
  fact("1.3.1 retry: the day total counted the session once", eveDay === 3, `history=${eveDay}`);

  // ── Bail out ─────────────────────────────────────────────────────────────
  const fay = as("fay");
  now = Date.now();
  await check("1.3.1 start (fay, 60 min)", "pass", () => update(ref(fay), start("fay", now, 60)));
  await check("1.3.1 bail-out: set sessionState/bailoutEnd (server time + 5 min)", "pass",
    () => set(ref(fay, "users/fay/sessionState/bailoutEnd"), Date.now() + 5 * MIN + 1_000));
  await admin((db) => update(ref(db, "users/fay/sessionState"), { bailoutEnd: Date.now() - 1_000 })); // fuse burned
  await check("1.3.1 bail-out: end clear after the fuse", "pass", () => update(ref(fay), endClear("fay")));
  await check("1.3.1 bail-out: its record (bailed-out, 0)", "pass",
    () => update(ref(fay), flush("fay", { ended_at: Date.now(), minutes: 0, status: "bailed-out", objective: "chapter 3" }, false)));

  // ── Emergency disarm recovery (three separate writes) ────────────────────
  const gus = as("gus");
  await admin((db) => set(ref(db, "users/gus/sessionState"), { isActive: true, endTime: Date.now() + HOUR, originDeviceId: PC }));
  // ── Web Guard 1.3.1 through a whole session (3 Dec: "Web Guard not detected" on PARROTTEST) ──────────
  // background.js: the users/{uid} listener (onValue, whole node), pulseHeartbeat (update extension_state with
  // last_seen = the browser's Date.now()), the keepAlive alarm (onlyOnce read of extension_state, then set
  // last_seen). The desktop calls Web Guard missing when last_seen is 60 s old (useExtensionPresence.ts).
  // Seeded like that account: exe names in blockedUrls, an android device row, every default removed.
  const lu = as("lu");
  const wgCalls = (label) => [
    [`Web Guard 1.3.1 ${label}: listener read of users/{uid}`, () => get(ref(lu, "users/lu"))],
    [`Web Guard 1.3.1 ${label}: keepAlive read of extension_state`, () => get(ref(lu, "users/lu/extension_state"))],
    [`Web Guard 1.3.1 ${label}: pulseHeartbeat update`, () =>
      update(ref(lu, "users/lu/extension_state"), { last_seen: Date.now(), version: "1.3.1", status: "online" })],
    [`Web Guard 1.3.1 ${label}: keepAlive set last_seen`, () => set(ref(lu, "users/lu/extension_state/last_seen"), Date.now())],
  ];
  await admin(async (db) => update(ref(db, "users/lu"), {
    blockedApps: { msedge_exe: "msedge.exe", spotify_exe: "spotify.exe" },
    customBlocks: { youtube_com: "youtube.com" }, removedDefaults: ["youtube.com", "reddit.com"],
    "devices/android-7036ec47-b74e-45be-a818-c43308b3d1c5": { platform: "android", name: "pixel", fcmToken: "t", fcmUpdatedAt: Date.now() },
  }));
  for (const [n, fn] of wgCalls("before a session")) await check(n, "pass", fn);
  now = Date.now();
  const luStart = start("lu", now, 25);
  luStart["users/lu/sessionState"] = { ...luStart["users/lu/sessionState"], blockedUrls: ["youtube.com", "msedge.exe", "spotify.exe"] };
  await check("1.3.1 start (lu, 25 min; exe names in blockedUrls)", "pass", () => update(ref(lu), luStart));
  for (const [n, fn] of wgCalls("10 s into a guarded session")) await check(n, "pass", fn);
  await check("1.3.1 bail-out (lu): set sessionState/bailoutEnd", "pass",
    () => set(ref(lu, "users/lu/sessionState/bailoutEnd"), Date.now() + 5 * MIN + 1_000));
  for (const [n, fn] of wgCalls("while the fuse burns")) await check(n, "pass", fn);
  await admin((db) => update(ref(db, "users/lu/sessionState"), { bailoutEnd: Date.now() - 1_000 }));
  for (const [n, fn] of wgCalls("after the fuse burned")) await check(n, "pass", fn);
  const luSeen = (await get(ref(lu, "users/lu/extension_state/last_seen"))).val();
  fact("Web Guard 1.3.1: the last heartbeat landed (last_seen is fresh, so the desktop sees Web Guard)",
    typeof luSeen === "number" && Date.now() - luSeen < 60_000, `last_seen=${luSeen}`);
  {
    const coverage = require("node:child_process").execFileSync("git", ["show", "v1.3.1:apps/desktop/src-tauri/src/coverage.rs"],
      { cwd: path.join(__dirname, "../.."), encoding: "utf8" });
    fact("1.3.1 browser lockdown decides coverage from local beats and windows only (no database input)",
      !/firebase|sessionState|extension_state|last_seen/.test(coverage) && coverage.includes("pub fn brand(instances: &[Instance], beats: &[Beat]"),
      "coverage.rs changed");
  }

  await check("1.3.1 disarm: update config{focusActive:false}", "pass", () => update(ref(gus, "users/gus/config"), { focusActive: false }));
  await check("1.3.1 disarm: update sessionState{isActive:false} (siblings kept)", "pass",
    () => update(ref(gus, "users/gus/sessionState"), { isActive: false }));
  await check("1.3.1 disarm: push EMERGENCY DISARM record (serverTimestamp)", "pass",
    () => push(ref(gus, "users/gus/sessionHistory"), { objective: "EMERGENCY DISARM", minutes: 0, timestamp: serverTimestamp(), status: "aborted" }));
  await check("1.3.1 disarm: a second disarm record (new push key)", "pass",
    () => push(ref(gus, "users/gus/sessionHistory"), { objective: "EMERGENCY DISARM", minutes: 0, timestamp: serverTimestamp(), status: "aborted" }));

  // ── Daily reset, device rows, config, profile ────────────────────────────
  const hal = as("hal");
  await check("1.3.1 heartbeat: first device row of the day", "pass",
    () => update(ref(hal, `users/hal/devices/${PC}`), { name: "Windows Desktop", minutesToday: increment(1), lastSync: Date.now() }));
  await check("1.3.1 heartbeat: a web browser row", "pass",
    () => update(ref(hal, "users/hal/devices/9a8b7c6d-1111-4222-8333-444455556666"), { name: "Web Browser", lastSync: Date.now() }));
  await check("1.3.1 daily reset: set devices null", "pass", () => set(ref(hal, "users/hal/devices"), null));
  await check("1.3.1 daily reset: update config{lastResetDate}", "pass",
    () => update(ref(hal, "users/hal/config"), { lastResetDate: day(Date.now()) }));
  await check("1.3.1 config: theme + accent", "pass",
    () => update(ref(hal, "users/hal/config"), { theme: "notebook", themeAccent: "sage" }));
  await check("1.3.1 config: baseline question", "pass",
    () => update(ref(hal, "users/hal/config"), { baselineHoursLost: 3, baselineAt: serverTimestamp() }));
  await check("1.3.1 config: study consent", "pass",
    () => set(ref(hal, "users/hal/config/study"), { consented: true, consentedAt: serverTimestamp(), v: 1 }));
  await check("1.3.1 config: follow-up answer", "pass",
    () => set(ref(hal, "users/hal/config/followupHoursLost"), { value: 2, askedAt: Date.now() - HOUR, answeredAt: serverTimestamp() }));
  await check("1.3.1 config: companion", "pass",
    () => update(ref(hal, "users/hal/config/companion"), { enabled: true, nudgeAfterMin: 60, quietStart: "22:00", quietEnd: "07:00", v: 1 }));
  await check("1.3.1 config: onboardingComplete / autostart / emailVerified", "pass",
    () => update(ref(hal, "users/hal/config"), { onboardingComplete: true, autostartEnabled: true, emailVerified: true }));
  await check("1.3.1 profile: public/userName", "pass",
    () => update(ref(hal), { "users/hal/public/userName": "HAL_9000" }));
  await check("1.3.1 pro waitlist (desktop)", "pass",
    () => set(ref(hal, "users/hal/proInterest"), { at: Date.now(), source: "desktop", notify: true, price: "S$3", features: ["deeper stats"], version: 1 }));

  // ── Clock skew: 1.3.1 stamps startedAt/endTime and record timestamps with the laptop's clock ──
  for (const [label, skew] of [["10 min fast", 10 * MIN], ["30 min fast", 30 * MIN], ["13 h fast (wrong time zone)", 13 * HOUR], ["2 h slow", -2 * HOUR]]) {
    const ivy = as("ivy");
    await admin((db) => set(ref(db, "users/ivy/sessionState"), null));
    const local = Date.now() + skew;
    await check(`skew ${label}: start (90 min preset)`, "pass", () => update(ref(ivy), start("ivy", local, 90)));
    await admin((db) => update(ref(db, "users/ivy/sessionState"), { endTime: Date.now() - MIN }));
    await check(`skew ${label}: end clear`, "pass", () => update(ref(ivy), endClear("ivy")));
    await check(`skew ${label}: flush with a laptop-clock timestamp`, "pass",
      () => update(ref(ivy), flush("ivy", { ended_at: local, minutes: 90, status: "completed", objective: "" }, false)));
  }

  // ── Android v0.2.0 / v0.3.0 (identical writes) ───────────────────────────
  const jo = as("jo");
  const end = Date.now() - HOUR;
  await check("android 0.2/0.3: androidSessionHistory completed", "pass",
    () => set(ref(jo, `users/jo/androidSessionHistory/android-${end}`), { minutes: 25, timestamp: end, status: "completed", reason: "complete", device: "android" }));
  await check("android 0.2/0.3: androidSessionHistory re-upload with a corrected reason (overwrite)", "pass",
    () => set(ref(jo, `users/jo/androidSessionHistory/android-${end}`), { minutes: 25, timestamp: end, status: "aborted", reason: "reboot-ended", device: "android" }));
  await check("android 0.2/0.3: androidSessionHistory bail-out", "pass",
    () => set(ref(jo, `users/jo/androidSessionHistory/android-${end + 1}`), { minutes: 0, timestamp: end + 1, status: "bailed-out", reason: "bailed-out", device: "android", bailedOut: true }));
  // 0.3.0 has schedules; an overnight one (22:00-06:00) completes with 480 credited minutes (Schedules.kt:17,45).
  await check("android 0.3.0: an 8-hour scheduled session's record (480 min)", "pass",
    () => set(ref(jo, `users/jo/androidSessionHistory/android-${end + 2}`), { minutes: 480, timestamp: end + 2, status: "completed", reason: "complete", device: "android" }));
  await check("android 0.3.0: a 24-hour scheduled session's record (1440 min)", "pass",
    () => set(ref(jo, `users/jo/androidSessionHistory/android-${end + 3}`), { minutes: 1440, timestamp: end + 3, status: "completed", reason: "complete", device: "android" }));

  // Overnight sessions: every client credits the whole session to the local date it ENDS (1.3.1:
  // useFocusSession.ts `new Date(record.ended_at).toLocaleDateString("en-CA")`; Android SharedHistory.day(endedAt)).
  // Nothing is split across midnight.
  fact("1.3.1 dates a session's minutes by the day it ends",
    ufs131.includes('const day = new Date(record.ended_at).toLocaleDateString("en-CA");'), "useFocusSession.ts flush changed");
  const midnight = new Date(); midnight.setHours(24, 0, 0, 0); // the coming local midnight
  const lateEnd = midnight.getTime() - 30 * 24 * HOUR + 60 * MIN; // 01:00, 30 days ago: started 22:40 the day before
  const lateRec = { ended_at: lateEnd, minutes: 140, status: "completed", objective: "overnight" };
  await check("1.3.1 overnight (22:40-01:00): the record + all 140 min on the END date", "pass",
    () => update(ref(jo), flush("jo", lateRec, false)));
  const endDay = (await get(ref(jo, `users/jo/history/${day(lateEnd)}`))).val();
  const startDay = (await get(ref(jo, `users/jo/history/${day(lateEnd - 140 * MIN)}`))).val();
  fact("overnight: the end date has all 140 minutes, the start date none", endDay === 140 && startDay === null,
    `end=${endDay} start=${startDay}`);
  const nightEnd = lateEnd + 24 * HOUR + 5 * HOUR; // 06:00 the next day
  await check("android (step 3) overnight schedule 22:00-06:00: shared record 480 + one day increment on the END date", "pass",
    () => update(ref(jo), {
      [`users/jo/sessionHistory/android-${nightEnd}`]: { objective: "", minutes: 480, timestamp: nightEnd, status: "completed", device: "android", sessionId: `android-${nightEnd}` },
      [`users/jo/history/${day(nightEnd)}`]: increment(480),
    }));
  await check("android shared: a 24 h schedule's record (1440) + its day", "pass",
    () => update(ref(jo), {
      [`users/jo/sessionHistory/android-${nightEnd + 1}`]: { objective: "", minutes: 1440, timestamp: nightEnd + 1, status: "completed", device: "android", sessionId: `android-${nightEnd + 1}` },
      [`users/jo/history/${day(nightEnd + 3 * 24 * HOUR)}`]: increment(1440),
    }));
  await check("android 0.2/0.3: Pro waitlist", "pass",
    () => set(ref(jo, "users/jo/proInterest"), { at: Date.now(), source: "android", features: ["day plan", "scheduled sessions"], price: "S$5", version: 1 }));
  const newbie = as("newbie", false);
  await check("android 0.2/0.3: registration (config + public + usernames, unverified)", "pass",
    () => update(ref(newbie), {
      "users/newbie/config": { userName: "NEWBIE", email: "newbie@example.com", createdAt: new Date().toISOString(), emailVerified: false, onboardingComplete: false, usernameSet: true, username: "newbie" },
      "users/newbie/public": { userName: "NEWBIE" },
      "usernames/newbie": "newbie",
    }));
  await check("android 0.2/0.3 + desktop: delete account (users/uid + owned usernames)", "pass",
    () => update(ref(newbie), { "users/newbie": null, "usernames/newbie": null }));

  // ── Mixed fleet: a phone's shared session (step 5) next to released clients ──
  // The phone writes the desktop-sync shape (sync.ts buildStartState) in a transaction, with server time.
  const PHONE = "android-6b1f4a52-2c0e-4d8e-9a41-0c5e3f7d9b21";
  const kim = as("kim");
  now = Date.now();
  const phoneSession = {
    isActive: true, guard: 2, v: 2, id: "android-9e2d7c10-55a3-4b8f-8f0e-2b6a1c4d3e5f",
    startedAt: now, endTime: now + 45 * MIN, lengthMs: 45 * MIN, kind: "manual", objective: "revise",
    blockedUrls: ["youtube.com", "instagram.com"], originDeviceId: PHONE,
  };
  await check("phone: registers its device row (platform android, fcm token, server time)", "pass",
    () => update(ref(kim, `users/kim/devices/${PHONE}`),
      { platform: "android", name: "pixel", fcmToken: "tok-kim", fcmUpdatedAt: serverTimestamp() }));
  await check("phone: starts a shared session (whole sessionState, as its transaction commits it)", "pass",
    () => set(ref(kim, "users/kim/sessionState"), phoneSession));
  await check("phone: then config/focusActive", "pass", () => set(ref(kim, "users/kim/config/focusActive"), true));
  await check("1.3.1 laptop during the phone's session: its start is refused (the freeze), not merged", "fail",
    () => update(ref(kim), start("kim", Date.now(), 25)));
  await check("1.3.1 laptop during the phone's session: its end clear is refused", "fail",
    () => update(ref(kim), endClear("kim")));
  await check("1.3.1 laptop during the phone's session: an emergency disarm's isActive:false is refused", "fail",
    () => update(ref(kim, "users/kim/sessionState"), { isActive: false }));
  const kimRec = { ended_at: Date.now() - 2 * MIN, minutes: 20, status: "completed", objective: "earlier" };
  await check("1.3.1 laptop during the phone's session: its own history flush (no clear: not its session) passes", "pass",
    () => update(ref(kim), flush("kim", kimRec, false)));
  await check("1.3.1 laptop during the phone's session: device heartbeat passes", "pass",
    () => update(ref(kim, `users/kim/devices/${PC}`), { name: "Windows PC", lastSync: Date.now() }));
  const kimState = (await get(ref(kim, "users/kim/sessionState"))).val();
  fact("the phone's session is untouched by the refused 1.3.1 writes",
    require("node:util").isDeepStrictEqual(kimState, phoneSession), JSON.stringify(kimState));
  await check("phone: bails out on its own session ({bailoutEnd: server+5 min, bailoutBy})", "pass",
    () => update(ref(kim, "users/kim/sessionState"), { bailoutEnd: Date.now() + 5 * MIN, bailoutBy: PHONE }));
  await check("1.3.1 laptop: daily reset (set devices null) still passes, and takes the phone's row with it", "pass",
    () => set(ref(kim, "users/kim/devices"), null));
  const phoneRow = (await get(ref(kim, `users/kim/devices/${PHONE}`))).val();
  fact("after a 1.3.1 daily reset the phone's fcm token is gone, so the phone must re-register (Android does)",
    phoneRow === null, JSON.stringify(phoneRow));

  // What the released clients' own code does with a session another device wrote: read from the tags, not retold.
  const { execFileSync } = require("node:child_process");
  const os = require("node:os");
  const repo = path.join(__dirname, "../..");
  const at = (rev, file) => execFileSync("git", ["show", `${rev}:${file}`], { cwd: repo, encoding: "utf8" });
  const ufs = at("v1.3.1", "apps/web/src/hooks/useFocusSession.ts");
  const guards = at("v1.3.1", "apps/web/src/hooks/sessionGuards.ts");
  const rust = at("v1.3.1", "apps/desktop/src-tauri/src/lib.rs");
  fact("1.3.1 mirror: another device's sessionState only reaches Rust as fromRemote (reads isActive, endTime, originDeviceId)",
    ufs.includes("if (data.originDeviceId === deviceId) return; // our own echo") && ufs.includes("fromRemote: true,"),
    "useFocusSession.ts mirror changed");
  fact("1.3.1 Rust: a remote arm is refused with Ok (no crash, nothing armed, so no laptop history for it)",
    rust.includes("(true, true) => EnforcementDecision::RefuseRemoteArm,") &&
      rust.includes('return Ok("Remote arm refused — not shown on this desktop".to_string());'),
    "lib.rs enforcement_decision changed");
  fact("1.3.1 Rust: a remote stop never ends the laptop's own armed session",
    rust.includes("(false, true) if focus_active => EnforcementDecision::IgnoreRemoteStop,"), "lib.rs changed");
  fact("1.3.1 re-arm, boot reconcile and flush clear act only on this PC's own sessionState",
    guards.includes("if (s.isActive !== true || s.originDeviceId !== deviceId) return null;") &&
      ufs.includes("if (s.originDeviceId !== deviceId) return;") &&
      ufs.includes("node?.isActive === true && node.originDeviceId === deviceId"),
    "an origin check changed");

  // 1.3.1 Web Guard (the extension), its real pure modules: it DOES block sites on a phone's guarded session.
  const wg = fs.mkdtempSync(path.join(os.tmpdir(), "v131-webguard-"));
  for (const f of ["sessionHold.js", "lockState.js"]) fs.writeFileSync(path.join(wg, f.replace(".js", ".mjs")), at("v1.3.1", `apps/extension/${f}`));
  const { pathToFileURL } = require("node:url");
  const { nextHold, holdUntil } = await import(pathToFileURL(path.join(wg, "sessionHold.mjs")).href);
  const { isLocked } = await import(pathToFileURL(path.join(wg, "lockState.mjs")).href);
  const t0 = phoneSession.startedAt;
  const hold = nextHold(null, { sessionState: phoneSession }, t0 + MIN);
  const lockAt = (t, h) => isLocked({ manualLock: false, focusActive: true, sessionEndTime: phoneSession.endTime,
    unlockExpiry: null, holdUntil: holdUntil(h) }, t);
  fact("1.3.1 Web Guard follows a phone's session: the laptop's browser is blocked until its endTime, then lifts",
    holdUntil(hold) === phoneSession.endTime && lockAt(t0 + 10 * MIN, hold) && !lockAt(phoneSession.endTime + 1, hold),
    JSON.stringify(hold));
  const fuseAt = t0 + 10 * MIN + 5 * MIN;
  const fused = nextHold(hold, { sessionState: { ...phoneSession, bailoutEnd: fuseAt, bailoutBy: PHONE } }, t0 + 10 * MIN);
  fact("1.3.1 Web Guard: the phone's bail-out fuse lifts the laptop browser's hold when it burns",
    holdUntil(fused) === fuseAt, JSON.stringify(fused));
  fs.rmSync(wg, { recursive: true, force: true });

  // Android 0.2.0 / 0.3.0 never read sessionState or focusActive: their only mention is CloudRules.kt's comment.
  for (const rev of ["android-v0.2.0", "ffaf2cb"]) {
    const hits = execFileSync("git", ["grep", "-n", "-E", "sessionState|focusActive", rev, "--", "apps/android/app/src/main"],
      { cwd: repo, encoding: "utf8" }).trim().split("\n");
    fact(`android ${rev === "ffaf2cb" ? "0.3.0" : "0.2.0"}: never reads a laptop's (or phone's) session, so it can't act on one`,
      hits.length === 1 && /CloudRules\.kt:\d+: \* Android writes ONLY/.test(hits[0]), hits.join(" | "));
  }

  // ── Not done by any released client (the new rules refuse these) ─────────
  await check("not a client path: rewriting an existing record (1.3.1 reads first and skips)", "fail",
    () => update(ref(dee), flush("dee", rec1, false)));
  await check("not a client path: lowering a day total (1.3.1 only increments)", "fail",
    () => set(ref(dee, `users/dee/history/${day(rec1.ended_at)}`), 1));
  const deeDay = (await get(ref(dee, `users/dee/history/${day(rec1.ended_at)}`))).val();
  fact("dee's day total is 37 (25 + 12), untouched by the refused writes", deeDay === 37, `history=${deeDay}`);

  await env.cleanup();
  let failed = 0;
  for (const r of results) {
    if (!r.ok) failed++;
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name}${r.ok ? "" : `\n        <- ${r.err}`}`);
  }
  console.log(`${results.length - failed}/${results.length} v131-compat checks behaved as expected`);
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
