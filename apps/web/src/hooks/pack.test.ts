import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { readLog } from "./accountLog";
import {
  PACK_COPY,
  friendKeys,
  lockedSince,
  ownRow,
  packBoard,
  packMinutes,
  packTime,
  presenceStatus,
  removeFriendUpdates,
  rowNeedsWriting,
  sharedMinutes,
  weekKey,
} from "./pack";

/** docs/sync/SYNC_SPEC.md, sections 5 and 6, and their shared cases. */
const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const MIN = 60_000;
const HOUR = 60 * MIN;
const NOW = new Date(2026, 11, 16, 12).getTime(); // a Wednesday
const row = (state: string, lastChanged: number) => ({ state, lastChanged });

describe("presence: every device as one", () => {
  it("phone locked in + laptop online: locked in, since the phone's start", () => {
    const p = { "android-1": row("locked-in", NOW - 18 * MIN), pc: row("online", NOW) };
    expect(presenceStatus(p, NOW)).toBe("locked-in");
    expect(lockedSince(p, NOW)).toBe(NOW - 18 * MIN);
    expect(lockedSince({ ...p, pc: row("locked-in", NOW - 30 * MIN) }, NOW)).toBe(NOW - 30 * MIN);
  });

  it("phone offline + laptop online: online", () => {
    expect(presenceStatus({ "android-1": row("offline", NOW), pc: row("online", NOW) }, NOW)).toBe("online");
  });

  it("phone locked in 25 hours ago + laptop offline: offline", () => {
    expect(presenceStatus({ "android-1": row("locked-in", NOW - 25 * HOUR), pc: row("offline", NOW) }, NOW)).toBe("offline");
    expect(presenceStatus(null, NOW)).toBe("offline");
  });

  it("a 1.3.x laptop's old fields count as one more row", () => {
    expect(lockedSince(row("locked-in", NOW - 5 * MIN), NOW)).toBe(NOW - 5 * MIN);
    expect(presenceStatus({ ...row("online", NOW), "android-1": row("locked-in", NOW - MIN) }, NOW)).toBe("locked-in");
  });
});

describe("presence: this PC's own row", () => {
  it("says locked in with the session's own start; a followed night lock is only online", () => {
    expect(ownRow({ startedAt: NOW - HOUR, scheduled: false }, NOW)).toEqual({ state: "locked-in", lastChanged: NOW - HOUR });
    expect(ownRow({ startedAt: NOW - HOUR, scheduled: true }, NOW).state).toBe("online");
    expect(ownRow(null, NOW).state).toBe("online");
  });

  it("is written again after a reconnect mid-session and after another device wiped it, and not for nothing", () => {
    const want = ownRow({ startedAt: NOW - HOUR, scheduled: false }, NOW);
    expect(rowNeedsWriting({ pc: row("offline", NOW) }, "pc", want)).toBe(true);
    expect(rowNeedsWriting(null, "pc", want)).toBe(true);
    expect(rowNeedsWriting({ pc: row("locked-in", NOW - 3 * HOUR) }, "pc", want)).toBe(true);
    expect(rowNeedsWriting({ pc: row("locked-in", NOW - HOUR + 200), "android-1": row("online", NOW) }, "pc", want)).toBe(false);
    expect(rowNeedsWriting({ pc: row("online", NOW - HOUR) }, "pc", ownRow(null, NOW))).toBe(false);
    // The old account-wide fields are taken down.
    expect(rowNeedsWriting({ pc: row("online", NOW), ...row("online", NOW) }, "pc", ownRow(null, NOW))).toBe(true);
  });

  it("registers offline before it says anything, and never sets the whole node", () => {
    const p = src("./usePresence.ts");
    const connect = p.slice(p.indexOf("const connect ="));
    expect(connect.indexOf("onDisconnect(own)")).toBeGreaterThan(-1);
    expect(connect.indexOf("ready = true")).toBeGreaterThan(connect.indexOf("onDisconnect(own)"));
    expect(p).not.toMatch(/\bset\(all/);
  });
});

describe("the week's board", () => {
  const log = readLog({
    n: { device: "android", kind: "scheduled", schedule: "night", minutes: 510, timestamp: new Date(2026, 11, 15, 7).getTime(), status: "completed" },
    a: { device: "android", kind: "manual", minutes: 25, timestamp: new Date(2026, 11, 15, 9).getTime(), status: "completed" },
    b: { device: "windows", kind: "manual", minutes: 50, timestamp: new Date(2026, 11, 14, 9).getTime(), status: "completed" },
  });

  it("is the same week every screen shows, with no schedule's minutes in it", () => {
    expect(packMinutes(log, NOW)).toBe(75);
    expect(weekKey(NOW)).toBe("2026-12-14");
  });

  it("is you and the friends who share; another week's node is 0; equal minutes share a place", () => {
    const week = weekKey(NOW);
    expect(sharedMinutes(null, week)).toBeNull();
    expect(sharedMinutes({ week: "2026-12-07", minutes: 300 }, week)).toBe(0);
    expect(sharedMinutes({ week, minutes: 99_999 }, week)).toBe(10_080);
    const board = packBoard(75, [
      { id: "z", name: "ZED", minutes: 120 },
      { id: "b", name: "BO", minutes: 75 },
      { id: "q", name: "QUIET", minutes: null },
      { id: "c", name: "CY", minutes: 0 },
    ]);
    expect(board.map((p) => [p.rank, p.name, p.minutes])).toEqual([[1, "ZED", 120], [2, "You", 75], [2, "BO", 75], [4, "CY", 0]]);
    expect([packTime(45), packTime(120), packTime(100)]).toEqual(["45 min", "2 h", "1 h 40 min"]);
  });

  it("sharing is off until it's turned on, and off takes the node away", () => {
    const s = src("./usePackSync.ts");
    expect(s).toContain("setSharing(s.exists())");
    expect(s).toContain("remove(at)");
    expect(s).toContain("now === null || isClosing(uid)");
    expect(PACK_COPY.shareNote).toContain("Never your apps or your screen time.");
  });

  it("nothing reads the old leaderboard", () => {
    for (const f of ["../screens/ThePack.tsx", "./usePackSync.ts", "../App.tsx"]) {
      expect(src(f)).not.toMatch(/leaderboard\/|all_time/);
    }
  });
});

describe("Remove friend", () => {
  it("leaves both lists and any request, under the key the entry really has", () => {
    expect(friendKeys({ u2: true, "-Nkey": "u3" })).toEqual({ u2: "u2", u3: "-Nkey" });
    expect(removeFriendUpdates("me", "u3", "-Nkey")).toEqual({
      "users/me/friends/-Nkey": null,
      "users/u3/friends/me": null,
      "friendRequests/me/u3": null,
      "friendRequests/u3/me": null,
    });
  });

  it("asks first, with a way back", () => {
    const p = src("../screens/ThePack.tsx");
    expect(p).toContain("PACK_COPY.removeTitle(removing.name)");
    expect(p).toContain("{PACK_COPY.cancel}");
    expect(p).toContain('e.key === "Escape"');
  });
});
