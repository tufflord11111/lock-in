/**
 * Honest minutes (desktop side of Android 0.6), against the RTDB EMULATOR only
 * (demo-lockin):
 *
 *  - devices/{id}/lastSeen: the server's time only (serverTimestamp), and
 *    kind android | windows | web. Written with the 60 s heartbeat and at a
 *    session's start and end; allowed while a guarded session runs; the
 *    daily reset leaves both alone.
 *  - sessionDevices/{sessionId}/{deviceId} = { lockedMinutes, from, to }: made
 *    only for the account's running session (so a PC offline throughout
 *    can't add one later), from fixed once made, to and lockedMinutes only
 *    grow, lockedMinutes whole and within from..to, to not in the future.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, get, increment, serverTimestamp } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const results = [];
const stateBadExtra = [];
async function check(name, expect, fn) {
  try {
    if (expect === "pass") await assertSucceeds(fn());
    else await assertFails(fn());
    results.push({ ok: true, name, expect });
  } catch (e) {
    results.push({ ok: false, name, expect, err: String(e?.message ?? e).slice(0, 160) });
  }
}

const MIN = 60_000;
const LAPTOP = "0f8fad5b-d9cb-469f-a165-70867728950e";
const PHONE = "android-k3j9x2q7";

(async () => {
  const env = await initializeTestEnvironment({
    projectId: "demo-lockin",
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });
  const cfg = (name, extra = {}) => ({
    userName: name.toUpperCase(), email: `${name}@example.com`, createdAt: new Date().toISOString(),
    emailVerified: true, onboardingComplete: true, usernameSet: true, username: name, ...extra,
  });
  const seedUser = async (uid, { sessionState = null, extra = {} } = {}) =>
    env.withSecurityRulesDisabled(async (ctx) => {
      await set(ref(ctx.database(), `users/${uid}`), {
        config: cfg(uid, { focusActive: sessionState?.isActive === true }),
        ...(sessionState ? { sessionState } : {}),
        ...extra,
      });
    });
  const as = (uid) => env.authenticatedContext(uid, { email_verified: true }).database();
  /** A live guarded session (guard 2: the rules freeze it to its end). */
  const liveSession = (over = {}) => {
    const startedAt = Date.now() - 10 * MIN;
    return {
      isActive: true, guard: 2, v: 2, id: "3b2c1d0e-aaaa-4bbb-8ccc-123456789abc", startedAt,
      endTime: startedAt + 40 * MIN, lengthMs: 40 * MIN, kind: "manual", objective: "essay",
      blockedUrls: ["youtube.com"], originDeviceId: LAPTOP, ...over,
    };
  };

  // ── 1. Heartbeat: devices/{id}/lastSeen and kind ────────────────────────────
  await seedUser("hb");
  const hb = as("hb");
  const dev = (id = LAPTOP) => ref(hb, `users/hb/devices/${id}`);
  await check("heartbeat: lastSeen (server time) and kind windows", "pass",
    () => update(dev(), { lastSeen: serverTimestamp(), kind: "windows" }));
  await check("heartbeat: the whole 60 s tick (name, platform, minutes, lastSync, lastSeen, kind)", "pass",
    () => update(dev(), {
      name: "Windows Desktop", platform: "windows", minutesToday: increment(1),
      minutesDate: "2026-12-10", lastSync: Date.now(), lastSeen: serverTimestamp(), kind: "windows",
    }));
  await check("heartbeat: the phone's own (kind android)", "pass",
    () => update(dev(PHONE), { lastSeen: serverTimestamp(), kind: "android" }));
  await check("heartbeat: kind web (the same UI in a browser)", "pass",
    () => update(dev("web-1"), { lastSeen: serverTimestamp(), kind: "web" }));
  await check("heartbeat: lastSeen from the PC's clock is refused (only the server's now)", "fail",
    () => update(dev(), { lastSeen: Date.now() }));
  await check("heartbeat: lastSeen in the future is refused", "fail",
    () => update(dev(), { lastSeen: Date.now() + 10 * MIN }));
  await check("heartbeat: lastSeen as a string is refused", "fail",
    () => update(dev(), { lastSeen: "now" }));
  await check("heartbeat: an unknown kind is refused", "fail",
    () => update(dev(), { kind: "mac" }));
  await check("heartbeat: kind as a number is refused", "fail",
    () => update(dev(), { kind: 1 }));
  await check("heartbeat: a device id over 64 characters is refused", "fail",
    () => update(dev("x".repeat(65)), { lastSeen: serverTimestamp(), kind: "windows" }));
  await check("heartbeat: another account can't write it", "fail",
    () => update(ref(as("intruder"), `users/hb/devices/${LAPTOP}`), { lastSeen: serverTimestamp(), kind: "windows" }));
  await check("heartbeat: another account can't read it", "fail",
    () => get(ref(as("intruder"), `users/hb/devices/${LAPTOP}/lastSeen`)));
  await check("daily reset: this device's minutes only (lastSeen and kind stay)", "pass",
    () => update(dev(), { minutesToday: 0, minutesDate: "2026-12-11" }));

  await seedUser("hbs", { sessionState: liveSession() });
  await check("heartbeat: allowed while a guarded session runs", "pass",
    () => update(ref(as("hbs"), `users/hbs/devices/${LAPTOP}`), { lastSeen: serverTimestamp(), kind: "windows" }));

  // ── 2. Locked minutes: sessionDevices/{sessionId}/{deviceId} ─────────────────
  const own = liveSession();
  await seedUser("sd", { sessionState: own });
  const sd = as("sd");
  const row = (dev = LAPTOP, sid = own.id) => ref(sd, `users/sd/sessionDevices/${sid}/${dev}`);
  const from = own.startedAt + 3_000;
  await check("locked: this PC's row for the running session (own)", "pass",
    () => set(row(), { from, to: Date.now(), lockedMinutes: 9 }));
  await check("locked: the 60 s update (same from, later to, more minutes)", "pass",
    () => set(row(), { from, to: Date.now() + 1_000, lockedMinutes: 9 }));
  await check("locked: update of to and lockedMinutes alone", "pass",
    () => update(row(), { to: Date.now() + 2_000, lockedMinutes: 10 }));
  await check("locked: from can't move once made", "fail",
    () => update(row(), { from: from + 1_000 }));
  await check("locked: lockedMinutes can't go down", "fail",
    () => update(row(), { lockedMinutes: 4 }));
  await check("locked: to can't go back", "fail",
    () => update(row(), { to: from + MIN }));
  await check("locked: no more minutes than from..to holds", "fail",
    () => update(row(), { lockedMinutes: 30 }));
  await check("locked: whole minutes only", "fail",
    () => update(row(), { lockedMinutes: 10.5 }));
  await check("locked: to in the future is refused", "fail",
    () => update(row(), { to: Date.now() + 10 * MIN }));
  await check("locked: no other fields", "fail",
    () => update(row(), { name: "laptop" }));
  await check("locked: a new row needs all three", "fail",
    () => set(row("pc-2"), { from, lockedMinutes: 1 }));
  await check("locked: a negative count is refused", "fail",
    () => set(row("pc-3"), { from, to: Date.now(), lockedMinutes: -1 }));
  await check("locked: to before from is refused", "fail",
    () => set(row("pc-4"), { from, to: from - 1, lockedMinutes: 0 }));
  await check("locked: from before the session started is refused", "fail",
    () => set(row("pc-5"), { from: own.startedAt - 10 * MIN, to: Date.now(), lockedMinutes: 1 }));
  await check("locked: no row for a session that isn't the running one", "fail",
    () => set(row(LAPTOP, "some-other-session"), { from, to: Date.now(), lockedMinutes: 1 }));
  await check("locked: another account can't write it", "fail",
    () => set(ref(as("intruder"), `users/sd/sessionDevices/${own.id}/pc-6`), { from, to: Date.now(), lockedMinutes: 1 }));
  await check("locked: another account can't read it", "fail",
    () => get(ref(as("intruder"), `users/sd/sessionDevices/${own.id}`)));

  // A session followed from the phone: the PC's row sits beside the phone's.
  const phone = liveSession({ id: "phone-session-1", originDeviceId: PHONE });
  await seedUser("sf", { sessionState: phone });
  await check("locked: a followed session's row (the phone started it)", "pass",
    () => set(ref(as("sf"), `users/sf/sessionDevices/phone-session-1/${LAPTOP}`), { from: phone.startedAt + MIN, to: Date.now(), lockedMinutes: 8 }));

  // The session ends. The existing row takes its last word; a PC that never
  // wrote one (offline throughout) can't add one now.
  await env.withSecurityRulesDisabled((ctx) => update(ref(ctx.database(), "users/sd/sessionState"), { isActive: false }));
  await check("locked: after the end, the existing row's final update", "pass",
    () => update(row(), { to: Date.now() + 3_000, lockedMinutes: 10 }));
  await check("locked: after the end, a PC that was offline throughout can't add a row", "fail",
    () => set(row("pc-offline"), { from, to: Date.now(), lockedMinutes: 20 }));

  let state = {};
  await env.withSecurityRulesDisabled(async (ctx) => {
    const v = async (p) => (await get(ref(ctx.database(), p))).val();
    const laptop = await v(`users/hb/devices/${LAPTOP}`);
    state = {
      hb_lastSeen_server: typeof laptop?.lastSeen === "number" && Math.abs(laptop.lastSeen - Date.now()) < MIN,
      hb_kind: laptop?.kind,
      hb_reset_kept: laptop?.minutesToday === 0 && laptop?.minutesDate === "2026-12-11",
      hbs_still_live: (await v("users/hbs/sessionState/isActive")) === true,
      sd_row: await v(`users/sd/sessionDevices/${own.id}/${LAPTOP}`),
      sd_rows: Object.keys((await v(`users/sd/sessionDevices/${own.id}`)) ?? {}),
      sf_row_minutes: await v(`users/sf/sessionDevices/phone-session-1/${LAPTOP}/lockedMinutes`),
      sf_still_live: (await v("users/sf/sessionState/isActive")) === true,
    };
  });
  await env.cleanup();

  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results)
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  console.log("\nstate after run:", JSON.stringify(state));
  const want = {
    hb_lastSeen_server: true, hb_kind: "windows", hb_reset_kept: true, hbs_still_live: true,
    sd_rows: [LAPTOP], sf_row_minutes: 8, sf_still_live: true,
  };
  if (!(state.sd_row?.from === from && state.sd_row?.lockedMinutes === 10 && state.sd_row?.to > from + 9 * MIN)) stateBadExtra.push(`sd_row ${JSON.stringify(state.sd_row)}`);
  for (const s of stateBadExtra) console.log(`STATE FAIL  ${s}`);
  const stateBad = [...stateBadExtra.map((s) => [s]), ...Object.entries(want).filter(([k, val]) => JSON.stringify(state[k]) !== JSON.stringify(val))];
  for (const [k, val] of stateBad.filter(([k]) => k in want)) console.log(`STATE FAIL  ${k}: ${JSON.stringify(state[k])}, expected ${JSON.stringify(val)}`);
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} honest-minutes checks behaved as expected; state ${stateBad.length ? "WRONG" : "ok"}`);
  process.exit(failed || stateBad.length ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
