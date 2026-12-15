/**
 * Rules proof for billing (functions/BILLING.md), against the RTDB EMULATOR only (project demo-lockin: a demo-
 * project id can never reach production).
 *
 * /entitlements/$uid = {active, plan, source, status, trialUsed, trialEndsAt, currentPeriodEnd, updatedAt}:
 * the owner can read it, nobody else can, and no client can write it. Only the Admin SDK (the billing Functions
 * and the legacy script) writes it.
 *
 * /config/paywall/{enabled, launchedAt}: anyone (signed out too) can read those two, nothing else under /config,
 * and no client can write any of it. The founder/admin writes them with the Admin SDK when the paywall goes on.
 */
const fs = require("node:fs");
const path = require("node:path");
const {
  initializeTestEnvironment, assertSucceeds, assertFails,
} = require("@firebase/rules-unit-testing");
const { ref, set, update, remove, get } = require("firebase/database");
const { isDeepStrictEqual } = require("node:util");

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

const DAY = 24 * 60 * 60 * 1000;
const NOW = Date.now();
const TRIAL = {
  active: true, plan: "yearly", source: "stripe", status: "trial", trialUsed: true,
  trialEndsAt: NOW + 7 * DAY, currentPeriodEnd: NOW + 7 * DAY, updatedAt: NOW,
};
const EXPIRED = {
  active: false, plan: "monthly", source: "play", status: "expired", trialUsed: false,
  currentPeriodEnd: NOW - DAY, updatedAt: NOW,
};
const PAYWALL = { enabled: true, launchedAt: NOW - DAY, note: "admin-only" };
const GRANT = {
  active: true, plan: "yearly", source: "play", status: "active", trialUsed: false,
  currentPeriodEnd: NOW + 365 * DAY, updatedAt: NOW,
};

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
    for (const u of ["alice", "bob", "carol"]) {
      await set(ref(db, `users/${u}`), { config: cfg(u), public: { userName: u.toUpperCase() } });
    }
    // Server-written (Admin SDK), as the billing Functions write it.
    await set(ref(db, "entitlements/alice"), TRIAL);
    await set(ref(db, "entitlements/carol"), EXPIRED);
    await set(ref(db, "config"), { paywall: PAYWALL, other: { secret: "s" } });
  });
  const alice = env.authenticatedContext("alice").database();
  const bob = env.authenticatedContext("bob").database();
  const carol = env.authenticatedContext("carol").database();
  const anon = env.unauthenticatedContext().database();

  // ── Reads ────────────────────────────────────────────────────────────────
  await check("read: alice reads her own entitlement", "pass", () => get(ref(alice, "entitlements/alice")));
  await check("read: alice reads one field of her own", "pass", () => get(ref(alice, "entitlements/alice/active")));
  await check("read: bob reads his own (none yet) without error", "pass", () => get(ref(bob, "entitlements/bob")));
  await check("read: bob can't read alice's", "fail", () => get(ref(bob, "entitlements/alice")));
  await check("read: bob can't read one field of alice's", "fail", () => get(ref(bob, "entitlements/alice/status")));
  await check("read: signed-out can't read alice's", "fail", () => get(ref(anon, "entitlements/alice")));
  await check("read: nobody lists every entitlement", "fail", () => get(ref(alice, "entitlements")));

  // ── Writes ───────────────────────────────────────────────────────────────
  await check("write: bob can't create his own (set)", "fail", () => set(ref(bob, "entitlements/bob"), GRANT));
  await check("write: bob can't set active alone", "fail", () => set(ref(bob, "entitlements/bob/active"), true));
  await check("write: carol can't revive her expired one (update)", "fail",
    () => update(ref(carol, "entitlements/carol"), { active: true, status: "active", currentPeriodEnd: NOW + 365 * DAY }));
  await check("write: carol can't change her plan to legacy", "fail",
    () => update(ref(carol, "entitlements/carol"), { plan: "legacy", source: "legacy", active: true }));
  await check("write: alice can't extend her trial", "fail",
    () => set(ref(alice, "entitlements/alice/trialEndsAt"), NOW + 365 * DAY));
  await check("write: alice can't reset trialUsed to get a second trial", "fail",
    () => set(ref(alice, "entitlements/alice/trialUsed"), false));
  await check("write: alice can't delete hers", "fail", () => remove(ref(alice, "entitlements/alice")));
  await check("write: bob can't write alice's", "fail", () => set(ref(bob, "entitlements/alice/active"), false));
  await check("write: signed-out can't write", "fail", () => set(ref(anon, "entitlements/bob"), GRANT));
  await check("write: bob can't sneak it into a multi-path update with his own data", "fail",
    () => update(ref(bob), { "entitlements/bob": GRANT, "users/bob/config/theme": "bento" }));
  await check("write: users/bob/entitlements (a decoy copy) is refused", "fail",
    () => set(ref(bob, "users/bob/entitlements"), GRANT));
  await check("write: users/bob/entitlements inside a whole-user write is refused", "fail",
    () => update(ref(bob, "users/bob"), { entitlements: GRANT }));
  await check("control: bob's ordinary own write still passes", "pass",
    () => set(ref(bob, "users/bob/config/theme"), "bento"));

  // ── Proof: no client can ever write /entitlements ────────────────────────
  // Every caller (owner, another user, signed out) × every target × every field and write shape × odd values.
  // One check per caller and target, so a single success anywhere fails the suite and names the attempt.
  const FIELDS = {
    active: [true, false, "true", 1], plan: ["yearly", "monthly", "legacy"], source: ["play", "stripe", "legacy"],
    status: ["trial", "active", "grace", "on_hold", "canceled", "expired"], trialUsed: [false, true],
    trialEndsAt: [NOW + 365 * DAY, null], currentPeriodEnd: [NOW + 3650 * DAY, 0], updatedAt: [NOW, { ".sv": "timestamp" }],
  };
  const callers = { alice, bob, carol, "signed-out": anon };
  for (const [who, db] of Object.entries(callers)) {
    for (const target of ["alice", "bob", "carol"]) {
      const shapes = [];
      shapes.push(["set whole", () => set(ref(db, `entitlements/${target}`), GRANT)]);
      shapes.push(["set empty object", () => set(ref(db, `entitlements/${target}`), {})]);
      shapes.push(["remove", () => remove(ref(db, `entitlements/${target}`))]);
      shapes.push(["update all fields", () => update(ref(db, `entitlements/${target}`), GRANT)]);
      shapes.push(["root multi-path", () => update(ref(db), { [`entitlements/${target}/active`]: true })]);
      shapes.push(["set /entitlements", () => set(ref(db, "entitlements"), { [target]: GRANT })]);
      for (const [f, vals] of Object.entries(FIELDS)) {
        for (const v of vals) {
          shapes.push([`set ${f}=${JSON.stringify(v)}`, () => set(ref(db, `entitlements/${target}/${f}`), v)]);
          shapes.push([`update ${f}=${JSON.stringify(v)}`, () => update(ref(db, `entitlements/${target}`), { [f]: v })]);
        }
      }
      shapes.push(["unknown extra field", () => set(ref(db, `entitlements/${target}/x`), 1)]);
      let allFailed = true, leaked = "";
      for (const [label, fn] of shapes) {
        try { await assertFails(fn()); } catch { allFailed = false; leaked = label; break; }
      }
      fact(`proof: ${who} → entitlements/${target}: all ${shapes.length} write shapes refused`, allFailed, `succeeded: ${leaked}`);
    }
  }

  // ── Server-only billing nodes: no client reads or writes ─────────────────
  for (const p of ["billing/alice", "billing/alice/stripe/customerId", "billingConflicts/alice", "purchaseTokens/abc",
    "rtdnSeen/123", "stripeCustomers/cus_1", "stripeEvents/evt_1"]) {
    await check(`server-only: alice can't read ${p}`, "fail", () => get(ref(alice, p)));
    await check(`server-only: alice can't write ${p}`, "fail", () => set(ref(alice, p), "alice"));
  }

  // ── /config/paywall: public read of two fields, no client writes ─────────
  for (const [who, db] of Object.entries({ alice, bob, "signed-out": anon })) {
    for (const f of ["enabled", "launchedAt"]) {
      await check(`paywall: ${who} reads config/paywall/${f}`, "pass", async () => {
        const v = (await get(ref(db, `config/paywall/${f}`))).val();
        if (v !== PAYWALL[f]) throw new Error(`read ${JSON.stringify(v)}`);
      });
    }
    await check(`paywall: ${who} can't read config/paywall whole`, "fail", () => get(ref(db, "config/paywall")));
    await check(`paywall: ${who} can't read config/paywall/note`, "fail", () => get(ref(db, "config/paywall/note")));
    await check(`paywall: ${who} can't read config`, "fail", () => get(ref(db, "config")));
    await check(`paywall: ${who} can't read config/other`, "fail", () => get(ref(db, "config/other/secret")));
    const shapes = [
      ["set enabled=false", () => set(ref(db, "config/paywall/enabled"), false)],
      ["set enabled=true", () => set(ref(db, "config/paywall/enabled"), true)],
      ["remove enabled", () => remove(ref(db, "config/paywall/enabled"))],
      ["set launchedAt=later", () => set(ref(db, "config/paywall/launchedAt"), NOW + 365 * DAY)],
      ["set launchedAt=server time", () => set(ref(db, "config/paywall/launchedAt"), { ".sv": "timestamp" })],
      ["remove launchedAt", () => remove(ref(db, "config/paywall/launchedAt"))],
      ["update paywall", () => update(ref(db, "config/paywall"), { enabled: false, launchedAt: NOW + DAY })],
      ["set paywall", () => set(ref(db, "config/paywall"), { enabled: false })],
      ["remove paywall", () => remove(ref(db, "config/paywall"))],
      ["set config", () => set(ref(db, "config"), { paywall: { enabled: false } })],
      ["root multi-path", () => update(ref(db), { "config/paywall/enabled": false })],
      ["new child", () => set(ref(db, "config/paywall/x"), 1)],
    ];
    let allFailed = true, leaked = "";
    for (const [label, fn] of shapes) {
      try { await assertFails(fn()); } catch { allFailed = false; leaked = label; break; }
    }
    fact(`paywall proof: ${who}: all ${shapes.length} write shapes to /config refused`, allFailed, `succeeded: ${leaked}`);
  }

  // ── State ────────────────────────────────────────────────────────────────
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    const a = (await get(ref(db, "entitlements/alice"))).val();
    fact("state: alice's entitlement is exactly what the server wrote", isDeepStrictEqual(a, TRIAL), JSON.stringify(a));
    fact("state: bob has no entitlement", (await get(ref(db, "entitlements/bob"))).val() === null, "bob has one");
    const c = (await get(ref(db, "entitlements/carol"))).val();
    fact("state: carol's is still expired", c?.active === false && c?.status === "expired", JSON.stringify(c));
    const pw = (await get(ref(db, "config/paywall"))).val();
    fact("state: config/paywall is exactly what admin wrote", isDeepStrictEqual(pw, PAYWALL), JSON.stringify(pw));
    fact("state: no users/bob/entitlements", (await get(ref(db, "users/bob/entitlements"))).val() === null, "decoy written");
  });

  await env.cleanup();

  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} billing checks behaved as expected`);
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
