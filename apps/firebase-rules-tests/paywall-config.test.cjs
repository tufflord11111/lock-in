/**
 * 1.4.0 desktop paywall switch: /config/paywall/enabled, and /config/paywall/launchedAt (the launch moment, ms,
 * the legacy script's cutoff). Anyone may read both (the app reads the switch before and after sign-in); nobody
 * but the Admin SDK writes them; nothing else under /config is readable. The block is identical to
 * billing-server's. EMULATOR only.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, get, remove } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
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

(async () => {
  const env = await initializeTestEnvironment({
    projectId: "demo-lockin",
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });
  await env.withSecurityRulesDisabled(async (ctx) => {
    await set(ref(ctx.database(), "config"), { paywall: { enabled: true, launchedAt: 1767225600000, note: "server only" }, other: 1 });
    await set(ref(ctx.database(), "entitlements/alice"), { active: false, source: "stripe", status: "expired" });
  });
  const alice = env.authenticatedContext("alice").database();
  const anon = env.unauthenticatedContext().database();

  await check("switch: signed-out read", "pass", () => get(ref(anon, "config/paywall/enabled")));
  await check("switch: signed-in read", "pass", () => get(ref(alice, "config/paywall/enabled")));
  await check("switch: signed-in can't turn it off", "fail", () => set(ref(alice, "config/paywall/enabled"), false));
  await check("switch: signed-in can't delete it", "fail", () => remove(ref(alice, "config/paywall/enabled")));
  await check("switch: signed-out can't write it", "fail", () => set(ref(anon, "config/paywall/enabled"), false));
  await check("launchedAt: signed-out read", "pass", () => get(ref(anon, "config/paywall/launchedAt")));
  await check("launchedAt: signed-in read", "pass", () => get(ref(alice, "config/paywall/launchedAt")));
  await check("launchedAt: signed-in can't move it", "fail", () => set(ref(alice, "config/paywall/launchedAt"), 0));
  await check("launchedAt: signed-in can't delete it", "fail", () => remove(ref(alice, "config/paywall/launchedAt")));
  await check("launchedAt: signed-out can't write it", "fail", () => set(ref(anon, "config/paywall/launchedAt"), 0));
  await check("switch: can't write the whole paywall node", "fail", () => set(ref(alice, "config/paywall"), { enabled: false }));
  await check("config: siblings stay unreadable", "fail", () => get(ref(alice, "config/paywall/note")));
  await check("config: the root of config stays unreadable", "fail", () => get(ref(anon, "config")));
  await check("config: other keys stay unreadable", "fail", () => get(ref(alice, "config/other")));
  await check("config: can't write the root of config", "fail", () => set(ref(alice, "config"), { paywall: { enabled: false } }));
  await check("entitlement: still owner-read", "pass", () => get(ref(alice, "entitlements/alice")));
  await check("entitlement: still no client write, even with the switch readable", "fail",
    () => set(ref(alice, "entitlements/alice"), { active: true, source: "stripe", status: "active" }));
  await check("entitlement: signed-out can't read it", "fail", () => get(ref(anon, "entitlements/alice")));

  // Nothing above changed what the server holds.
  let state = null;
  await env.withSecurityRulesDisabled(async (ctx) => { state = (await get(ref(ctx.database(), "config/paywall"))).val(); });
  results.push({ ok: state?.enabled === true && state?.launchedAt === 1767225600000, name: "state: switch and launchedAt unchanged", expect: "pass", err: JSON.stringify(state) });

  await env.cleanup();
  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} checks behaved as expected`);
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
