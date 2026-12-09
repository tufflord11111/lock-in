// Session times in sessionState are SERVER time (desktop-sync): every device
// writes them from Firebase's clock, so they mean the same moment everywhere.
// Web Guard decides with this PC's clock (Date.now()) all through, as do the
// desktop app's own replies to its beats. So the server times are turned into
// this PC's clock once, as the snapshot comes in, with Firebase's estimate of
// the difference (.info/serverTimeOffset: server = local + offset). A laptop
// clock 10 minutes fast or slow then neither ends a session early nor holds
// it late. No chrome.* here, so it can be tested.

const SERVER_TIMES = ["endTime", "bailoutEnd", "startedAt"];

/** This PC's clock reading at server time `serverMs`. */
export function toLocal(serverMs, offsetMs) {
  return serverMs - (Number.isFinite(offsetMs) ? offsetMs : 0);
}

/**
 * The users/{uid} snapshot with sessionState's times in this PC's clock. A copy:
 * the snapshot itself is left as Firebase gave it.
 */
export function withLocalSessionTimes(data, offsetMs) {
  const s = data?.sessionState;
  if (!s || typeof s !== "object") return data;
  const local = { ...s };
  for (const key of SERVER_TIMES) {
    if (typeof s[key] === "number") local[key] = toLocal(s[key], offsetMs);
  }
  return { ...data, sessionState: local };
}
