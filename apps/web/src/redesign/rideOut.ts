/**
 * Ride it out (1.4, as Android 0.6's Bailout.rideOut): from 5:00 left, 5:00
 * included, the session screen offers no break, because a fuse lit then
 * couldn't burn down before the session's own end. Rust refuses one too
 * ("too-late", integrity::RIDE_OUT_MS), so this only decides what is shown.
 */
export const RIDE_OUT_MS = 5 * 60_000;

export const inRideOut = (remainingMs: number): boolean => remainingMs <= RIDE_OUT_MS;

/** Whole minutes left, rounded up, while more than a minute is: Android's minutesUp. */
export const minutesUp = (remainingMs: number): number | null =>
  remainingMs > 60_000 ? Math.ceil(remainingMs / 60_000) : null;
