# Realtime Database rules: source of truth

**The live rules on `synchrofocus-ac0f2` come from the tag `rules-2026-12-03`.**

Deployed 3 Dec 2026 ~11:33 (Singapore); the live readback is byte-identical to the tag's file. It is hardening-1.3.2 (`4c72c1b`, deployed ~10:15) plus the sync and paywall additions
(`docs/sync-paywall/DESIGN.md`). Before it is deployed, every write the released clients make
(desktop 1.3.1, Android 0.2.0 and 0.3.0) is replayed against it in `apps/firebase-rules-tests/v131-compat.test.cjs`.

## Rules for anyone deploying rules
- **Start from the tag.** A branch that deploys `database.rules.json` must start from `rules-2026-12-03`,
  or from a later rules tag that itself starts from it. Check with:
  `git merge-base --is-ancestor rules-2026-12-03 HEAD`
- **Never deploy `master`'s `database.rules.json`.** It is older than v1.3.1 and would drop the session freeze,
  friends, study and Pro-interest rules.
- **Don't deploy `hardening-1.3.2`'s again either.** Its rules are live now, but deploying them again would drop the
  sync and paywall additions once the tag is live. Rules changes on any branch go into one ruleset: merge them onto
  the tag, run every suite, tag the result.
- **Check what is live before deploying.** Fetch the live rules (read-only):
  `firebase database:get /.settings/rules --project synchrofocus-ac0f2 -o live.json`.
  Compare them with the tag's parent ruleset. On 3 Dec, live changed between the safety check and the dry run.
- **Run every suite first**, one at a time on the emulator (`--project demo-lockin`, never the default project):
  `cd apps/firebase-rules-tests; npm test`. That runs structure, v131-compat, rules, b2, phaseb, research, caps, sync-paywall, billing,
  username-change, pack, desktopsync, honest-minutes, paywall-config and sync-spec.
- **Dry run before every deploy:** `firebase deploy --only database --project synchrofocus-ac0f2 --dry-run`.
- **Deploy only with the founder's OK.**
- **Tag what you deployed.** Tag it `rules-YYYY-MM-DD` and update the first line of this file.

## Rolling back
The previous live rules are hardening-1.3.2's (`4c72c1b`). A byte copy of them as live served them is
`C:\dev\lockin-rules-backups\live-20261203-112901-before.rules.json`.

```powershell
git show 4c72c1b:database.rules.json | Set-Content -Encoding utf8 database.rules.json
firebase deploy --only database --project synchrofocus-ac0f2
```

## History
| Tag | What | Deployed |
|---|---|---|
| `v1.3.1` | 1.3.1 B1/B2 session freeze, friends, study, Pro interest | yes (live until 3 Dec 2026 ~10:15) |
| hardening-1.3.2 `4c72c1b` | v1.3.1 + history minute caps (sessionHistory ≤ 300, androidSessionHistory ≤ 240), research ids must be push ids | yes (3 Dec 2026 ~10:15 to ~11:33) |
| `rules-2026-12-03` | the above + sessionHistory write-once with device tag, history grow-only and ≤ 1440/day, android-tagged records ≤ 1440, sessionState/devices validation, server-only entitlements | yes (live from 3 Dec 2026 ~11:33) |
| onboarding-v2 (Android branch, untagged): **the merged file**, also `docs/sync/database.rules.merged.json` | `rules-2026-12-03` + desktop-1.4's `sessionDevices`, `devices/*/lastSeen` and `kind` + billing-server's `/config/paywall` + the sync spec (docs/sync/SYNC_SPEC.md): `pack`, `schedules`, `presence/{deviceId}`, `config/weeklyGoal`, `deviceId`/`kind` on `sessionHistory`, an index on its `timestamp`, and length limits on typed text. Every suite from the three branches passes against it, plus `sync-spec.test.cjs` | no: needs your OK |

## Minute caps (decided 3 Dec 2026)
- Records tagged `device:"android"`, in `sessionHistory` and `androidSessionHistory`: ≤ 1440 (Android schedules run up
  to 24 h; an overnight 22:00–06:00 one credits 480).
- Everything else keeps hardening-1.3.2's caps: `sessionHistory` ≤ 300, `androidSessionHistory` ≤ 240.
- `history/{date}` ≤ 1440 per date.
- An overnight session counts all its minutes on the local date it ends, on every client (no split at midnight).
