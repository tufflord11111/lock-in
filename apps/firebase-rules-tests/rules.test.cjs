/**
 * Rules proof for database.rules.json against the RTDB EMULATOR only
 * (project demo-lockin — a demo- project id can never reach production).
 * Payloads mirror the real clients; source lines noted.
 */
const fs = require("node:fs");
const path = require("node:path");
const {
  initializeTestEnvironment, assertSucceeds, assertFails,
} = require("@firebase/rules-unit-testing");
const { ref, set, update, remove, get, push, increment, serverTimestamp, query, orderByValue, equalTo } = require("firebase/database");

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

(async () => {
  const env = await initializeTestEnvironment({
    projectId: "demo-lockin",
    database: { rules: RULES, host: "127.0.0.1", port: 9000 },
  });

  const cfg = (name) => ({
    userName: name.toUpperCase(), email: `${name}@example.com`, createdAt: new Date().toISOString(),
    emailVerified: false, onboardingComplete: false, usernameSet: true, username: name,
  });

  // Seed with rules disabled (admin), mirroring live shapes.
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    await set(ref(db, "users/alice"), {
      config: cfg("alice"), public: { userName: "ALICE" },
      openTabs: { t0: { domain: "example.com", title: "x", favIconUrl: "" } },
    });
    await set(ref(db, "users/dave"), {
      config: cfg("dave"), public: { userName: "DAVE" },
      extension_state: { last_seen: 1, status: "online", version: "1.2.0" },
      emergencyUnlock: { expiry: Date.now() + 3600000 },
    });
    await set(ref(db, "usernames/dave"), "dave");
    // erin: a session that ended offline and never reached the server —
    // focusActive and sessionState still true, endTime in the past.
    await set(ref(db, "users/erin"), {
      config: cfg("erin"), public: { userName: "ERIN" },
      sessionState: {
        isActive: true, endTime: Date.now() - 60000, originDeviceId: "dev-erin",
        blockedUrls: ["x.com"], objective: "stranded",
      },
      history: { "2026-09-17": 10 },
      emergencyUnlock: { expiry: Date.now() + 3600000 },
    });
    // frank, gina: legacy accounts — handle only at the top level
    // (users/{uid}/username + usernameSet), none in config/. gina's old handle
    // "carol" is reserved by carol in the registration check below.
    const legacyCfg = (name) => ({ ...cfg(name), usernameSet: false, username: null });
    await set(ref(db, "users/frank"), { config: legacyCfg("frank"), username: "FRANK", usernameSet: true });
    await set(ref(db, "users/gina"), { config: legacyCfg("gina"), username: "CAROL", usernameSet: true });
    // bob: authenticated, but no users/bob node at all (no config).
  });

  const alice = env.authenticatedContext("alice").database();
  const bob   = env.authenticatedContext("bob").database();
  const carol = env.authenticatedContext("carol").database();
  const dave  = env.authenticatedContext("dave").database();
  const erin  = env.authenticatedContext("erin").database();
  const frank = env.authenticatedContext("frank", { email_verified: true }).database(); // 1.3.0 migrates only when verified (useHandleProfile.ts:154)
  const gina  = env.authenticatedContext("gina", { email_verified: true }).database();
  const hb = () => ({ last_seen: Date.now(), version: "1.2.1", status: "online" });

  // ── uid WITH config ────────────────────────────────────────────────────────
  // background.js pulseHeartbeat uses update() on the node; test set() of the
  // whole node as specified, plus the real update() call.
  await check("WITH config: set extension_state (whole node)", "pass",
    () => set(ref(alice, "users/alice/extension_state"), hb()));
  await check("WITH config: update extension_state (background.js:159 call shape)", "pass",
    () => update(ref(alice, "users/alice/extension_state"), hb()));
  await check("WITH config: set extension_state/last_seen (keep-alive, background.js:253)", "pass",
    () => set(ref(alice, "users/alice/extension_state/last_seen"), Date.now()));
  await check("WITH config: set openTabs (whole node, store 1.0.7 shape)", "fail",
    () => set(ref(alice, "users/alice/openTabs"), { t1: { domain: "a.com", title: "a", favIconUrl: "" } }));
  await check("WITH config: set openTabs/0", "fail",
    () => set(ref(alice, "users/alice/openTabs/0"), { domain: "a.com" }));
  await check("WITH config: delete openTabs", "pass",
    () => remove(ref(alice, "users/alice/openTabs")));

  // ── uid WITHOUT config ─────────────────────────────────────────────────────
  await check("WITHOUT config: set extension_state", "fail",
    () => set(ref(bob, "users/bob/extension_state"), hb()));
  await check("WITHOUT config: set extension_state/last_seen", "fail",
    () => set(ref(bob, "users/bob/extension_state/last_seen"), Date.now()));

  // ── Registration: apps/web/src/hooks/useAuth.ts:195-211 (mobile identical) ──
  await check("Registration atomic update (config + public + usernames/{key})", "pass",
    () => update(ref(carol), {
      "users/carol/config": cfg("carol"),
      "users/carol/public": { userName: "CAROL" },
      "usernames/carol": "carol",
    }));

  // ── 1.2.4 friend add: resolve a handle to a uid (useFriends.ts) ───────────
  // usernames/$name is readable by any signed-in user as a single-key read;
  // only listing or querying the whole index is restricted. carol reserved
  // "carol" in the registration check above.
  await check("Friend lookup: point-read of another user's handle resolves to their uid", "pass",
    async () => {
      const snap = await get(ref(alice, "usernames/carol"));
      if (snap.val() !== "carol") {
        throw new Error(`resolved to ${JSON.stringify(snap.val())}, expected "carol"`);
      }
      return snap;
    });

  // ── 1.3.1 security pass: usernames claim/release schema, negative cases ───
  // bob has no users/bob node and no handle, so the only thing that can
  // refuse these claims is the ^[a-z0-9_]{1,20}$ key check.
  await check("usernames: claiming a key with uppercase/hyphen is rejected", "fail",
    () => set(ref(bob, "usernames/Bad-Name"), "bob"));
  await check("usernames: claiming a 21-char key is rejected", "fail",
    () => set(ref(bob, `usernames/${"a".repeat(21)}`), "bob"));
  await check("usernames: claiming a key for ANOTHER uid is rejected", "fail",
    () => set(ref(bob, "usernames/bob_for_alice"), "alice"));
  await check("usernames: releasing someone else's handle is rejected", "fail",
    () => remove(ref(bob, "usernames/carol")));
  await check("usernames: overwriting someone else's handle is rejected", "fail",
    () => set(ref(bob, "usernames/carol"), "bob"));
  await check("usernames: anonymous point-read is rejected", "fail",
    () => get(ref(env.unauthenticatedContext().database(), "usernames/carol")));

  // ── 1.2.4 legacy handle migration: useHandleProfile.ts reserveHandleUpdates ─
  const reserveUpdates = (uid, handle) => ({
    [`users/${uid}/config/username`]: handle,
    [`users/${uid}/config/usernameSet`]: true,
    [`users/${uid}/config/userName`]: handle.toUpperCase(),
    [`users/${uid}/public/userName`]: handle.toUpperCase(),
    [`usernames/${handle}`]: uid,
    [`users/${uid}/username`]: null,
    [`users/${uid}/usernameSet`]: null,
  });
  await check("Legacy migrate: move top-level handle into config/ and reserve usernames/{handle} atomically", "pass",
    () => update(ref(frank), reserveUpdates("frank", "frank")));
  await check("Legacy migrate: denied when the handle is taken — nothing lands", "fail",
    () => update(ref(gina), reserveUpdates("gina", "carol")));

  // ── Delete Account: DeleteAccountButton.tsx (subtree + reservations) ────────
  await check("Delete Account multi-path null (with emergencyUnlock + extension_state present)", "pass",
    () => update(ref(dave), { "users/dave": null, "usernames/dave": null }));

  // ── The actual incident: stale heartbeat after deletion ────────────────────
  await check("AFTER delete: stale heartbeat set extension_state/last_seen must not recreate node", "fail",
    () => set(ref(dave, "users/dave/extension_state/last_seen"), Date.now()));
  await check("AFTER delete: stale heartbeat update extension_state must not recreate node", "fail",
    () => update(ref(dave, "users/dave/extension_state"), hb()));

  // ── 1.2.3 boot reconciliation: useFocusSession.ts RECONCILE effect ─────────
  await check("Reconcile stale session: {config/focusActive:false, sessionState/isActive:false} (emergencyUnlock present)", "pass",
    () => update(ref(erin), {
      "users/erin/config/focusActive": false,
      "users/erin/sessionState/isActive": false,
    }));

  // ── 1.2.3 session end: useFocusSession.ts endSession, one atomic update ─────
  // History key generated client-side; push() with no value writes nothing.
  const erinHistoryKey = push(ref(erin, "users/erin/sessionHistory")).key;
  await check("Session end: 4-path atomic update (client key, serverTimestamp, increment)", "pass",
    () => update(ref(erin), {
      "users/erin/sessionState": { isActive: false, originDeviceId: "dev-erin" },
      "users/erin/config/focusActive": false,
      [`users/erin/sessionHistory/${erinHistoryKey}`]: {
        objective: "stranded", minutes: 5, timestamp: serverTimestamp(), status: "completed",
      },
      "users/erin/history/2026-09-17": increment(5),
    }));
  // ── 1.3.1 security pass: emergencyUnlock/expiry is immutable for the owner ─
  // Only a full users/$uid delete may remove it (covered by Delete Account above).
  await check("emergencyUnlock/expiry: owner changing it is rejected", "fail",
    () => set(ref(erin, "users/erin/emergencyUnlock/expiry"), Date.now()));
  await check("emergencyUnlock/expiry: owner removing it is rejected", "fail",
    () => remove(ref(erin, "users/erin/emergencyUnlock")));
  await check("emergencyUnlock/expiry: owner nulling it inside a multi-path update is rejected", "fail",
    () => update(ref(erin), { "users/erin/config/focusActive": false, "users/erin/emergencyUnlock/expiry": null }));
  await check("emergencyUnlock/expiry: another uid writing it is rejected", "fail",
    () => set(ref(alice, "users/erin/emergencyUnlock/expiry"), 0));

  await check("Session end shape written by ANOTHER uid is denied", "fail",
    () => update(ref(alice), {
      "users/erin/config/focusActive": false,
      "users/erin/sessionState": { isActive: false, originDeviceId: "dev-alice" },
    }));

  // ── Android v0.1 (Phase 6): users/$uid/androidSessionHistory/$key ────────
  // The phone writes only here: one set() per session at a deterministic key "android-<endedAt>"
  // (apps/android/.../cloud/CloudRules.kt). No rules change: users/$uid's owner-only write covers it.
  await env.withSecurityRulesDisabled(async (ctx) => {
    await set(ref(ctx.database(), "users/hana"), {
      config: cfg("hana"), public: { userName: "HANA" }, emergencyUnlock: { expiry: Date.now() + 3600000 },
    });
    await set(ref(ctx.database(), "usernames/hana"), "hana");
  });
  const hana = env.authenticatedContext("hana").database();
  const androidRec = { minutes: 25, timestamp: 1794300000000, status: "completed", reason: "complete", device: "android" };
  await check("Android: uid writes its own androidSessionHistory record", "pass",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-1794300000000"), androidRec));
  await check("Android: the same key again (retry) overwrites, still allowed", "pass",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-1794300000000"), androidRec));
  await check("Android: bailed-out record (bailedOut true, minutes 0)", "pass",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-1794300600000"),
      { minutes: 0, timestamp: 1794300600000, status: "bailed-out", reason: "bailed-out", device: "android", bailedOut: true }));
  await check("Android: bailedOut true with minutes > 0 is rejected (mirrors sessionHistory)", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-1794300900000"),
      { minutes: 5, timestamp: 1794300900000, status: "bailed-out", reason: "bailed-out", device: "android", bailedOut: true }));
  await check("Android: the same shape under sessionHistory is refused (desktop's validate)", "fail",
    () => set(ref(hana, "users/hana/sessionHistory/x1"), { minutes: 5, timestamp: 1, status: "bailed-out", bailedOut: true }));
  await check("Android: bailedOut false is rejected (absent, not false)", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-2"), { ...androidRec, bailedOut: false }));
  await check("Android: negative minutes are rejected", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-3"), { ...androidRec, minutes: -1 }));
  await check("Android: minutes as a string is rejected", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-4"), { ...androidRec, minutes: "25" }));
  await check("Android: status as a number is rejected", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-5"), { ...androidRec, status: 1 }));
  await check("Android: reason and device as numbers are rejected", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-6"), { ...androidRec, reason: 1, device: 2 }));
  await check("Android: timestamp as a string is rejected", "fail",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-7"), { ...androidRec, timestamp: "x" }));
  await check("Android: aborted record with partial minutes and reason is accepted", "pass",
    () => set(ref(hana, "users/hana/androidSessionHistory/android-8"),
      { minutes: 12, timestamp: 1794300900000, status: "aborted", reason: "killed", device: "android" }));
  await check("Android registration: config + public + usernames/{handle} in one update (desktop's shape, no baselineHoursLost)", "pass",
    () => update(ref(env.authenticatedContext("ivy").database()), {
      "users/ivy/config": { userName: "IVY", email: "ivy@example.com", createdAt: new Date().toISOString(),
        emailVerified: false, onboardingComplete: false, usernameSet: true, username: "ivy" },
      "users/ivy/public": { userName: "IVY" },
      "usernames/ivy": "ivy",
    }));
  await check("Android registration with a taken handle is refused as a whole", "fail",
    () => update(ref(env.authenticatedContext("jay").database()), {
      "users/jay/config": { userName: "IVY", email: "jay@example.com", createdAt: new Date().toISOString(),
        emailVerified: false, onboardingComplete: false, usernameSet: true, username: "ivy" },
      "users/jay/public": { userName: "IVY" },
      "usernames/ivy": "jay",
    }));
  const proRec = { at: 1794300000000, source: "android", features: ["day plan", "deeper stats"], price: "S$3", version: 1 };
  await check("Android Pro waitlist: uid writes its own proInterest", "pass",
    () => set(ref(hana, "users/hana/proInterest"), proRec));
  await check("Android Pro waitlist: another uid can't write it", "fail",
    () => set(ref(alice, "users/hana/proInterest"), proRec));
  await check("Android Pro waitlist: signed out can't write it", "fail",
    () => set(ref(env.unauthenticatedContext().database(), "users/hana/proInterest"), proRec));
  await check("Android: another uid can't write hana's androidSessionHistory", "fail",
    () => set(ref(alice, "users/hana/androidSessionHistory/android-1"), androidRec));
  await check("Android: signed out can't write androidSessionHistory", "fail",
    () => set(ref(env.unauthenticatedContext().database(), "users/hana/androidSessionHistory/android-1"), androidRec));
  await check("Android: uid reads its own androidSessionHistory", "pass",
    () => get(ref(hana, "users/hana/androidSessionHistory")));
  await check("Android: another uid can't read it", "fail",
    () => get(ref(bob, "users/hana/androidSessionHistory")));
  await check("Android: Delete Account (usernames by value, then users/$uid + usernames/{key} null)", "pass",
    async () => {
      const owned = await get(query(ref(hana, "usernames"), orderByValue(), equalTo("hana")));
      const updates = { "users/hana": null };
      owned.forEach((c) => { updates[`usernames/${c.key}`] = null; });
      return update(ref(hana), updates);
    });

  // ── 1.2.5 theme + accent enums, and the handle privacy rule ───────────────
  for (const theme of ["operator", "notebook", "bento", "botanical"]) {
    await check(`config/theme "${theme}" is accepted`, "pass",
      () => set(ref(alice, "users/alice/config/theme"), theme));
  }
  await check('config/theme "neon" is rejected', "fail",
    () => set(ref(alice, "users/alice/config/theme"), "neon"));

  for (const accent of ["orange", "sage", "lavender", "teal"]) {
    await check(`config/themeAccent "${accent}" is accepted`, "pass",
      () => set(ref(alice, "users/alice/config/themeAccent"), accent));
  }
  await check('config/themeAccent "pink" is rejected', "fail",
    () => set(ref(alice, "users/alice/config/themeAccent"), "pink"));

  // No part of an email may ever become the handle other users read.
  await check('public/userName "foo@bar" is rejected', "fail",
    () => set(ref(alice, "users/alice/public/userName"), "foo@bar"));
  await check('public/userName "N1NJLA" is accepted', "pass",
    () => set(ref(alice, "users/alice/public/userName"), "N1NJLA"));

  // ── 1.2.6 baseline question ───────────────────────────────────────────────
  for (const hours of [0, 3, 12, 24]) {
    await check(`config/baselineHoursLost ${hours} is accepted`, "pass",
      () => set(ref(alice, "users/alice/config/baselineHoursLost"), hours));
  }
  // ── Parrot companion settings ─────────────────────────────────────────────
  const companion = "users/alice/config/companion";
  for (const [key, value] of [
    ["enabled", true], ["enabled", false], ["nudgeAfterMin", 30], ["nudgeAfterMin", 240],
    ["quietStart", "22:00"], ["quietEnd", "07:30"], ["v", 1],
  ]) {
    await check(`config/companion/${key} ${JSON.stringify(value)} is accepted`, "pass",
      () => set(ref(alice, `${companion}/${key}`), value));
  }
  await check("config/companion accepts the whole object in one set", "pass",
    () => set(ref(alice, companion), { enabled: true, nudgeAfterMin: 30, quietStart: "22:00", quietEnd: "08:00", v: 1 }));
  for (const [key, value] of [
    ["nudgeAfterMin", 29], ["nudgeAfterMin", 241], ["nudgeAfterMin", "45"],
    ["quietStart", "24:00"], ["quietStart", "7:30"], ["quietEnd", "22:00x"],
    ["enabled", "yes"], ["v", 2], ["foo", 1],
  ]) {
    await check(`config/companion/${key} ${JSON.stringify(value)} is rejected`, "fail",
      () => set(ref(alice, `${companion}/${key}`), value));
  }
  await check("another user can't write config/companion", "fail",
    () => set(ref(bob, `${companion}/enabled`), false));
  await check("anon can't write config/companion", "fail",
    () => set(ref(env.unauthenticatedContext().database(), `${companion}/enabled`), false));

  await check("config/baselineHoursLost 25 is rejected", "fail",
    () => set(ref(alice, "users/alice/config/baselineHoursLost"), 25));
  await check("config/baselineHoursLost -1 is rejected", "fail",
    () => set(ref(alice, "users/alice/config/baselineHoursLost"), -1));
  await check('config/baselineHoursLost "3" (string) is rejected', "fail",
    () => set(ref(alice, "users/alice/config/baselineHoursLost"), "3"));

  // ── 1.2.7 bail-out: a voided session must be recordable, and only voided ──
  await check("sessionHistory: bailed-out entry with minutes 0 is accepted", "pass",
    () => push(ref(alice, "users/alice/sessionHistory"), {
      objective: "bail", minutes: 0, timestamp: serverTimestamp(),
      status: "bailed-out", bailedOut: true,
    }));
  await check("sessionHistory: bailedOut true with minutes > 0 is rejected", "fail",
    () => push(ref(alice, "users/alice/sessionHistory"), {
      objective: "bail", minutes: 25, timestamp: serverTimestamp(),
      status: "bailed-out", bailedOut: true,
    }));
  await check("sessionHistory: bailedOut false is rejected (absent, not false)", "fail",
    () => push(ref(alice, "users/alice/sessionHistory"), {
      objective: "bail", minutes: 0, timestamp: serverTimestamp(),
      status: "bailed-out", bailedOut: false,
    }));
  await check("sessionHistory: an ordinary completed entry still writes", "pass",
    () => push(ref(alice, "users/alice/sessionHistory"), {
      objective: "normal", minutes: 25, timestamp: serverTimestamp(), status: "completed",
    }));
  await check("sessionHistory: negative minutes are rejected", "fail",
    () => push(ref(alice, "users/alice/sessionHistory"), {
      objective: "bad", minutes: -5, timestamp: serverTimestamp(), status: "completed",
    }));

  // ── v2.2 anonymous research paths ─────────────────────────────────────────
  // lockinme.com has no SDK and no login, so these accept UNAUTHENTICATED
  // writes. They are create-only and write-only: no edits, no deletes, no
  // reads, and nothing beyond the declared children.
  const anon = env.unauthenticatedContext().database();
  const quiz = (over = {}) => ({
    worstApp: "discord", hoursLost: 3.5, examsSoon: true,
    ts: serverTimestamp(), v: 1, ...over,
  });
  const pay = (over = {}) => ({ plan: "pack-pro-3sgd", ts: serverTimestamp(), v: 1, ...over });

  await check("research/quiz: anonymous create is accepted", "pass",
    () => push(ref(anon, "research/quiz"), quiz()));
  await check("research/quiz: hoursLost at the 0 bound", "pass",
    () => push(ref(anon, "research/quiz"), quiz({ hoursLost: 0 })));
  await check("research/quiz: hoursLost at the 12 bound", "pass",
    () => push(ref(anon, "research/quiz"), quiz({ hoursLost: 12 })));
  await check("research/quiz: every worstApp enum value is accepted", "pass",
    () => Promise.all(["discord", "youtube", "tiktok", "games", "instagram", "other"].map(
      (w) => push(ref(anon, "research/quiz"), quiz({ worstApp: w })))));

  // Create-only: the same id must never be writable twice, which is what
  // stops an edit or a delete of someone else's answer.
  await check("research/quiz: a SECOND write to the same id is rejected", "fail",
    async () => {
      const r = push(ref(anon, "research/quiz"));
      await set(r, quiz());
      await set(r, quiz({ worstApp: "youtube" }));
    });
  await check("research/quiz: deleting an existing record is rejected", "fail",
    async () => {
      const r = push(ref(anon, "research/quiz"));
      await set(r, quiz());
      await remove(r);
    });

  await check("research/quiz: read is rejected", "fail",
    () => get(ref(anon, "research/quiz")));
  await check("research/quiz: point read of one record is rejected", "fail",
    () => get(ref(anon, "research/quiz/anything")));

  await check("research/quiz: hoursLost above 12 is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ hoursLost: 12.5 })));
  await check("research/quiz: negative hoursLost is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ hoursLost: -1 })));
  await check("research/quiz: hoursLost as a string is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ hoursLost: "3" })));
  await check("research/quiz: an unknown worstApp is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ worstApp: "reddit" })));
  await check("research/quiz: an extra field is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ ua: "Mozilla/5.0" })));
  await check("research/quiz: free text in an extra field is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ note: "hello" })));
  await check("research/quiz: a client-chosen ts is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ ts: 1_700_000_000_000 })));
  await check("research/quiz: v other than 1 is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ v: 2 })));
  await check("research/quiz: examsSoon as a string is rejected", "fail",
    () => push(ref(anon, "research/quiz"), quiz({ examsSoon: "yes" })));
  await check("research/quiz: a missing child is rejected", "fail",
    () => push(ref(anon, "research/quiz"), { worstApp: "discord", hoursLost: 1, v: 1, ts: serverTimestamp() }));

  await check("research/payIntent: anonymous create is accepted", "pass",
    () => push(ref(anon, "research/payIntent"), pay()));
  await check("research/payIntent: a SECOND write to the same id is rejected", "fail",
    async () => {
      const r = push(ref(anon, "research/payIntent"));
      await set(r, pay());
      await set(r, pay());
    });
  await check("research/payIntent: read is rejected", "fail",
    () => get(ref(anon, "research/payIntent")));
  await check("research/payIntent: a different plan is rejected", "fail",
    () => push(ref(anon, "research/payIntent"), pay({ plan: "pack-pro-5sgd" })));
  await check("research/payIntent: an extra field is rejected", "fail",
    () => push(ref(anon, "research/payIntent"), pay({ email: "a@b.c" })));
  await check("research/payIntent: a client-chosen ts is rejected", "fail",
    () => push(ref(anon, "research/payIntent"), pay({ ts: 1_700_000_000_000 })));
  await check("research/payIntent: v other than 1 is rejected", "fail",
    () => push(ref(anon, "research/payIntent"), pay({ v: 2 })));
  await check("research/payIntent: a missing child is rejected", "fail",
    () => push(ref(anon, "research/payIntent"), { plan: "pack-pro-3sgd", v: 1 }));
  await check("research/payIntent: point read of one record is rejected", "fail",
    () => get(ref(anon, "research/payIntent/anything")));
  await check("research/payIntent: deleting an existing record is rejected", "fail",
    async () => {
      const r = push(ref(anon, "research/payIntent"));
      await set(r, pay());
      await remove(r);
    });

  // Opening research/* must not have opened anything else.
  await check("anonymous write to users/* is still rejected", "fail",
    () => set(ref(anon, "users/alice/config/theme"), "operator"));
  await check("anonymous write to usernames/* is still rejected", "fail",
    () => set(ref(anon, "usernames/mallory"), "mallory"));
  await check("anonymous write to research/* outside the two paths is rejected", "fail",
    () => push(ref(anon, "research/somethingElse"), { v: 1 }));
  await check("anonymous write to the research root is rejected", "fail",
    () => set(ref(anon, "research"), { quiz: {} }));
  await check("anonymous read of users/* is still rejected", "fail",
    () => get(ref(anon, "users/alice")));
  await check("anonymous write to leaderboard is still rejected", "fail",
    () => set(ref(anon, "leaderboard/mallory"), 999));

  // State assertions (admin read)
  let state = {};
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.database();
    state = {
      alice_openTabs: (await get(ref(db, "users/alice/openTabs"))).val(),
      alice_last_seen_set: typeof (await get(ref(db, "users/alice/extension_state/last_seen"))).val() === "number",
      bob_node: (await get(ref(db, "users/bob"))).val(),
      carol_key: (await get(ref(db, "usernames/carol"))).val(),
      dave_node: (await get(ref(db, "users/dave"))).val(),
      dave_key: (await get(ref(db, "usernames/dave"))).val(),
      erin_focusActive: (await get(ref(db, "users/erin/config/focusActive"))).val(),
      frank_reserved: (await get(ref(db, "usernames/frank"))).val(),
      frank_config_usernameSet: (await get(ref(db, "users/frank/config/usernameSet"))).val(),
      frank_legacy_fields_gone:
        (await get(ref(db, "users/frank/username"))).val() === null &&
        (await get(ref(db, "users/frank/usernameSet"))).val() === null,
      carol_key_still_carol: (await get(ref(db, "usernames/carol"))).val(),
      gina_config_usernameSet: (await get(ref(db, "users/gina/config/usernameSet"))).val(),
      gina_legacy_username_untouched: (await get(ref(db, "users/gina/username"))).val(),
      erin_sessionState: (await get(ref(db, "users/erin/sessionState"))).val(),
      erin_history_today: (await get(ref(db, "users/erin/history/2026-09-17"))).val(),
      erin_history_entry_timestamp_is_number:
        typeof (await get(ref(db, `users/erin/sessionHistory/${erinHistoryKey}/timestamp`))).val() === "number",
      hana_gone_after_delete: (await get(ref(db, "users/hana"))).val() === null,
      hana_handle_released: (await get(ref(db, "usernames/hana"))).val() === null,
      jay_nothing_landed: (await get(ref(db, "users/jay"))).val() === null,
      erin_emergencyUnlock_kept:
        typeof (await get(ref(db, "users/erin/emergencyUnlock/expiry"))).val() === "number",
    };
  });

  await env.cleanup();

  const pad = Math.max(...results.map((r) => r.name.length));
  for (const r of results) {
    console.log(`${r.ok ? "PASS" : "FAIL"}  expect=${r.expect.padEnd(4)}  ${r.name.padEnd(pad)}${r.ok ? "" : "  <- " + r.err}`);
  }
  console.log("\nstate after run:", JSON.stringify(state));
  const failed = results.filter((r) => !r.ok).length;
  console.log(`\n${results.length - failed}/${results.length} checks behaved as expected`);
  process.exit(failed ? 1 : 0);
})().catch((e) => { console.error("FATAL", e); process.exit(2); });
