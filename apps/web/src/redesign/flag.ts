/**
 * The 1.4 redesign (docs/redesign/1.4-DESKTOP-REDESIGN.md), on only in a web
 * build made with VITE_REDESIGN_14=1. No script in the repo sets it, so every
 * release build is made with it off and shows today's screens (flag.test.ts
 * checks the scripts). Off, none of the redesign's reads or writes run.
 */
export const REDESIGN_14 = import.meta.env.VITE_REDESIGN_14 === "1";
