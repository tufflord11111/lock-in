/**
 * 1.3.2 hardening: research/quiz and research/payIntent, the only paths a
 * signed-out client may write. EMULATOR only (demo-lockin can never reach
 * production).
 *
 * The website (lockin-website/site.js:100-115, :196-202, :262-266) sends one
 * REST POST per record, with no auth, to /research/<path>.json. A REST POST is
 * a push: the SERVER picks the key, a 20-character push id from
 * [-0-9A-Za-z_]. The body is exactly:
 *   quiz:      { worstApp, hoursLost, examsSoon, ts: {".sv":"timestamp"}, v: 1 }
 *   payIntent: { plan: "pack-pro-3sgd", ts: {".sv":"timestamp"}, v: 1 }
 * The "exact payload" checks below replay those POSTs over the emulator's REST
 * API, so they test what the site sends, not an SDK approximation of it.
 */
const fs = require("node:fs");
const path = require("node:path");
const { initializeTestEnvironment, assertSucceeds, assertFails } = require("@firebase/rules-unit-testing");
const { ref, set, get, remove, serverTimestamp } = require("firebase/database");

const RULES_FILE = process.env.RULES_FILE || path.join(__dirname, "../../database.rules.json");
const RULES = fs.readFileSync(RULES_FILE, "utf8").replace(/^﻿/, "");
const PROJECT = "demo-lockin";
// rules-unit-testing loads the rules into the namespace named after the
// projectId, not "<id>-default-rtdb" (a separate, rule-less emulator DB).
const NS = PROJECT;
const REST = "http://127.0.0.1:9000";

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

/**
 * Unauthenticated REST call. A rules refusal (HTTP 401/403 "Permission denied")
 * is thrown as PERMISSION_DENIED so assertFails accepts it; any other failure
 * (wrong namespace, emulator down, bad JSON) is a plain error and still fails
 * a "fail" check.
 */
async function rest(method, p, body) {
  const res = await fetch(`${REST}${p}?ns=${NS}`, {
    method,
    headers: body === undefined ? {} : { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  if (res.status === 401 || res.status === 403) {
    const e = new Error(`PERMISSION_DENIED: HTTP ${res.status} ${text.slice(0, 80)}`);
    e.code = "PERMISSION_DENIED";
    throw e;
  }
  if (!res.ok) throw new Error(`HTTP ${res.status} ${text.slice(0, 80)}`);
  return JSON.parse(text);
}
/** site.js research(): POST, JSON body, no auth. Resolves to the new key. */
const sitePost = async (p, body) => (await rest("POST", p, body)).name;
const restGet = (p) => rest("GET", p);

const ID = "-OAbCdEfGhIjKlMn0_9z"; // 20 chars, push-id alphabet
const id = (n) => `-OAbCdEfGhIjKlMn0_${String(n).padStart(2, "0")}`.slice(0, 20);

(async () => {
  const env = await initializeTestEnvironment({
    projectId: PROJECT,
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });
  const anon = env.unauthenticatedContext().database();
  const sv = { ".sv": "timestamp" };
  const quizBody = (o = {}) => ({ worstApp: "youtube", hoursLost: 2.5, examsSoon: true, ts: sv, v: 1, ...o });
  const payBody = (o = {}) => ({ plan: "pack-pro-3sgd", ts: sv, v: 1, ...o });
  const quiz = (o = {}) => ({ worstApp: "youtube", hoursLost: 2.5, examsSoon: true, ts: serverTimestamp(), v: 1, ...o });
  const pay = (o = {}) => ({ plan: "pack-pro-3sgd", ts: serverTimestamp(), v: 1, ...o });

  // ── (1) The exact payloads site.js sends today ────────────────────────────
  let quizKey = null;
  await check("quiz: site.js exact REST POST passes", "pass", async () => {
    quizKey = await sitePost("/research/quiz.json", quizBody());
  });
  await check("quiz: site.js POST at the slider bounds (0 and 12) passes", "pass", async () => {
    await sitePost("/research/quiz.json", quizBody({ hoursLost: 0, examsSoon: false }));
    await sitePost("/research/quiz.json", quizBody({ hoursLost: 12 }));
  });
  await check("quiz: site.js POST for every worstApp button passes", "pass", () =>
    Promise.all(["discord", "youtube", "tiktok", "games", "instagram", "other"].map((w) =>
      sitePost("/research/quiz.json", quizBody({ worstApp: w })))));
  await check("quiz: the server-chosen key is a 20-char push id", "pass", async () => {
    if (!/^[-0-9A-Za-z_]{20}$/.test(quizKey ?? "")) throw new Error(`key ${quizKey}`);
  });
  await check("quiz: the stored ts is server time", "pass", () =>
    env.withSecurityRulesDisabled(async (ctx) => {
      const ts = (await get(ref(ctx.database(), `research/quiz/${quizKey}/ts`))).val();
      if (typeof ts !== "number" || Math.abs(ts - Date.now()) > 60_000) throw new Error(`ts ${ts}`);
    }));
  await check("payIntent: site.js exact REST POST passes", "pass", () =>
    sitePost("/research/payIntent.json", payBody()));

  // ── (2) Must fail ─────────────────────────────────────────────────────────
  // id format
  for (const [label, bad] of [["19 chars", ID.slice(0, 19)], ["21 chars", ID + "a"], ["a '+' in it", "-OAbCdEfGhIjKlMn0+9z"], ["a word", "my-answer"]]) {
    await check(`quiz: an id with ${label} is rejected`, "fail", () => set(ref(anon, `research/quiz/${bad}`), quiz()));
    await check(`payIntent: an id with ${label} is rejected`, "fail", () => set(ref(anon, `research/payIntent/${bad}`), pay()));
  }
  await check("quiz: a well-formed client-chosen id passes (SDK push shape)", "pass",
    () => set(ref(anon, `research/quiz/${id(1)}`), quiz()));
  await check("payIntent: a well-formed client-chosen id passes (SDK push shape)", "pass",
    () => set(ref(anon, `research/payIntent/${id(1)}`), pay()));
  // oversize / wrong type
  await check("quiz: a 10 kB worstApp is rejected", "fail",
    () => sitePost("/research/quiz.json", quizBody({ worstApp: "y".repeat(10_000) })));
  await check("quiz: hoursLost 12.5 is rejected", "fail",
    () => sitePost("/research/quiz.json", quizBody({ hoursLost: 12.5 })));
  await check("quiz: hoursLost 1e9 is rejected", "fail",
    () => sitePost("/research/quiz.json", quizBody({ hoursLost: 1e9 })));
  await check("quiz: examsSoon null (unanswered) is rejected", "fail",
    () => sitePost("/research/quiz.json", quizBody({ examsSoon: null })));
  await check("payIntent: a 10 kB plan is rejected", "fail",
    () => sitePost("/research/payIntent.json", payBody({ plan: "p".repeat(10_000) })));
  await check("payIntent: plan as an object is rejected", "fail",
    () => sitePost("/research/payIntent.json", payBody({ plan: { a: 1 } })));
  // extra field
  await check("quiz: an extra field is rejected", "fail",
    () => sitePost("/research/quiz.json", quizBody({ email: "x@example.com" })));
  await check("payIntent: an extra field is rejected", "fail",
    () => sitePost("/research/payIntent.json", payBody({ email: "x@example.com" })));
  // client-chosen ts
  await check("quiz: a ts 5 minutes old is rejected (server time only)", "fail",
    () => sitePost("/research/quiz.json", quizBody({ ts: Date.now() - 300_000 })));
  await check("payIntent: a ts 5 minutes old is rejected (server time only)", "fail",
    () => sitePost("/research/payIntent.json", payBody({ ts: Date.now() - 300_000 })));
  // overwrite / delete
  await check("quiz: overwriting an existing record is rejected", "fail",
    () => set(ref(anon, `research/quiz/${id(1)}`), quiz({ worstApp: "games" })));
  await check("payIntent: overwriting an existing record is rejected", "fail",
    () => set(ref(anon, `research/payIntent/${id(1)}`), pay()));
  await check("quiz: deleting a record is rejected", "fail", () => remove(ref(anon, `research/quiz/${id(1)}`)));
  await check("quiz: REST PUT over the site's record is rejected", "fail",
    () => rest("PUT", `/research/quiz/${quizKey}.json`, quizBody({ worstApp: "other" })));
  // read
  await check("quiz: list read is rejected", "fail", () => get(ref(anon, "research/quiz")));
  await check("quiz: REST read of a record is rejected", "fail", () => restGet(`/research/quiz/${quizKey}.json`));
  await check("payIntent: list read is rejected", "fail", () => get(ref(anon, "research/payIntent")));
  await check("payIntent: REST read of the whole path is rejected", "fail", () => restGet("/research/payIntent.json"));
  await check("research: REST read of the root is rejected", "fail", () => restGet("/research.json"));

  // The site's record is unchanged after the refused overwrites.
  let stored = null;
  await env.withSecurityRulesDisabled(async (ctx) => {
    stored = (await get(ref(ctx.database(), `research/quiz/${id(1)}/worstApp`))).val();
  });

  await env.cleanup();
  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  const failed = results.filter((r) => !r.ok).length;
  const stateOk = stored === "youtube";
  console.log(`\n${results.length - failed}/${results.length} research checks behaved as expected; state ${stateOk ? "ok" : "WRONG"}`);
  process.exit(failed || !stateOk ? 1 : 0);
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
