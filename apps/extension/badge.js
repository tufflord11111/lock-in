// The toolbar icon and its title. setIcon with paths makes Chrome fetch every
// size of the icon again on each call, even when it is already showing: called
// on every Firebase snapshot and every keepAlive, that was four requests a time,
// some 35,000 in 15 minutes behind the balance loop (1.3.2 T9). The icon is now
// set only when what it shows changes. No chrome.* here (the action API is
// passed in), so it can be tested.

export const ICON_LOCKED = { 16: "icon16.png", 32: "icon32.png", 48: "icon48.png", 128: "icon128.png" };
export const ICON_IDLE = { 16: "icon16-idle.png", 32: "icon32-idle.png", 48: "icon48-idle.png", 128: "icon128-idle.png" };

/**
 * Returns update({ force }): shows `isLocked()` on `action`, if it isn't shown
 * already. `force` sets it anyway, for when the browser may have put the
 * manifest's icon back (startup, install). A failed set is tried again next time.
 */
export function makeBadge(isLocked, action) {
  let shown = null; // true/false as shown; null when not known
  return function update({ force = false } = {}) {
    const locked = isLocked() === true;
    if (!force && shown === locked) return;
    shown = locked;
    const forget = () => { shown = null; };
    Promise.resolve(action.setIcon({ path: locked ? ICON_LOCKED : ICON_IDLE })).catch(forget);
    Promise.resolve(action.setTitle({ title: locked ? "Lock-In: locked in" : "Lock-In: idle" })).catch(forget);
  };
}
