/**
 * The Pack from Android (domain/Pack.kt, cloud/PackSync.kt) against database.rules.json, on the RTDB EMULATOR only
 * (project demo-lockin): friends, requests, presence, and users/{uid}/pack, the opt-in week only added people may read.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, get, remove, serverTimestamp } = require("firebase/database");

const RULES = fs.readFileSync(process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json"), "utf8").replace(/^﻿/, "");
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
  const env = await initializeTestEnvironment({ projectId: "demo-lockin", database: { rules: RULES, host: "127.0.0.1", port: 9000 } });
  await env.withSecurityRulesDisabled(async (ctx) => {
    for (const uid of ["ana", "bo", "cy", "una"]) {
      await set(ref(ctx.database(), `users/${uid}`), { config: { userName: uid.toUpperCase(), username: uid }, public: { userName: uid.toUpperCase() } });
      await set(ref(ctx.database(), `usernames/${uid}`), uid);
    }
  });
  const as = (uid, verified = true) => env.authenticatedContext(uid, { email_verified: verified }).database();
  const [ana, bo, cy, una] = [as("ana"), as("bo"), as("cy"), as("una", false)];
  const anon = env.unauthenticatedContext().database();
  const week = { week: "2026-12-14", minutes: 75 };

  // Ana shares her week; she hasn't added anyone.
  await check("the owner shares their week", "pass", () => set(ref(ana, "users/ana/pack"), week));
  await check("the owner reads it back", "pass", () => get(ref(ana, "users/ana/pack")));
  await check("someone not added can't read it", "fail", () => get(ref(bo, "users/ana/pack")));
  await check("signed out can't read it", "fail", () => get(ref(anon, "users/ana/pack")));
  await check("no one else can write it", "fail", () => set(ref(bo, "users/ana/pack"), week));

  // Add, tell them, accept: what the app sends.
  await check("bo adds ana", "pass", () => update(ref(bo), { "users/bo/friends/ana": true }));
  await check("bo tells ana", "pass", () => set(ref(bo, "friendRequests/ana/bo"), { from: "bo", at: serverTimestamp() }));
  await check("adding ana alone doesn't show bo her week", "fail", () => get(ref(bo, "users/ana/pack")));
  await check("nor whether she's locked in", "fail", () => get(ref(bo, "users/ana/presence")));
  await check("an unverified email can't add", "fail", () => update(ref(una), { "users/una/friends/ana": true }));
  await check("ana accepts: her entry, and the request goes", "pass", () => update(ref(ana), { "users/ana/friends/bo": true, "friendRequests/ana/bo": null }));
  await check("now bo reads ana's week", "pass", () => get(ref(bo, "users/ana/pack")));
  await check("and whether she's locked in", "pass", () => get(ref(bo, "users/ana/presence")));
  await check("the phone's presence", "pass", () => set(ref(ana, "users/ana/presence"), { state: "locked-in", lastChanged: 1 }));
  for (const p of ["history", "sessionHistory", "sessionState", "config", "friends", "devices"]) {
    await check(`a friend still can't read ${p}`, "fail", () => get(ref(bo, `users/ana/${p}`)));
  }
  await check("a third person still can't read the week", "fail", () => get(ref(cy, "users/ana/pack")));

  // Nothing but the week and its minutes fits.
  for (const [name, v] of [
    ["an app name", { ...week, app: "TikTok" }], ["screen time", { ...week, screenTime: 300 }], ["no week", { minutes: 5 }],
    ["more than a week of minutes", { ...week, minutes: 10081 }], ["negative minutes", { ...week, minutes: -1 }],
    ["part minutes", { ...week, minutes: 1.5 }], ["a wrong date", { ...week, week: "this week" }],
  ]) await check(`refused: ${name}`, "fail", () => set(ref(ana, "users/ana/pack"), v));
  await check("the switch off takes it away", "pass", () => remove(ref(ana, "users/ana/pack")));

  // Remove: out of both lists, and any request, in one update.
  await check("ana removes bo from both lists", "pass", () => update(ref(ana), {
    "users/ana/friends/bo": null, "users/bo/friends/ana": null, "friendRequests/ana/bo": null, "friendRequests/bo/ana": null,
  }));
  await check("bo can't read her presence any more", "fail", () => get(ref(bo, "users/ana/presence")));
  await check("cy can't take bo out of ana's list", "fail", () => update(ref(cy), { "users/ana/friends/bo": true }));
  await check("declining takes the request away", "pass", async () => {
    await update(ref(bo), { "users/bo/friends/ana": true });
    await set(ref(bo, "friendRequests/ana/bo"), { from: "bo", at: serverTimestamp() });
    await update(ref(ana), { "friendRequests/ana/bo": null });
  });

  await env.cleanup();
  for (const r of results) console.log(`${r.ok ? "PASS" : "FAIL"} ${r.name}${r.err ? " — " + r.err : ""}`);
  const bad = results.filter((r) => !r.ok).length;
  console.log(`pack: ${results.length - bad}/${results.length} passed`);
  process.exit(bad ? 1 : 0);
})();
