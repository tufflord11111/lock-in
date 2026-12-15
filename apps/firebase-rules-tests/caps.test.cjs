/**
 * 1.3.2 hardening: upper bound on a history entry's minutes. EMULATOR only
 * (demo-lockin can never reach production).
 *
 *   sessionHistory/$entry/minutes        <= 300  (desktop's MAX_SESSION_MINUTES 240 + 60;
 *                                                 Android's shared writes are <= 180)
 *   androidSessionHistory/$entry/minutes <= 240  (Android's longest preset 180 + 60)
 *   either, tagged device "android"      <= 1440 (Android schedules run up to 24 h, overnight included)
 *   history/$date                         <= 1440 (a day has 1440 minutes)
 *
 * Every client writes one entry at a time (a push, a set on {key}, or one
 * {key} inside a multi-path update). The only parent-level write is Delete
 * Account (users/$uid = null + usernames/*), and .validate never runs on data
 * being deleted, so stored records over the cap can't block it; checked below.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, push, get, serverTimestamp } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const PROJECT = "demo-lockin";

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

(async () => {
  const env = await initializeTestEnvironment({
    projectId: PROJECT,
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });
  const uid = "capUser";
  const db = env.authenticatedContext(uid).database();
  const desk = (minutes) => ({ objective: "study", minutes, timestamp: serverTimestamp(), status: "completed" });
  const andr = (minutes) => ({ minutes, timestamp: Date.now(), status: "completed", reason: "finished", device: "android" });
  let n = 0;
  const sh = () => `users/${uid}/sessionHistory/k${++n}`;
  const ash = () => `users/${uid}/androidSessionHistory/a${++n}`;

  // ── sessionHistory (cap 300) ──────────────────────────────────────────────
  await check("sessionHistory: 90 min (desktop preset max) passes", "pass", () => set(ref(db, sh()), desk(90)));
  await check("sessionHistory: 240 min (desktop MAX_SESSION_MINUTES) passes", "pass", () => set(ref(db, sh()), desk(240)));
  await check("sessionHistory: 180 min (Android shared write max) passes", "pass", () => set(ref(db, sh()), desk(180)));
  await check("sessionHistory: 300 min (the cap) passes", "pass", () => set(ref(db, sh()), desk(300)));
  await check("sessionHistory: 301 min (cap + 1) is rejected", "fail", () => set(ref(db, sh()), desk(301)));
  await check("sessionHistory: -1 min is rejected", "fail", () => set(ref(db, sh()), desk(-1)));
  await check("sessionHistory: '90' (string) is rejected", "fail", () => set(ref(db, sh()), desk("90")));
  await check("sessionHistory: desktop end-session multi-path update at 240 passes", "pass", () =>
    update(ref(db), { [sh()]: desk(240), [`users/${uid}/history/2026-12-03`]: 240 }));
  await check("sessionHistory: desktop end-session multi-path update at 301 is rejected", "fail", () =>
    update(ref(db), { [sh()]: desk(301), [`users/${uid}/history/2026-12-04`]: 301 }));
  await check("sessionHistory: disarm-recovery push at 0 min passes", "pass", () =>
    push(ref(db, `users/${uid}/sessionHistory`), { objective: "EMERGENCY DISARM", minutes: 0, timestamp: serverTimestamp(), status: "aborted" }));

  // ── androidSessionHistory (cap 240) ───────────────────────────────────────
  await check("androidSessionHistory: 180 min (Android preset max) passes", "pass", () => set(ref(db, ash()), andr(180)));
  await check("androidSessionHistory: 240 min (the cap) passes", "pass", () => set(ref(db, ash()), andr(240)));
  await check("androidSessionHistory: 241 min tagged android passes (the android cap is 1440)", "pass", () => set(ref(db, ash()), andr(241)));
  await check("androidSessionHistory: -1 min is rejected", "fail", () => set(ref(db, ash()), andr(-1)));
  await check("androidSessionHistory: '180' (string) is rejected", "fail", () => set(ref(db, ash()), andr("180")));

  // ── Android-tagged records: up to 1440 (a 24 h schedule) ─────────────────
  const shA = (minutes, device = "android") => ({ ...desk(minutes), device, sessionId: `android-s${n}` });
  await check("sessionHistory device android: 480 min (22:00-06:00 schedule) passes", "pass", () => set(ref(db, sh()), shA(480)));
  await check("sessionHistory device android: 1440 min (24 h schedule) passes", "pass", () => set(ref(db, sh()), shA(1440)));
  await check("sessionHistory device android: 1441 min is rejected", "fail", () => set(ref(db, sh()), shA(1441)));
  await check("sessionHistory device windows: 301 min is still rejected", "fail", () => set(ref(db, sh()), shA(301, "windows")));
  await check("sessionHistory device web: 301 min is still rejected", "fail", () => set(ref(db, sh()), shA(301, "web")));
  await check("sessionHistory untagged (1.3.1): 301 min is still rejected", "fail", () => set(ref(db, sh()), desk(301)));
  await check("androidSessionHistory device android: 480 min passes", "pass", () => set(ref(db, ash()), andr(480)));
  await check("androidSessionHistory device android: 1440 min passes", "pass", () => set(ref(db, ash()), andr(1440)));
  await check("androidSessionHistory device android: 1441 min is rejected", "fail", () => set(ref(db, ash()), andr(1441)));
  await check("androidSessionHistory untagged: 241 min is still rejected", "fail", () => {
    const { device, ...rest } = andr(241);
    return set(ref(db, ash()), rest);
  });
  await check("androidSessionHistory device 'ANDROID' (not exact): 241 min is rejected", "fail", () =>
    set(ref(db, ash()), { ...andr(241), device: "ANDROID" }));

  // ── history/$date: at most 1440 per day ───────────────────────────────────
  const dayPath = `users/${uid}/history/2026-12-10`;
  await check("history: an android shared write of 480 min + its day increment passes", "pass", () =>
    update(ref(db), { [sh()]: shA(480), [dayPath]: 480 }));
  await check("history: the day reaching exactly 1440 passes", "pass", () => set(ref(db, dayPath), 1440));
  await check("history: the day going past 1440 is rejected", "fail", () => set(ref(db, dayPath), 1441));
  await check("history: a fresh day of 1441 is rejected", "fail", () => set(ref(db, `users/${uid}/history/2026-12-11`), 1441));
  await check("history: a record whose day increment would pass 1440 is refused as a whole", "fail", () =>
    update(ref(db), { [sh()]: shA(10), [dayPath]: 1450 }));

  // ── Stored records over the cap don't block anything ─────────────────────
  const victim = "capDelete";
  await env.withSecurityRulesDisabled(async (ctx) => {
    await set(ref(ctx.database(), `users/${victim}`), {
      sessionHistory: { old1: { minutes: 999, status: "completed" } },
      androidSessionHistory: { olda: { minutes: 999, status: "completed" } },
      config: { focusActive: false },
    });
    await set(ref(ctx.database(), "usernames/capdelete"), victim);
    await set(ref(ctx.database(), "usernames/capdelete2"), victim);
  });
  const vdb = env.authenticatedContext(victim).database();
  await check("stored 999-min records: a new 90-min entry beside them still passes", "pass", () =>
    update(ref(vdb), { [`users/${victim}/sessionHistory/new1`]: desk(90) }));
  await check("stored 999-min records: Delete Account (users/$uid = null + usernames/*) passes", "pass", () =>
    update(ref(vdb), { [`users/${victim}`]: null, "usernames/capdelete": null, "usernames/capdelete2": null }));

  let gone = false;
  await env.withSecurityRulesDisabled(async (ctx) => {
    const u = await get(ref(ctx.database(), `users/${victim}`));
    const h = await get(ref(ctx.database(), "usernames/capdelete"));
    gone = !u.exists() && !h.exists();
  });

  await env.cleanup();
  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} caps checks behaved as expected; state ${gone ? "ok" : "WRONG"}`);
  process.exit(failed || !gone ? 1 : 0);
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
