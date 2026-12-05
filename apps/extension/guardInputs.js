// The parts of a users/{uid} snapshot that Web Guard acts on. The listener is on
// the whole node, so every write under it (the desktop's devices, balance,
// presence, history, this extension's own extension_state) raises a snapshot.
// Only one that changes these is acted on: a desktop that rewrote balance ten
// times a second ran the handler, rewrote the rules, the stored state and the
// toolbar icon, and reset the check-in timer each time (1.3.2 T9).
// No chrome.* here, so it can be tested.

/** A string that changes exactly when something Web Guard decides from changes. */
export function guardInputsKey(data) {
  return JSON.stringify([
    data?.config?.focusActive === true,
    data?.isLocked === true,
    typeof data?.emergencyUnlock?.expiry === "number" ? data.emergencyUnlock.expiry : null,
    data?.sessionState ?? null,
    data?.customBlocks ?? null,
    data?.removedDefaults ?? null,
    data?.permanentBlocks ?? null,
  ]);
}
