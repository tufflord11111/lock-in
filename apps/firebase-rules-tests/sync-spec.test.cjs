/**
 * docs/sync/SYNC_SPEC.md against database.rules.json, on the RTDB EMULATOR only (project demo-lockin): the owner reads
 * and writes their own data, friends read only presence and pack (and the public username), strangers nothing else.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, get, remove, serverTimestamp, query, orderByChild, startAt } = require("firebase/database");

const root = path.join(__dirname, "../..");
const RULES = fs.readFileSync(process.env.RULES_FILE || path.join(root, "database.rules.json"), "utf8").replace(/^﻿/, "");
const results = [];
async function check(name, expect, fn) {
  try {
    if (expect === "pass") await assertSucceeds(fn());
    else await assertFails(fn());
    results.push({ ok: true, name });
  } catch (e) {
    results.push({ ok: false, name, err: String(e?.message ?? e).slice(0, 160) });
  }
}

(async () => {
  const lf = (s) => s.replace(/\r\n/g, "\n").replace(/^﻿/, "");
  const merged = fs.readFileSync(path.join(root, "docs/sync/database.rules.merged.json"), "utf8");
  results.push({ ok: lf(merged) === lf(fs.readFileSync(path.join(root, "database.rules.json"), "utf8")), name: "docs/sync/database.rules.merged.json is the same file" });

  const env = await initializeTestEnvironment({ projectId: "demo-lockin", database: { rules: RULES, host: "127.0.0.1", port: 9000 } });
  await env.clearDatabase();
  await env.withSecurityRulesDisabled(async (ctx) => {
    for (const uid of ["ana", "bo", "cy"]) await set(ref(ctx.database(), `users/${uid}`), { config: { userName: uid }, public: { userName: uid } });
    // Bo is Ana's friend (Ana added Bo); Cy is a stranger to her.
    await set(ref(ctx.database(), "users/ana/friends/bo"), true);
    await set(ref(ctx.database(), "entitlements/ana"), { active: true, source: "play" });
  });
  const as = (uid) => env.authenticatedContext(uid, { email_verified: true }).database();
  const [ana, bo, cy, anon] = [as("ana"), as("bo"), as("cy"), env.unauthenticatedContext().database()];
  const at = (p) => ref(ana, `users/ana/${p}`);
  const now = Date.now();
  const PHONE = "android-5f0c1b9e-8a1d-4f9b-9d3e-2c7a6b5e4d3c";
  const PC = "0d9f8e7a-1b2c-4d3e-8f4a-5b6c7d8e9f0a";
  const long = (n) => "x".repeat(n);

  // 1. Session history.
  const rec = { sessionId: "android-s1", deviceId: PHONE, device: "android", kind: "scheduled", schedule: "night", minutes: 509, timestamp: now, status: "completed", objective: "" };
  const pc = { ...rec, sessionId: "pc-s1", deviceId: PC, device: "windows", kind: "manual", schedule: null, minutes: 50, objective: long(500) };
  await check("history: the phone's record", "pass", () => set(at("sessionHistory/android-1"), rec));
  await check("history: the laptop's record", "pass", () => set(at("sessionHistory/session-1"), pc));
  await check("history: one from before the spec, without deviceId or kind", "pass", () =>
    set(at("sessionHistory/session-2"), { objective: "", minutes: 25, timestamp: now, status: "completed", device: "windows" }));
  await check("history: written once", "fail", () => set(at("sessionHistory/android-1"), { ...rec, minutes: 600 }));
  let n = 10;
  for (const [name, bad] of [["kind", { kind: "other" }], ["a schedule's typed name", { schedule: "My night" }], ["a long deviceId", { deviceId: long(65) }], ["a long objective", { objective: long(501) }], ["a long status", { status: long(33) }]]) {
    await check(`history refuses ${name}`, "fail", () => set(at(`sessionHistory/session-${n++}`), { ...pc, ...bad }));
  }
  await check("history: the last 400 days by timestamp", "pass", () => get(query(at("sessionHistory"), orderByChild("timestamp"), startAt(now - 1))));

  // 4. Schedules.
  const sched = { days: "12345", startMin: 1350, endMin: 420, enabled: true, deviceId: PHONE, updatedAt: serverTimestamp() };
  await check("schedules: the phone's row", "pass", () => set(at("schedules/6b5e4d3c-first-run-night"), sched));
  await check("schedules: changed", "pass", () => update(ref(ana), { "users/ana/schedules/6b5e4d3c-first-run-night": { ...sched, enabled: false } }));
  for (const [name, bad] of [
    ["no days", { days: "" }], ["day 8", { days: "18" }], ["1440", { endMin: 1440 }], ["a half minute", { startMin: 1.5 }],
    ["text for enabled", { enabled: "yes" }], ["anything typed", { name: "Night" }], ["its own clock", { updatedAt: 1 }], ["no deviceId", { deviceId: null }],
  ]) await check(`schedules refuses ${name}`, "fail", () => set(at("schedules/x"), { ...sched, ...bad }));
  await check("schedules: deleted", "pass", () => remove(at("schedules/6b5e4d3c-first-run-night")));
  await check("schedules: put back for the reads below", "pass", () => set(at("schedules/s"), sched));

  // 5. Presence, a row per device, beside what desktop 1.3.x writes.
  await check("presence: the phone's row", "pass", () => set(at(`presence/${PHONE}`), { state: "locked-in", lastChanged: now - 60_000 }));
  await check("presence: the laptop's row, by the server's clock", "pass", () => set(at(`presence/${PC}`), { state: "online", lastChanged: serverTimestamp() }));
  await check("presence: the laptop clears the old fields", "pass", () => update(at("presence"), { state: null, lastChanged: null }));
  for (const [name, bad] of [["another state", { state: "bored" }], ["anything more", { app: "TikTok" }], ["no time", { lastChanged: null }], ["tomorrow", { lastChanged: now + 86_400_000 }]]) {
    await check(`presence refuses ${name}`, "fail", () => set(at(`presence/${PC}`), { state: "online", lastChanged: now, ...bad }));
  }
  await check("presence: desktop 1.3.x still writes the whole node", "pass", () => set(at("presence"), { state: "online", lastChanged: serverTimestamp() }));
  await check("presence: and the phone puts its row back beside it", "pass", () => set(at(`presence/${PHONE}`), { state: "locked-in", lastChanged: now - 60_000 }));

  // 6 and 7. Pack and shared settings.
  await check("pack: the week", "pass", () => set(at("pack"), { week: "2026-12-14", minutes: 559 }));
  for (const g of [3, 5, 7]) await check(`weekly goal ${g}`, "pass", () => set(at("config/weeklyGoal"), g));
  for (const g of [0, 4, 50, "5"]) await check(`weekly goal refuses ${JSON.stringify(g)}`, "fail", () => set(at("config/weeklyGoal"), g));
  // A lower goal waiting for its Monday (SYNC_SPEC 7): {goal: 0 for None | 3 | 5 | 7, from: "YYYY-MM-DD"}, as one update with the goal.
  for (const g of [0, 3, 5, 7]) await check(`waiting goal ${g}`, "pass", () => set(at("config/weeklyGoalNext"), { goal: g, from: "2026-12-21" }));
  await check("raising writes the goal and deletes the waiting one in one update", "pass", () =>
    update(at("config"), { weeklyGoal: 7, weeklyGoalNext: null })
  );
  await check("lowering leaves the goal and writes the waiting one", "pass", () =>
    update(at("config"), { weeklyGoalNext: { goal: 3, from: "2026-12-28" } })
  );
  for (const [why, v] of [
    ["goal 4", { goal: 4, from: "2026-12-21" }],
    ["goal as text", { goal: "3", from: "2026-12-21" }],
    ["no from", { goal: 3 }],
    ["no goal", { from: "2026-12-21" }],
    ["from not a date", { goal: 3, from: "monday" }],
    ["from with a time", { goal: 3, from: "2026-12-21T00:00" }],
    ["month 13", { goal: 3, from: "2026-13-01" }],
    ["from as a number", { goal: 3, from: 20261221 }],
    ["an extra field", { goal: 3, from: "2026-12-21", by: "x" }],
    ["a bare number", 3],
  ])
    await check(`waiting goal refuses ${why}`, "fail", () => set(at("config/weeklyGoalNext"), v));
  await check("nothing waiting: deleting it is allowed", "pass", () => remove(at("config/weeklyGoalNext")));
  await check("waiting goal refuses half of one (goal without from)", "fail", () => set(at("config/weeklyGoalNext/goal"), 5));
  await check("a friend can't write the waiting goal", "fail", () => set(ref(bo, "users/ana/config/weeklyGoalNext"), { goal: 3, from: "2026-12-21" }));
  await check("parrot off", "pass", () => update(at("config/companion"), { enabled: false, v: 1 }));

  // Limits on what people type.
  await check("a blocked site", "pass", () => set(at("customBlocks/youtube_com"), "youtube.com"));
  await check("a blocked app", "pass", () => set(at("blockedApps/steam_exe"), "steam.exe"));
  await check("the removed defaults, a list", "pass", () => set(at("removedDefaults"), ["youtube.com", "reddit.com"]));
  for (const [p, v] of [["customBlocks/x", long(2049)], ["permanentBlocks/x", long(2049)], ["blockedApps/x", long(261)], ["permanentExe/x", long(261)], ["settings/calendarUrl", long(2049)], ["removedDefaults", [long(2049)]], ["config/userName", long(65)]]) {
    await check(`too long for ${p}`, "fail", () => set(at(p), v));
  }

  // Who reads what.
  const all = ["config", "sessionHistory", "history", "schedules", "sessionState", "sessionDevices", "devices", "friends", "customBlocks", "blockedApps", "permanentBlocks", "settings", "androidSessionHistory"];
  for (const p of [...all, "presence", "pack"]) await check(`the owner reads ${p}`, "pass", () => get(at(p)));
  for (const p of ["presence", "pack", "public"]) await check(`a friend reads ${p}`, "pass", () => get(ref(bo, `users/ana/${p}`)));
  for (const p of [...all, ""]) await check(`a friend can't read ${p || "the whole account"}`, "fail", () => get(ref(bo, `users/ana/${p}`)));
  for (const p of [...all, "presence", "pack", ""]) await check(`a stranger can't read ${p || "the whole account"}`, "fail", () => get(ref(cy, `users/ana/${p}`)));
  for (const p of ["presence", "pack", "public", "schedules"]) await check(`signed out can't read ${p}`, "fail", () => get(ref(anon, `users/ana/${p}`)));
  for (const [who, db] of [["a friend", bo], ["a stranger", cy]]) {
    await check(`${who} can't write presence`, "fail", () => set(ref(db, `users/ana/presence/${PC}`), { state: "offline", lastChanged: now }));
    await check(`${who} can't write pack`, "fail", () => set(ref(db, "users/ana/pack"), { week: "2026-12-14", minutes: 0 }));
    await check(`${who} can't write schedules`, "fail", () => set(ref(db, "users/ana/schedules/s"), sched));
    await check(`${who} can't write config`, "fail", () => set(ref(db, "users/ana/config/weeklyGoal"), 3));
    await check(`${who} can't read Pro`, "fail", () => get(ref(db, "entitlements/ana")));
  }

  // 8. Pro: read by its owner, written by no one; the switch is public.
  await check("the owner reads Pro", "pass", () => get(ref(ana, "entitlements/ana")));
  await check("the owner can't write Pro", "fail", () => set(ref(ana, "entitlements/ana/active"), true));
  await check("the paywall switch reads signed out", "pass", () => get(ref(anon, "config/paywall/enabled")));
  await check("no one writes it", "fail", () => set(ref(ana, "config/paywall/enabled"), false));

  // Deleting the account still goes through whole, and nothing grows back after it.
  await check("delete the account", "pass", () => remove(ref(ana, "users/ana")));
  for (const [p, v] of [["schedules/s", sched], ["pack", { week: "2026-12-14", minutes: 1 }], [`presence/${PHONE}`, { state: "offline", lastChanged: now }]]) {
    await check(`${p} can't come back after it`, "fail", () => set(at(p), v));
  }

  await env.cleanup();
  const bad = results.filter((r) => !r.ok);
  for (const r of bad) console.log(`FAIL  ${r.name}  <- ${r.err ?? ""}`);
  console.log(`sync-spec: ${results.length - bad.length}/${results.length} passed`);
  process.exit(bad.length ? 1 : 0);
})();
