import { minutesUp } from "./rideOut";

/**
 * Every line the 1.4 redesign shows, exactly as the spec has it
 * (docs/redesign/1.4-DESKTOP-REDESIGN.md). One place, so copy14.test.ts can
 * hold all of it to the honesty rules. L.White's name only where the spec puts it.
 */
export const C14 = {
  // Home
  ready: "Ready when you are.",
  lockIn: "Lock in",
  holdToLockIn: "Hold to lock in",
  minutes: (min: number) => `${min} min`,
  changeTime: "click the time to change it",
  changeTimeLabel: (min: number) => `Change the time, now ${min} minutes`,
  pickTime: "How long?",

  // Device row
  thisPc: "This PC",
  thisPcLocked: "This PC · locked",
  phone: "Phone",
  notConnected: "not connected",
  online: "online",
  offline: "offline",
  locked: "locked",
  more: (n: number) => `+${n}`,

  // Session
  until: (time: string) => `until ${time}`,
  forWhy: (why: string) => `for ${why}`,
  needBreak: "need a break?",
  /** In the last 5 minutes, instead of the break link: "Ends in 4 min, ride it out". */
  rideOut: (remainingMs: number) => {
    const m = minutesUp(remainingMs);
    return `Ends in ${m === null ? "under a minute" : `${m} min`}, ride it out`;
  },

  // Finish
  lockedIn: "Locked in.",
  minutesFor: (min: number, why: string | null = null) =>
    `${min} ${min === 1 ? "minute" : "minutes"}${why ? ` for ${why}` : ""}`,
  stoppedEarly: "Stopped early.",
  stillCount: (min: number) => `${min} ${min === 1 ? "minute" : "minutes"} still count.`,
  didntCount: "This one didn't count. That's fine.",
  onDevices: (n: number) => `Locked in on ${n} devices`,
  bothEach: (min: number) => `This PC and your phone, ${min} min each`,
  bothSplit: (pc: number, phone: number) => `This PC ${pc} min, your phone ${phone} min`,
  manyEach: (others: number, min: number) => `This PC and ${others} other devices, ${min} min each`,
  manySplit: (pc: number, others: number) => `This PC ${pc} min, and ${others} other devices`,
  pcOnly: "This PC only",
  connectPhone: "Connect your phone",
  phoneWasOffline: "Your phone was offline for this one.",
  phoneNotLocked: "Your phone wasn't locked for this one.",
  keptWatch: "L.White kept watch.",
  streakKeptWatch: (days: number) => `${days}-day streak ✓ · L.White kept watch.`,
  done: "Done",

  // Connect your phone
  connectTitle: "Connect your phone",
  connectBody:
    "Install Lock-In on your Android phone and sign in with the same account. Then they lock together when they're online.",
  signedInAs: (email: string) => `Signed in here as ${email}`,
  connectWaiting: "This changes by itself once your phone signs in.",
  connectOnline: "Connected. Your phone was seen just now.",
  connectOffline: "Connected. Your phone is offline right now.",
  androidSoon: "Android coming soon",
  androidSoonNote: "Lock-In for Android isn't on Google Play yet. The link will be here when it is.",
  getItOnPlay: "Get it on Google Play",
  copyLink: "Copy link",
  copied: "Copied",
  next: "Next",
  skip: "Skip for now",

  // Progress
  honest: (min: number) => `Honest minutes: ${min}`,
  honestNote: "Minutes when every connected device was locked.",
  pcOnlyMin: (min: number) => `This PC only: ${min} min`,
  pcOnlyNote: "Your phone wasn't locked for these.",
  streak: (days: number) => `${days}-day streak`,
  breakLeft: "1 break left today",
  breakUsed: "Today's break is used",
  thisWeek: (min: number) => `This week · ${min} min`,
  weekBarsLabel: (bars: number[]) =>
    `This week: ${["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
      .map((d, i) => `${d} ${bars[i] ?? 0} min`)
      .join(", ")}`,
} as const;

/** "Phone · online": a device pill's text. */
export const pill = (name: string, state: string) => `${name} · ${state}`;
