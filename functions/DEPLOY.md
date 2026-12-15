# Deploying the Functions (not done yet: needs the founder's OK)

This file covers `onSessionStateWritten` (`src/index.ts`). It wakes the user's Android phones with a
data-only FCM message when `users/{uid}/sessionState` changes (`src/sessionWake.ts`). The billing Functions
(`verifyPlayPurchase`, `onPlayRtdn`, `createCheckoutSession`, `createPortalSession`, `stripeWebhook`) have their own
setup and deploy steps in [BILLING.md](BILLING.md).

## What it reads, writes and sends
- **Trigger:** every write under `users/{uid}/sessionState`, from any client. Writes that change none of `isActive`, `id`,
  `endTime`, `startedAt`, `bailoutEnd`, `bailoutBy`, `guard` stop there, with no read.
- **Reads:** `users/{uid}/devices` (one read per meaningful write).
- **Sends:** one FCM message per Android device of that user with an `fcmToken`, skipping the device whose own write it
  was. Tokens are stored by the phone (0.5+) at `users/{uid}/devices/{deviceId}/fcmToken` with `platform: "android"`.
  Data only, no notification: `{t: "session", id, active: "1"|"0"}`, high priority, `collapseKey: "session"`, ttl =
  time left (1 h to 24 h). Nothing else about the session goes over FCM; the phone reads `sessionState` itself.
- **Writes:** only `users/{uid}/devices/{id}/fcmToken` → null, in a transaction, when FCM says that token is dead
  (unregistered or invalid) and it hasn't been replaced meanwhile.
- **Logs:** `session wake` with counts (sent, failed, pruned). No uid, token or session content.

## What it deploys as
Checked by `test/deployConfig.test.ts`, which loads the module the way a deploy does:

| Setting | Value |
|---|---|
| Region | `asia-southeast1` (same as the database) |
| Trigger | RTDB `google.firebase.database.ref.v1.written` on `users/{uid}/sessionState` |
| Database instance | `synchrofocus-ac0f2-default-rtdb` (explicit) |
| Retry | off (a lost wake-up is caught up by the phone on its next open/tick) |
| Memory / CPU | 256 MiB (about 1/6 vCPU) |
| Timeout | 30 s |
| Max instances | 5 |
| Min instances | 0 (nothing runs, nothing is billed, between events) |

The emulator can't run a trigger outside us-central1, so under `FUNCTIONS_EMULATOR` only, the trigger uses
us-central1 and the demo project's instance. `npm run e2e` covers that path.

## FCM: both Android packages
`com.lockin.android` and `com.lockinme.android` are two apps in the same Firebase project, with the same FCM
sender id (project number 987876678302). The Function sends with the project's Admin SDK, so a token from either app
works. Debug builds are `com.lockin.android.debug`, a third app in the same project (it's in google-services.json), so
their tokens work too. Released 0.2.0 and 0.3.0 have no FCM
at all, so they never write a token.

## 1. APIs a first deploy enables
`firebase deploy` turns these on by itself if they're off. To check or enable them ahead of time, sign in to gcloud
with an account that owns the project (gcloud on this PC is signed in to a different account):

```powershell
gcloud services list --enabled --project synchrofocus-ac0f2 --filter="config.name:(cloudfunctions.googleapis.com OR cloudbuild.googleapis.com OR artifactregistry.googleapis.com OR eventarc.googleapis.com OR run.googleapis.com OR pubsub.googleapis.com OR fcm.googleapis.com)"
```

```powershell
gcloud services enable cloudfunctions.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com eventarc.googleapis.com run.googleapis.com pubsub.googleapis.com fcm.googleapis.com --project synchrofocus-ac0f2
```

## 2. Artifact Registry cleanup policy
Each deploy stores a container image. Keep 1 day of images in asia-southeast1:

```powershell
firebase functions:artifacts:setpolicy --location asia-southeast1 --days 1 --project synchrofocus-ac0f2
```

The repository is created by the first deploy, so if this says it doesn't exist yet, run it right after the first
deploy. Without a policy the deploy asks about one interactively.

## 3. Deploy
```powershell
cd C:\dev\lock-in-android-sync-05
firebase deploy --only functions:onSessionStateWritten --project synchrofocus-ac0f2
```

It runs `npm run build` first (firebase.json predeploy). `--only functions:onSessionStateWritten` deploys only this
Function and never the database rules.

Afterwards:
```powershell
firebase functions:list --project synchrofocus-ac0f2
firebase functions:log --only onSessionStateWritten --project synchrofocus-ac0f2
```

Rollback (removes the Function; phones still catch up on open/tick):
```powershell
firebase functions:delete onSessionStateWritten --region asia-southeast1 --project synchrofocus-ac0f2
```

## Cost (rough, US$; check the current Cloud Run price list)
Cloud Functions 2nd gen is billed as Cloud Run. asia-southeast1 is a Tier 2 region: about $0.0000336 per vCPU-second,
$0.0000035 per GiB-second, $0.40 per million requests.

Assumptions: every `sessionState` write runs the Function once, including writes it then ignores. About 2 sessions a
day per active user, 2–3 writes per session (start, maybe a fuse, end), so about 150 runs per active user per month.
Each run is billed about 1 s (conservative: most runs are well under that, cold starts are a few seconds):
0.167 vCPU-s + 0.25 GiB-s + 1 request ≈ $0.0000069, about $7 per million runs.

| Active users | Runs / month | Before free tier | After the free tier |
|---|---|---|---|
| 50 (testers) | 7,500 | ~$0.05 | $0 |
| 100 | 15,000 | ~$0.10 | $0 |
| 1,000 | 150,000 | ~$1.05 | $0 |
| 10,000 | 1,500,000 | ~$10.40 | ~$2.50 |

- Free tier (per billing account, per month, if it applies to this region): 2M requests, 180,000 vCPU-s, 360,000 GiB-s.
- Cloud Build: one deploy is a minute or two of build time, inside the free build minutes.
- Artifact Registry: one image (a few hundred MB) with the 1-day policy, inside the 0.5 GB free storage.
- Eventarc for RTDB triggers, FCM sends: no charge. Each run reads `users/{uid}/devices` (a few hundred bytes of
  RTDB download).
- The S$5 (~US$3.70) cap covers roughly 3,500 active users before any free tier.
- A Google Cloud budget only alerts; it doesn't stop spend unless an automated action is attached to it.
  `maxInstances: 5` bounds the worst case: 5 instances busy all month would be about $75, which a bug writing
  sessionState in a loop could cause. Watch `functions:log` after the deploy.

## Budget and cap (checked read-only in the Cloud console, 2026-12-08)
- The project is linked to a billing account (Blaze).
- Budget "Firebase Project synchrofocus-ac0f2": monthly, $2.50, alerts at 50/90/100 %. Alerts only. Spend so far $0.00.
- Budget "Generated spend cap (Firebase Console)": monthly, $5.00, alerts at 50/80/100 %, spend cap **Configured**.
  Spend so far ~$0.00.
- An enforced cap pauses the project's billed services when it's hit, and lifts at the start of the next month.
  At $5 that's far above what 50 testers cost (cents), but a write loop could reach it. Check before raising
  maxInstances whether a pause would also stop the database for every user.

