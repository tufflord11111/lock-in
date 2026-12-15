import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { WAITING_MS, listenAgain, type Subscribe } from "./listenAgain";

const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

/** A friend's node as the rules guard it: refused until they've added you, cancelled when they remove you. */
function friendNode() {
  const s = { added: false, asked: 0, live: 0, cancel: () => {} };
  const subscribe: Subscribe = (onNode, onRefused) => {
    s.asked++;
    let on = true;
    queueMicrotask(() => {
      if (!on) return;
      if (!s.added) return onRefused();
      s.live++;
      s.cancel = onRefused;
      onNode("presence");
    });
    return () => {
      on = false;
    };
  };
  return { s, subscribe };
}

describe("a friend who hasn't added you back", () => {
  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => void vi.useRealTimers());

  it("their accept shows within 2 seconds, with nothing sent to say so (the phone app)", async () => {
    const { s, subscribe } = friendNode();
    const seen: string[] = [];
    const l = listenAgain(subscribe, () => seen.push("node"), () => seen.push("refused"));
    await vi.advanceTimersByTimeAsync(60_100);
    expect(seen).not.toContain("node");
    s.added = true;
    await vi.advanceTimersByTimeAsync(2_000);
    expect(seen.at(-1)).toBe("node");
    // Then it is listened to, not asked for again.
    const asked = s.asked;
    await vi.advanceTimersByTimeAsync(60_000);
    expect(s.asked).toBe(asked);
    l.stop();
  });

  it("their request back shows it at once, and only one listener is left", async () => {
    const { s, subscribe } = friendNode();
    const node = vi.fn();
    const l = listenAgain(subscribe, node, () => {});
    await vi.advanceTimersByTimeAsync(10);
    s.added = true;
    l.again();
    await vi.advanceTimersByTimeAsync(0);
    expect(node).toHaveBeenCalledTimes(1);
    l.again(); // already listening
    await vi.advanceTimersByTimeAsync(WAITING_MS * 3);
    expect(s.live).toBe(1);
    l.stop();
  });

  it("removed by them: refused, and asked for again", async () => {
    const { s, subscribe } = friendNode();
    s.added = true;
    const refused = vi.fn();
    const node = vi.fn();
    const l = listenAgain(subscribe, node, refused);
    await vi.advanceTimersByTimeAsync(0);
    s.added = false;
    s.cancel();
    expect(refused).toHaveBeenCalledTimes(1);
    s.added = true;
    await vi.advanceTimersByTimeAsync(WAITING_MS);
    expect(node).toHaveBeenCalledTimes(2);
    l.stop();
  });

  it("asks for nothing while the window is hidden, or once stopped", async () => {
    const { s, subscribe } = friendNode();
    let hidden = true;
    const l = listenAgain(subscribe, () => {}, () => {}, () => hidden);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(s.asked).toBe(1);
    hidden = false;
    await vi.advanceTimersByTimeAsync(WAITING_MS);
    expect(s.asked).toBe(2);
    l.stop();
    l.again();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(s.asked).toBe(2);
  });
});

describe("how the Pack uses it", () => {
  it("accepting sends a request back, after the accept the rules check it against", () => {
    const f = src("./useFriends.ts");
    const body = f.slice(f.indexOf("const addBack"), f.indexOf("const dismissRequest"));
    const accept = body.indexOf("await update(ref(db)");
    expect(accept).toBeGreaterThan(-1);
    expect(body.indexOf("sendFriendRequest(currentUserId, fromUid)")).toBeGreaterThan(accept);
  });

  it("a request from a friend asks for their nodes again", () => {
    expect(src("../screens/ThePack.tsx")).toContain("for (const id of ids) askAgain.current.get(id)?.();");
  });
});
