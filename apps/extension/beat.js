// The heartbeat to the Lock-In desktop app. No chrome.* here, so it can be tested
// without a browser. The port must match heartbeat.rs.

export const BEAT_URL = "http://127.0.0.1:47823/beat";

/**
 * Which browser this is. Anything it can't name reports "chromium", which the
 * app treats as no heartbeat: being wrongly closed is the safe failure.
 */
export function browserFromBrands(brands, hasBraveApi = false) {
  const names = (brands ?? []).map((b) => b.brand);
  if (hasBraveApi || names.includes("Brave")) return "brave";
  if (names.includes("Microsoft Edge")) return "edge";
  if (names.includes("Google Chrome")) return "chrome";
  return "chromium";
}

/** Every kind of window Web Guard can see, so its count is never short of Windows'. */
export const WINDOW_TYPES = ["normal", "popup", "app", "devtools"];

/**
 * The beat's body. profileId tells the app which profile this copy runs in
 * (a random id kept in this profile's storage); windows is how many windows it
 * can see, so the app can tell when the browser shows one it can't: a Guest
 * window, another profile without Web Guard, or Incognito when it isn't allowed.
 */
export function beatBody({ browser, version, incognitoAllowed, uid, profileId, windows, locked, hostAccess }) {
  return {
    // Whether it is blocking session sites now, and can reach every site: the
    // app closes a browser whose Web Guard can't (1.3.1).
    locked: locked === true,
    hostAccess: hostAccess === true,
    browser,
    version,
    incognitoAllowed: incognitoAllowed === true,
    uid: uid ?? null,
    profileId: typeof profileId === "string" ? profileId : null,
    windows: Number.isInteger(windows) && windows >= 0 ? windows : null,
  };
}

/**
 * Runs `fn` one call at a time, in call order. Check-ins go through this so
 * each one reads `locked` only after the reply to the one before it has been
 * acted on: two in flight at once let the second report "not blocking" right
 * after the app had told the first a session is live, and the app took that
 * as Web Guard not blocking (1.3.2). A failed call doesn't stop the next.
 *
 * At most one call waits: calls made while one is already waiting join it (with
 * the latest arguments), since it builds its body when it starts anyway. A
 * queue that only grew put every check-in behind a pile of earlier ones when
 * something called this many times a second (1.3.2 T9).
 */
export function oneAtATime(fn) {
  let running = false;
  let waiting = null; // { promise, resolve, reject, args }
  const start = (args) => {
    running = true;
    return Promise.resolve()
      .then(() => fn(...args))
      .finally(() => {
        running = false;
        if (waiting) {
          const next = waiting;
          waiting = null;
          start(next.args).then(next.resolve, next.reject);
        }
      });
  };
  return (...args) => {
    if (!running) return start(args);
    if (waiting) {
      waiting.args = args;
      return waiting.promise;
    }
    let resolve, reject;
    const promise = new Promise((res, rej) => { resolve = res; reject = rej; });
    waiting = { promise, resolve, reject, args };
    return promise;
  };
}

/**
 * Calls `fn` `ms` after the first of a burst of calls; calls before it fires
 * don't move it. This replaced a debounce whose timer every call reset: a
 * listener firing more often than every `ms` held the check-in back for good,
 * and the desktop closed the browser for a missing check-in (1.3.2 T9).
 */
export function soon(fn, ms, timers = globalThis) {
  let timer = null;
  return () => {
    if (timer !== null) return;
    timer = timers.setTimeout(() => {
      timer = null;
      fn();
    }, ms);
  };
}
