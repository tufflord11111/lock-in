/**
 * desktop-sync: every write the desktop makes after the sync changes, against
 * the RTDB EMULATOR only (demo-lockin). Run against the rules that will be
 * deployed with RULES_FILE (the sync/paywall rules); the "pass" checks also
 * hold on the 1.3.1 rules, and the checks only the new rules can make are
 * skipped there (they look for sessionState/bailoutBy in the rules).
 *
 *  - start: a transaction on sessionState (guard 2, v 2, id, startedAt,
 *    lengthMs, kind, originDeviceId), then config/focusActive.
 *  - join: the session itself isn't rewritten; this PC's block list is added to
 *    its blockedUrls; focusActive true on a live session.
 *  - Bail out: { bailoutEnd, bailoutBy } in one update; once only.
 *  - history: sessionHistory with device "windows", sessionId, a server-time
 *    timestamp, and history/{day}; emergency disarm record with device.
 *  - devices/{id} heartbeat with platform "windows".
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, get, push, increment, serverTimestamp, runTransaction } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const NEW_RULES = RULES.includes("bailoutBy");
const results = [];
async function check(name, expect, fn, { newRulesOnly = false } = {}) {
  if (newRulesOnly && !NEW_RULES) {
    results.push({ ok: true, name: `${name} (skipped: not in these rules)`, expect });
    return;
  }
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
const PHONE = "android-k3j9x2q7"; // the shape of the phone's device ids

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
  /** sessionState as buildStartState (apps/web/src/hooks/sync.ts) writes it. */
  const startState = (over = {}) => {
    const startedAt = Date.now();
    return {
      isActive: true, guard: 2, v: 2, id: "3b2c1d0e-aaaa-4bbb-8ccc-123456789abc", startedAt,
      endTime: startedAt + 25 * MIN, lengthMs: 25 * MIN, kind: "manual", objective: "essay",
      blockedUrls: ["youtube.com", "discord.exe"], originDeviceId: LAPTOP, ...over,
    };
  };
  const phoneSession = (over = {}) => ({
    isActive: true, guard: 2, v: 2, id: "phone-session-1", startedAt: Date.now() - 5 * MIN,
    endTime: Date.now() + 30 * MIN, lengthMs: 35 * MIN, kind: "manual", objective: "revise",
    blockedUrls: [], originDeviceId: PHONE, ...over,
  });
  /** startTransactionUpdate: write unless a session is running. */
  const startTx = (db, uid, proposed) =>
    runTransaction(ref(db, `users/${uid}/sessionState`), (cur) => {
      const live = cur && cur.isActive === true && typeof cur.endTime === "number" && cur.endTime > Date.now()
        && !(typeof cur.bailoutEnd === "number" && cur.bailoutEnd <= Date.now());
      return live ? undefined : proposed;
    });

  // ── Start ──────────────────────────────────────────────────────────────────
  await seedUser("s1");
  const s1 = as("s1");
  await check("start: the transaction writes the v2 guarded session", "pass", async () => {
    const r = await startTx(s1, "s1", startState());
    if (!r.committed) throw new Error("transaction did not commit");
  });
  await check("start: focusActive after the commit", "pass", () => set(ref(s1, "users/s1/config/focusActive"), true));
  await check("start: over the previous session's end node", "pass", async () => {
    await env.withSecurityRulesDisabled((ctx) =>
      set(ref(ctx.database(), "users/s2/sessionState"), { isActive: false, originDeviceId: PHONE }));
    const r = await startTx(as("s2"), "s2", startState());
    if (!r.committed) throw new Error("transaction did not commit");
  });
  await check("start: lengthMs past 24 h 15 min is refused", "fail",
    () => set(ref(s1, "users/s1/sessionState/lengthMs"), 87_300_001), { newRulesOnly: true });
  await check("start: an unknown kind is refused", "fail",
    () => set(ref(as("s3"), "users/s3/sessionState"), startState({ kind: "auto" })), { newRulesOnly: true });
  await seedUser("p1");
  await check("start: the phone's shared start (android id, its list), then focusActive", "pass", async () => {
    const p1 = as("p1");
    const r = await startTx(p1, "p1", phoneSession({ startedAt: Date.now(), endTime: Date.now() + 45 * MIN, lengthMs: 45 * MIN, blockedUrls: ["youtube.com"] }));
    if (!r.committed) throw new Error("transaction did not commit");
    await set(ref(p1, "users/p1/config/focusActive"), true);
  });
  await check("join: the laptop joins the phone's shared start (adds its list)", "pass", () =>
    runTransaction(ref(as("p1"), "users/p1/sessionState/blockedUrls"), (cur) => [...(cur || []), "discord.exe"]));

  // ── Join ───────────────────────────────────────────────────────────────────
  await seedUser("j1", { sessionState: phoneSession() });
  const j1 = as("j1");
  await check("join: the transaction aborts over the phone's live session (nothing written)", "pass", async () => {
    const r = await startTx(j1, "j1", startState());
    if (r.committed) throw new Error("transaction overwrote a live session");
  });
  await check("join: focusActive true during the phone's session", "pass",
    () => set(ref(j1, "users/j1/config/focusActive"), true));
  await check("join: overwriting the phone's live session instead is refused", "fail",
    () => set(ref(j1, "users/j1/sessionState"), startState()));
  await check("join: this PC's block list added to the phone's live session (transaction on blockedUrls)", "pass", async () => {
    const laptopList = ["youtube.com", "reddit.com", "discord.exe"];
    const r = await runTransaction(ref(j1, "users/j1/sessionState/blockedUrls"), (cur) => {
      const have = Array.isArray(cur) ? cur : [];
      const add = laptopList.filter((u) => !have.includes(u));
      return add.length ? [...have, ...add] : undefined;
    });
    if (!r.committed) throw new Error("transaction did not commit");
  });

  // ── Shared Bail out ────────────────────────────────────────────────────────
  await check("bail out: bailoutEnd with bailoutBy in one update", "pass",
    () => update(ref(j1, "users/j1/sessionState"), { bailoutEnd: Date.now() + 5 * MIN, bailoutBy: LAPTOP }));
  await check("bail out: a second fuse on the same session is refused", "fail",
    () => update(ref(j1, "users/j1/sessionState"), { bailoutEnd: Date.now() + 6 * MIN, bailoutBy: PHONE }));
  await seedUser("b2", { sessionState: phoneSession() });
  await check("bail out: a bailoutBy over 64 characters is refused", "fail",
    () => update(ref(as("b2"), "users/b2/sessionState"), { bailoutEnd: Date.now() + 5 * MIN, bailoutBy: "x".repeat(65) }),
    { newRulesOnly: true });
  await seedUser("b3", { sessionState: phoneSession({ bailoutEnd: Date.now() - 1_000, bailoutBy: PHONE }) });
  await check("bail out: the end write after the fuse burned (the bailing device, or a follower)", "pass",
    () => update(ref(as("b3")), {
      "users/b3/sessionState": { isActive: false, originDeviceId: LAPTOP },
      "users/b3/config/focusActive": false,
    }));

  // ── Disarm recovery (useDisarmRecovery) ────────────────────────────────────
  // Its stop is a patch stamped with this PC's id (disarmClearPatch), so the
  // phone doesn't take it for the echo of its own write.
  await seedUser("d1", { sessionState: phoneSession({ startedAt: Date.now() - 40 * MIN, endTime: Date.now() - MIN }) });
  await check("disarm recovery: clears the phone's ended session with this PC's id", "pass", async () => {
    await update(ref(as("d1"), "users/d1/config"), { focusActive: false });
    await update(ref(as("d1"), "users/d1/sessionState"), { isActive: false, originDeviceId: LAPTOP, endReason: "disarmed" });
  });
  await seedUser("d2", { sessionState: phoneSession() });
  await check("disarm recovery: the same patch on the phone's live session is refused (freeze)", "fail",
    () => update(ref(as("d2"), "users/d2/sessionState"), { isActive: false, originDeviceId: LAPTOP, endReason: "disarmed" }));

  // ── History and devices ────────────────────────────────────────────────────
  await seedUser("h1");
  const h1 = as("h1");
  const day = new Date().toLocaleDateString("en-CA");
  const entry = (over = {}) => ({
    objective: "essay", minutes: 25, timestamp: Date.now(), status: "completed",
    device: "windows", sessionId: "3b2c1d0e-aaaa-4bbb-8ccc-123456789abc", ...over,
  });
  const key = `session-${Date.now()}`;
  await check("history: completed entry (device, sessionId) + history increment", "pass",
    () => update(ref(h1), { [`users/h1/sessionHistory/${key}`]: entry(), [`users/h1/history/${day}`]: increment(25) }));
  await check("history: the same entry again is refused (create-once)", "fail",
    () => update(ref(h1), { [`users/h1/sessionHistory/${key}`]: entry(), [`users/h1/history/${day}`]: increment(25) }),
    { newRulesOnly: true });
  await check("history: bailed-out entry with no sessionId", "pass",
    () => set(ref(h1, `users/h1/sessionHistory/session-${Date.now() + 1}`),
      { objective: "", minutes: 0, timestamp: Date.now(), status: "bailed-out", bailedOut: true, device: "windows" }));
  await check("history: emergency disarm record (push, server time, device)", "pass",
    () => push(ref(h1, "users/h1/sessionHistory"),
      { objective: "EMERGENCY DISARM", minutes: 0, timestamp: serverTimestamp(), status: "aborted", device: "windows" }));
  await check("history: a timestamp more than 24 h ahead is refused", "fail",
    () => set(ref(h1, `users/h1/sessionHistory/session-${Date.now() + 2}`), entry({ timestamp: Date.now() + 25 * 60 * MIN })),
    { newRulesOnly: true });
  await check("devices: heartbeat with platform windows", "pass",
    () => update(ref(h1, `users/h1/devices/${LAPTOP}`),
      { name: "Windows Desktop", platform: "windows", minutesToday: increment(1), lastSync: Date.now() }));
  await check("devices: an unknown platform is refused", "fail",
    () => update(ref(h1, `users/h1/devices/${LAPTOP}`), { platform: "mac" }), { newRulesOnly: true });

  // ── Cross-user ─────────────────────────────────────────────────────────────
  await check("cross-user: bob can't arm a fuse on alice's session", "fail",
    () => update(ref(as("bob"), "users/j1/sessionState"), { bailoutEnd: Date.now() + 5 * MIN, bailoutBy: LAPTOP }));
  await check("cross-user: bob can't start alice's session", "fail", () => startTx(as("bob"), "h1", startState()));

  let state = {};
  await env.withSecurityRulesDisabled(async (ctx) => {
    const v = async (p) => (await get(ref(ctx.database(), p))).val();
    state = {
      s1_v2: (await v("users/s1/sessionState/v")) === 2 && (await v("users/s1/config/focusActive")) === true,
      j1_still_phone: (await v("users/j1/sessionState/originDeviceId")) === PHONE,
      j1_blockedUrls: await v("users/j1/sessionState/blockedUrls"),
      j1_bailoutBy: await v("users/j1/sessionState/bailoutBy"),
    };
  });
  await env.cleanup();

  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results)
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  console.log("\nstate after run:", JSON.stringify(state));
  const want = { s1_v2: true, j1_still_phone: true, j1_bailoutBy: LAPTOP, j1_blockedUrls: ["youtube.com", "reddit.com", "discord.exe"] };
  const stateBad = Object.entries(want).filter(([k, val]) => JSON.stringify(state[k]) !== JSON.stringify(val));
  for (const [k, val] of stateBad) console.log(`STATE FAIL  ${k}: ${JSON.stringify(state[k])}, expected ${JSON.stringify(val)}`);
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} desktop-sync checks behaved as expected (${NEW_RULES ? "sync rules" : "1.3.1 rules: new-rules checks skipped"}); state ${stateBad.length ? "WRONG" : "ok"}`);
  process.exit(failed || stateBad.length ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
