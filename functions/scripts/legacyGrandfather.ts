/**
 * One-off: grandfather existing Windows accounts. NOT a Function and never deployed; run by hand, once, after
 * the billing Functions are live (functions/BILLING.md, "Legacy accounts").
 *
 *   node build/scripts/legacyGrandfather.js                  dry run (default): reads, prints counts, writes nothing
 *   node build/scripts/legacyGrandfather.js --apply          writes /entitlements/$uid for every account it marks
 *
 * Needs Application Default Credentials for the project (`gcloud auth application-default login`) and
 * GOOGLE_CLOUD_PROJECT. --database-url overrides the production URL.
 *
 * An account is marked {active:true, plan:"legacy", source:"legacy"} when ALL of:
 *  - Firebase Auth created it at or before CUTOFF (Auth's own creationTime; config.createdAt, which the client
 *    writes, only when Auth has none);
 *  - it has used Windows: a device with platform "windows", or desktop-only data (extension_state, blockedApps,
 *    permanentExe), or a sessionHistory record tagged device "windows" or with no device tag (desktop never tags
 *    its records; Android always tags "android");
 *  - it has no active entitlement already (a store subscription is left alone) and isn't legacy already.
 * Prints counts only: no uids, emails or names.
 */
import { legacy, parseEntitlement, toStored } from "../src/entitlement";

/** Accounts created at or before this instant are grandfathered. */
export const CUTOFF = Date.parse("2026-12-31T23:59:59+08:00");
export const PROD_DATABASE_URL = "https://synchrofocus-ac0f2-default-rtdb.asia-southeast1.firebasedatabase.app";

export type Verdict =
  | "mark" | "after-cutoff" | "no-created-time" | "not-windows" | "already-legacy" | "already-active";

export interface Account {
  uid: string;
  /** Auth creationTime, epoch ms, or null if Auth has none. */
  authCreated: number | null;
  /** users/$uid (only the children usedWindows reads are needed). */
  user: unknown;
  /** /entitlements/$uid. */
  entitlement: unknown;
}

function obj(v: unknown): Record<string, unknown> | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;
}

/** Whether this users/$uid shows Windows use. */
export function usedWindows(user: unknown): boolean {
  const u = obj(user);
  if (!u) return false;
  for (const d of Object.values(obj(u.devices) ?? {})) if (obj(d)?.platform === "windows") return true;
  if (u.extension_state != null || u.blockedApps != null || u.permanentExe != null) return true;
  for (const r of Object.values(obj(u.sessionHistory) ?? {})) {
    const rec = obj(r);
    if (rec && (rec.device === "windows" || rec.device === undefined)) return true;
  }
  return false;
}

/** When the account was created: Auth's time, else the client-written config.createdAt (ISO string). */
export function createdAt(a: Account): number | null {
  if (a.authCreated !== null && Number.isFinite(a.authCreated)) return a.authCreated;
  const c = obj(obj(a.user)?.config)?.createdAt;
  const t = typeof c === "string" ? Date.parse(c) : NaN;
  return Number.isFinite(t) ? t : null;
}

export function classify(a: Account, cutoff = CUTOFF): Verdict {
  const e = parseEntitlement(a.entitlement);
  if (e?.source === "legacy" && e.active) return "already-legacy";
  if (e?.active) return "already-active";
  const t = createdAt(a);
  if (t === null) return "no-created-time";
  if (t > cutoff) return "after-cutoff";
  if (!usedWindows(a.user)) return "not-windows";
  return "mark";
}

export interface RunDeps {
  /** Every Auth account, paged by the caller. */
  accounts(): AsyncIterable<Account>;
  write(uid: string, value: Record<string, unknown>): Promise<void>;
  now(): number;
  log(line: string): void;
}

export async function run(deps: RunDeps, apply: boolean, cutoff = CUTOFF) {
  const counts: Record<Verdict, number> = {
    "mark": 0, "after-cutoff": 0, "no-created-time": 0, "not-windows": 0, "already-legacy": 0, "already-active": 0,
  };
  let scanned = 0, written = 0;
  for await (const a of deps.accounts()) {
    scanned++;
    const v = classify(a, cutoff);
    counts[v]++;
    if (v === "mark" && apply) {
      const prev = parseEntitlement(a.entitlement);
      await deps.write(a.uid, toStored(legacy(deps.now(), prev?.trialUsed ?? false)));
      written++;
    }
  }
  deps.log(`${apply ? "APPLY" : "DRY RUN (nothing written; pass --apply to write)"}`);
  deps.log(`cutoff                ${new Date(cutoff).toISOString()}`);
  deps.log(`accounts scanned      ${scanned}`);
  deps.log(`to mark legacy        ${counts["mark"]}`);
  deps.log(`written               ${written}`);
  deps.log(`skipped: after cutoff ${counts["after-cutoff"]}`);
  deps.log(`skipped: no Windows   ${counts["not-windows"]}`);
  deps.log(`skipped: no created   ${counts["no-created-time"]}`);
  deps.log(`skipped: legacy       ${counts["already-legacy"]}`);
  deps.log(`skipped: subscribed   ${counts["already-active"]}`);
  return { scanned, written, counts };
}

const WINDOWS_CHILDREN = ["devices", "extension_state", "blockedApps", "permanentExe", "sessionHistory", "config"];

async function main() {
  const apply = process.argv.includes("--apply");
  const urlArg = process.argv.find((a) => a.startsWith("--database-url="));
  const databaseURL = urlArg ? urlArg.slice("--database-url=".length) : PROD_DATABASE_URL;
  const { initializeApp } = await import("firebase-admin/app");
  const { getAuth } = await import("firebase-admin/auth");
  const { getDatabase } = await import("firebase-admin/database");
  const app = initializeApp({ databaseURL });
  const auth = getAuth(app);
  const db = getDatabase(app);

  async function* accounts(): AsyncIterable<Account> {
    let pageToken: string | undefined;
    do {
      const page = await auth.listUsers(1000, pageToken);
      for (const u of page.users) {
        const user: Record<string, unknown> = {};
        for (const c of WINDOWS_CHILDREN) user[c] = (await db.ref(`users/${u.uid}/${c}`).get()).val();
        const t = Date.parse(u.metadata.creationTime);
        yield {
          uid: u.uid, authCreated: Number.isFinite(t) ? t : null, user,
          entitlement: (await db.ref(`entitlements/${u.uid}`).get()).val(),
        };
      }
      pageToken = page.pageToken;
    } while (pageToken);
  }

  await run({
    accounts,
    // In a transaction: a purchase that lands between the read and this write is never overwritten.
    write: async (uid, value) => {
      await db.ref(`entitlements/${uid}`).transaction((cur) => (parseEntitlement(cur)?.active ? undefined : value));
    },
    now: () => Date.now(),
    log: (l) => console.log(l),
  }, apply);
  process.exit(0);
}

if (require.main === module) {
  main().catch((e) => { console.error(e); process.exit(1); });
}
