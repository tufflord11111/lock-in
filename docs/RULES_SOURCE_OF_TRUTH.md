# Realtime Database rules: source of truth

**The live rules on `synchrofocus-ac0f2` are the tag `rules-2026-12-15`** (commit `af644be` on `sync-v1`, deployed
15 Dec 2026 at about 14:59 Singapore time). A read-back right after the deploy parsed equal to that commit's
`docs/sync/database.rules.merged.json`.

They are `rules-2026-12-14` plus a shape check on `config/weeklyGoalNext` (`{goal: 0|3|5|7, from: "YYYY-MM-DD"}`, nothing
else). `rules-2026-12-14` was `rules-2026-12-03` plus the paywall switch, the honest-minutes rules and the sync spec's
rules, with size limits on text that had none.

Files from the 15 Dec deploy, in `C:\dev\lock-in-backups\`:
- `rules-20261215-144037.json`: the live rules just before the deploy (= `rules-2026-12-14`).
- `live-after-20261215.json`: the live rules read back just after the deploy (= `rules-2026-12-15`).
- `rollback-rules\`: a copy of `rules-20261215-144037.json` with a `firebase.json`, ready to deploy (see Rolling back). The file is a copy of `docs/sync/database.rules.merged.json`, the one rules file the phone and the
laptop share (contract: `docs/sync/SYNC_SPEC.md`). `sync-spec.test.cjs` fails if the two files differ.

Before any deploy, the released clients' writes are replayed against the file in
`apps/firebase-rules-tests/v131-compat.test.cjs` (desktop 1.3.1, Android 0.2.0 and 0.3.0).

## Rules for anyone deploying rules
- **Start from the tag `rules-2026-12-15`**, or from a later rules tag that itself starts from it. Check with:
  `git merge-base --is-ancestor rules-2026-12-15 HEAD`. (That tag doesn't descend from `rules-2026-12-03`; its rules were
  compared with live path by path instead.)
- **Never deploy `master`'s `database.rules.json`.** It is older than v1.3.1 and would drop the session freeze,
  friends, study and Pro-interest rules.
- **Don't deploy an older ruleset again** (hardening-1.3.2, `rules-2026-12-03`, or a branch that still carries one), except
  as the rollback below. It would drop the Pack, schedules, weekly goal (and its `weeklyGoalNext` check), per-device presence and paywall rules. Rules changes
  on any branch go into one ruleset: merge them onto the tag, run every suite, tag the result.
- **Check what is live before deploying.** Fetch the live rules (read-only):
  `firebase database:get /.settings/rules --project synchrofocus-ac0f2 -o live.json`.
  Compare them with the tag's `database.rules.json`. On 3 Dec, live changed between the safety check and the dry run.
- **Run every suite first**, one at a time on the emulator (`--project demo-lockin`, never the default project):
  `cd apps/firebase-rules-tests; npm test`. That runs structure, v131-compat, rules, b2, phaseb, research, caps, sync-paywall,
  desktopsync, paywall-config, honest-minutes and sync-spec.
- **Dry run before every deploy:** `firebase deploy --only database --project synchrofocus-ac0f2 --dry-run`.
- **Deploy only with the owner's OK.**
- **Tag what you deployed.** Tag it `rules-YYYY-MM-DD` and update the first line of this file.

## Rolling back
The previous live rules (`rules-2026-12-14`) are ready in `C:\dev\lock-in-backups\rollback-rules`, a copy of what was live
just before the 15 Dec deploy (`rules-20261215-144037.json`). Only with the owner's OK:

```powershell
cd C:\dev\lock-in-backups\rollback-rules
firebase deploy --only database --project synchrofocus-ac0f2
```

If that folder is gone, the same rules are in the tag: `git show rules-2026-12-14:database.rules.json`. Rolling back
only drops the `weeklyGoalNext` check; clients still work, the waiting goal is just not shape-checked.

## History
| Tag | What | Deployed |
|---|---|---|
| `v1.3.1` | 1.3.1 B1/B2 session freeze, friends, study, Pro interest | yes (live until 3 Dec 2026 ~10:15) |
| hardening-1.3.2 `4c72c1b` | v1.3.1 + history minute caps (sessionHistory ≤ 300, androidSessionHistory ≤ 240), research ids must be push ids | yes (live from 3 Dec 2026 ~10:15) |
| `rules-2026-12-03` | the above + sessionHistory write-once with device tag, history grow-only and ≤ 1440/day, android-tagged records ≤ 1440, sessionState/devices validation, server-only entitlements | yes (live from 3 Dec 2026 ~11:30 to 14 Dec 2026 15:02) |
| `rules-2026-12-14` | the above + `/config/paywall/enabled` and `/config/paywall/launchedAt` (readable by anyone, written by no client; missing = off), `sessionDevices` and device heartbeats (honest minutes), `schedules`, `pack`, `config/weeklyGoal`, one presence row per device, `kind`/`schedule`/`deviceId` on history, size limits on text | yes (live from 14 Dec 2026 15:02 to 15 Dec 2026 ~14:59) |
| `rules-2026-12-15` | the above + `config/weeklyGoalNext` shape check (`goal` 0/3/5/7, `from` a `YYYY-MM-DD` date, no other children) | yes (live since 15 Dec 2026 ~14:59) |

## Minute caps (decided 3 Dec 2026)
- Records tagged `device:"android"`, in `sessionHistory` and `androidSessionHistory`: ≤ 1440 (Android schedules run up
  to 24 h; an overnight 22:00–06:00 one credits 480).
- Everything else keeps hardening-1.3.2's caps: `sessionHistory` ≤ 300, `androidSessionHistory` ≤ 240.
- `history/{date}` ≤ 1440 per date.
- An overnight session counts all its minutes on the local date it ends, on every client (no split at midnight).
