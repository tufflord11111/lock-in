// End-to-end check of onSessionStateWritten in the emulators (no real FCM: the Function records what it would
// send under /emulatorOutbox). Run from functions/:
//   npm run e2e
const assert = require("node:assert/strict");
const { initializeApp } = require("firebase-admin/app");
const { getDatabase, ServerValue } = require("firebase-admin/database");

const host = process.env.FIREBASE_DATABASE_EMULATOR_HOST;
if (!host) throw new Error("run inside emulators:exec (FIREBASE_DATABASE_EMULATOR_HOST is unset)");
const app = initializeApp({ projectId: "demo-lockin", databaseURL: `http://${host}?ns=demo-lockin-default-rtdb` });
const db = getDatabase(app);

const MIN = 60_000;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function outbox(uid, n, ms = 20_000) {
  const until = Date.now() + ms;
  for (;;) {
    const v = Object.values((await db.ref(`emulatorOutbox/${uid}`).get()).val() ?? {});
    if (v.length >= n || Date.now() > until) return v;
    await sleep(250);
  }
}
let failures = 0;
async function check(name, fn) {
  try { await fn(); console.log(`ok   ${name}`); } catch (e) { failures++; console.log(`FAIL ${name}\n     ${e.message}`); }
}

(async () => {
  await db.ref().set(null);
  const devices = {
    "android-a": { platform: "android", fcmToken: "tok-a" },
    "android-dead": { platform: "android", fcmToken: "dead-token" },
    "win-1": { platform: "windows", fcmToken: "tok-w" },
  };

  await check("a laptop session wakes each android phone once, data-only and high priority", async () => {
    await db.ref("users/u1/devices").set(devices);
    await db.ref("users/u1/sessionState").set({
      isActive: true, endTime: Date.now() + 25 * MIN, startedAt: ServerValue.TIMESTAMP, guard: 2,
      id: "s1", originDeviceId: "win-1", blockedUrls: ["youtube.com"], v: 2,
    });
    const sent = await outbox("u1", 2);
    assert.deepEqual(sent.map((m) => m.token).sort(), ["dead-token", "tok-a"]);
    for (const m of sent) {
      assert.deepEqual(m.data, { t: "session", id: "s1", active: "1" });
      assert.equal(m.android.priority, "high");
      assert.equal(m.notification, undefined);
    }
  });

  await check("a token FCM calls unregistered is removed from its device; the others stay", async () => {
    const until = Date.now() + 10_000;
    while ((await db.ref("users/u1/devices/android-dead/fcmToken").get()).exists() && Date.now() < until) await sleep(250);
    assert.equal((await db.ref("users/u1/devices/android-dead/fcmToken").get()).exists(), false);
    assert.equal((await db.ref("users/u1/devices/android-dead/platform").get()).val(), "android");
    assert.equal((await db.ref("users/u1/devices/android-a/fcmToken").get()).val(), "tok-a");
  });

  await check("a write that changes nothing a phone acts on sends nothing", async () => {
    await db.ref("users/u1/sessionState/objective").set("essay");
    await sleep(3000);
    assert.equal((await outbox("u1", 99, 0)).length, 2);
  });

  await check("the bail-out fuse and the end each wake the phone again", async () => {
    await db.ref("users/u1/sessionState").update({ bailoutEnd: Date.now() + 5 * MIN, bailoutBy: "win-1" });
    await outbox("u1", 3);
    await db.ref("users/u1/sessionState").update({ isActive: false, endReason: "bailed-out" });
    const sent = await outbox("u1", 4);
    assert.equal(sent.length, 4);
    assert.deepEqual(sent.map((m) => m.data.active).sort(), ["0", "1", "1", "1"]);
  });

  await check("another user's session never reaches u1's phones", async () => {
    await db.ref("users/u2/sessionState").set({ isActive: true, endTime: Date.now() + MIN, guard: 2, id: "x" });
    await sleep(3000);
    assert.equal((await outbox("u2", 99, 0)).length, 0);
    assert.equal((await outbox("u1", 99, 0)).length, 4);
  });

  await app.delete();
  console.log(failures ? `\n${failures} failed` : "\nall passed");
  process.exit(failures ? 1 : 0);
})().catch((e) => { console.error(e); process.exit(1); });
