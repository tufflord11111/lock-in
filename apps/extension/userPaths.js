// The parts of users/{uid} Web Guard reads, listened to one by one instead of
// the whole node (desktop-sync): the whole node also carries session history,
// devices, friends and the rest, which Web Guard never reads and which cost
// download on every change. No chrome.* here, so it can be tested.

/** Every child of users/{uid} the worker reads (background.js and sessionSites.js). */
export const USER_PATHS = [
  "config",          // config.focusActive, and its presence (a deleted account has none)
  "sessionState",    // endTime, guard, bailoutEnd, blockedUrls (sessionHold.js, sessionSites.js)
  "isLocked",
  "emergencyUnlock",
  "customBlocks",
  "removedDefaults",
  "permanentBlocks",
];

/**
 * Puts the per-path listeners back together into the users/{uid} shape the
 * worker always read. `onSnapshot(data)` runs once every path has delivered
 * its first value, then after each change. Changes that arrive together (one
 * multi-path update: sessionState and config/focusActive at a session's end)
 * are delivered as one snapshot, on the next microtask, so the worker never
 * acts on half of one.
 */
export function createUserSnapshot(onSnapshot, defer = (fn) => queueMicrotask(fn)) {
  const values = new Map();
  let scheduled = false;
  let stopped = false;

  const flush = () => {
    scheduled = false;
    if (stopped || values.size < USER_PATHS.length) return;
    const data = {};
    for (const [path, value] of values) {
      if (value !== null && value !== undefined) data[path] = value;
    }
    // users/{uid} with none of them reads as null, as the whole-node snapshot did.
    onSnapshot(Object.keys(data).length ? data : null);
  };

  return {
    /** A listener's value for one path. */
    set(path, value) {
      if (stopped || !USER_PATHS.includes(path)) return;
      values.set(path, value);
      if (!scheduled) {
        scheduled = true;
        defer(flush);
      }
    },
    stop() {
      stopped = true;
    },
  };
}
