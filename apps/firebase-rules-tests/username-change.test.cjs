/**
 * Android's "Change username" (Cloud.changeUsername, CloudRules.Registration.rename) against database.rules.json,
 * on the RTDB EMULATOR only (project demo-lockin). One multi-path update: claim the new key, release the old one,
 * and point config/username, config/userName and public/userName at it.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, update, get } = require("firebase/database");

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

/** What the app sends (CloudRules.kt Registration.rename). */
const rename = (uid, from, to) => ({
  [`usernames/${to}`]: uid,
  [`usernames/${from}`]: null,
  [`users/${uid}/config/username`]: to,
  [`users/${uid}/config/userName`]: to.toUpperCase(),
  [`users/${uid}/public/userName`]: to.toUpperCase(),
});

(async () => {
  const env = await initializeTestEnvironment({ projectId: "demo-lockin", database: { rules: RULES, host: "127.0.0.1", port: 9000 } });
  const cfg = (name) => ({
    userName: name.toUpperCase(), email: `${name}@example.com`, createdAt: new Date().toISOString(),
    emailVerified: true, onboardingComplete: false, usernameSet: true, username: name,
  });
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    for (const [uid, name] of [["gus", "focus_4821"], ["una", "una"], ["bob", "bob"]]) {
      await set(ref(db, `users/${uid}`), { config: cfg(name), public: { userName: name.toUpperCase() } });
      await set(ref(db, `usernames/${name}`), uid);
    }
  });
  const gus = env.authenticatedContext("gus", { email_verified: true }).database();
  const una = env.authenticatedContext("una", { email_verified: false }).database();

  await check("a verified user renames focus_4821 to gus_k in one update", "pass", () => update(ref(gus), rename("gus", "focus_4821", "gus_k")));
  await check("the old handle is free afterwards", "pass", async () => {
    const s = await get(ref(gus, "usernames/focus_4821"));
    if (s.exists()) throw new Error("old handle still held");
  });
  await check("the new handle is gus's", "pass", async () => {
    const s = await get(ref(gus, "usernames/gus_k"));
    if (s.val() !== "gus") throw new Error("new handle not gus's");
  });
  await check("taking someone else's handle is refused", "fail", () => update(ref(gus), rename("gus", "gus_k", "bob")));
  await check("keeping the old handle while claiming a new one is refused", "fail", () => update(ref(gus), {
    "usernames/gus_two": "gus", "users/gus/config/username": "gus_two",
  }));
  await check("a capital or hyphen in the key is refused", "fail", () => update(ref(gus), rename("gus", "gus_k", "Gus-K")));
  await check("an unverified email can't claim a new handle", "fail", () => update(ref(una), rename("una", "una", "una_two")));

  await env.cleanup();
  for (const r of results) console.log(`${r.ok ? "PASS" : "FAIL"} ${r.name}${r.err ? " — " + r.err : ""}`);
  const bad = results.filter((r) => !r.ok).length;
  console.log(`username-change: ${results.length - bad}/${results.length} passed`);
  process.exit(bad ? 1 : 0);
})();
