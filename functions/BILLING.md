# Billing: setup and deploy (nothing here has been run)

Lock-In Pro is a hard paywall. **Yearly S$44.98 with a 7-day free trial** (once per account, yearly only).
**Monthly S$7.98, no trial.** One subscription, from Google Play or from Stripe on the web, unlocks phone and PC
on the same account. Windows accounts created on or before 31 Dec 2026 23:59:59 (Singapore) are grandfathered.

Everything below is for the founder to do by hand. No command in this file has been run, no Function is deployed, and
Stripe stays in **TEST mode** until you deliberately switch it. PowerShell lines are one per line, with no `&&`.

## Model as of 9 Dec 2026

These rules apply now. Where `docs/sync-paywall/DESIGN.md` disagrees (it predates them), these win.

- **Whole-account entitlement.** One active subscription from either Google Play or Stripe unlocks the phone and
  the PC on the same Lock-In account. `/entitlements/$uid` has no per-platform field. An account can hold only
  one subscription: the server refuses to sell a second one from the other store (`alreadyActive`).
- **Trial once per account.** The 7-day free trial is on yearly only, and each Lock-In account gets it once,
  whichever store it trials on. `trialUsed` turns true the first time either store reports a trial and never
  turns false. Stripe Checkout adds the trial only while `trialUsed` is not true. Play applies its own
  eligibility rule per Google account, which doesn't know about Lock-In accounts, so the app must enforce this
  rule (below).
- **Legacy cutoff.** Windows accounts that Firebase Auth created at or before **2026-12-31T23:59:59+08:00** get
  `{active: true, plan: "legacy", source: "legacy"}` from the one-off script (section 7). Legacy never expires
  and, like any entitlement, covers the whole account. Accounts created after the cutoff pay.

**What the Android app must do:**
1. **Read `/entitlements/$uid` before opening Play billing.** If `active` is true, don't launch the billing flow.
   Show who the account is already subscribed through (`source`) instead. A purchase the server refuses this
   way is never acknowledged, and Google refunds it after 3 days.
2. **When `trialUsed` is true, launch the yearly base plan WITHOUT the `trial-7d` offer.** From
   `ProductDetails.subscriptionOfferDetails`, pick the entry whose `basePlanId == "yearly"` and `offerId == null`
   (the base plan itself), and pass its `offerToken`, not the `trial-7d` one. Without this, someone who
   trialed on the web, or on another Google account, gets a second free week through Play.

## What gets deployed

| Function | Kind | What it does |
|---|---|---|
| `verifyPlayPurchase` | callable | `{purchaseToken, productId}`: checks the purchase with Google Play, writes the entitlement, acknowledges |
| `onPlayRtdn` | Pub/Sub, topic `play-rtdn` | Play notifications: re-reads the subscription and rewrites the entitlement |
| `createCheckoutSession` | callable | `{plan}`: returns a Stripe Checkout URL |
| `createPortalSession` | callable | returns a Stripe customer-portal URL (card, plan, cancel) |
| `stripeWebhook` | HTTPS | Stripe events: signature-checked, idempotent by event id |
| `pruneBillingEvents` | scheduled, Mondays 03:00 Singapore | deletes `/stripeEvents` and `/rtdnSeen` records older than 60 days |

All six run in `asia-southeast1` (same region as the database and `onSessionStateWritten`) on Node 24, with
256 MiB, a 30–60 s timeout and 5–10 max instances. `test/deployConfig.test.ts` checks this. Clients call the
callables with `getFunctions(app, "asia-southeast1")`.

**No rules deploy is needed.** `/entitlements/$uid` is already owner-read and write-false in the live rules
(`rules-2026-12-03`). The root denies every other path, so the server-only nodes below need no rule.

## Data

`/entitlements/$uid`: the owner can read it, and only these Functions and the legacy script write it.
```
{ active: bool,
  plan: "yearly" | "monthly" | "legacy",
  source: "play" | "stripe" | "legacy",
  status: "trial" | "active" | "grace" | "on_hold" | "canceled" | "expired",
  trialUsed: bool,            // sticky: once true, never false again, whichever store set it
  trialEndsAt: ms,            // only while in a trial
  currentPeriodEnd: ms,       // absent for legacy
  updatedAt: ms }
```
Apps gate on `active`. Use `status` for wording: grace means "payment problem, still unlocked", on_hold means
"payment failed, locked", canceled means "won't renew, unlocked until currentPeriodEnd".

Server-only nodes (clients can't read or write any of them):
`/billing/$uid/{owner,play,stripe}`, `/billingConflicts/$uid`, `/purchaseTokens/$sha256(token)`, `/rtdnSeen/$id`,
`/stripeCustomers/$customerId`, `/stripeEvents/$eventId`.

**One subscription per account.** If an account already has an active entitlement, `createCheckoutSession`
returns `{alreadyActive: true, source}` and `verifyPlayPurchase` returns the same. In the Play case the purchase
is not acknowledged, so **Google refunds it automatically after 3 days**. The Android app should read
`/entitlements/$uid` before it launches the billing flow, so this almost never happens. If two active
subscriptions still happen (a race), the first one keeps the entitlement and the second is recorded under
`/billingConflicts/$uid` for you to refund by hand.

## 1. Stripe (TEST mode)

In the Stripe dashboard, with **Test mode** on:

1. **Product:** "Lock-In Pro".
2. **Prices:** both recurring, currency SGD, no trial on the price (the trial is added per checkout):
   - Yearly, S$44.98 every year. The test id is `price_1Ukcj3Q0JHiR8QSQDzB3RJan`.
   - Monthly, S$7.98 every month. The test id is `price_1UkcjmQ0JHiR8QSQsqxZTj95`.
3. **Customer portal** (Settings → Billing → Customer portal):
   - Allow: update payment method, cancel at the end of the period, switch plan between the two prices, invoice history.
   - Default return URL: `https://lockinme.com/pro`.
4. **Webhook endpoint** (Developers → Webhooks → Add endpoint):
   - URL: `https://asia-southeast1-synchrofocus-ac0f2.cloudfunctions.net/stripeWebhook`. It exists only after the deploy in step 6.
   - API version: the one the SDK pins (`2026-11-18.endive`, stripe-node 23.3.0). The code reads invoices from the older shape too.
   - Events, exactly these five:
     - `checkout.session.completed`
     - `customer.subscription.created`
     - `customer.subscription.updated`
     - `customer.subscription.deleted`
     - `invoice.payment_failed`
   - Copy its **signing secret** (`whsec_…`) for the next step.
5. **Settings → Billing → Subscriptions and emails:** turn on Smart Retries. This makes Stripe retry a failed card, and the
   subscription is `past_due` (shown as grace) while it does. Then choose "mark the subscription as unpaid" (shown as
   on_hold) or "cancel" (shown as expired).

## 2. Secrets and params

Secrets go into Secret Manager. Each command prompts for the value, so paste the **test** key when asked
(`sk_test_…` or a restricted `rk_test_…`, then the `whsec_…` from step 1.4):

```powershell
firebase functions:secrets:set STRIPE_SECRET_KEY --project synchrofocus-ac0f2
```
```powershell
firebase functions:secrets:set STRIPE_WEBHOOK_SECRET --project synchrofocus-ac0f2
```

The price ids are params, not secrets. Put them in `functions/.env.synchrofocus-ac0f2` (the deploy reads it; if
the file is missing, the deploy asks for the values and writes it). Test-mode values:

```powershell
Set-Content -Encoding utf8 C:\dev\lock-in-billing\functions\.env.synchrofocus-ac0f2 "STRIPE_PRICE_YEARLY=price_1Ukcj3Q0JHiR8QSQDzB3RJan"
```
```powershell
Add-Content -Encoding utf8 C:\dev\lock-in-billing\functions\.env.synchrofocus-ac0f2 "STRIPE_PRICE_MONTHLY=price_1UkcjmQ0JHiR8QSQsqxZTj95"
```

Check that the secrets are there. These commands print versions, not values:
```powershell
firebase functions:secrets:get STRIPE_SECRET_KEY --project synchrofocus-ac0f2
```
```powershell
firebase functions:secrets:get STRIPE_WEBHOOK_SECRET --project synchrofocus-ac0f2
```

## 3. Google Play: product

Play Console → Lock-In (`com.lockin.android`) → Monetize → Subscriptions:

- Product id `lockin_pro`.
- Base plan `yearly`: auto-renewing, every 1 year, S$44.98, grace period 7 days, account hold on.
  - Offer `trial-7d`: free trial of 7 days. Eligibility: new customer acquisition, for people who have never had this subscription.
- Base plan `monthly`: auto-renewing, every 1 month, S$7.98, grace period 7 days, account hold on. No offers.

## 4. Google Play: API access for the Functions

The Functions call the Play Developer API as their runtime service account (2nd gen default:
`<PROJECT_NUMBER>-compute@developer.gserviceaccount.com`). Confirm it in the Cloud console after the first deploy:
Cloud Run → verifyPlayPurchase → Security.

1. Enable the API:
   ```powershell
   gcloud services enable androidpublisher.googleapis.com --project synchrofocus-ac0f2
   ```
2. Play Console → Users and permissions → Invite new users. Enter the service account's email. Under App
   permissions add Lock-In and grant:
   - View app information (read-only)
   - View financial data, orders, and cancellation survey responses
   - Manage orders and subscriptions

   Save. It can take up to a day before the API stops answering 401/403.

## 5. Google Play: real-time notifications (Pub/Sub)

1. Create the topic, then let Google Play publish to it:
   ```powershell
   gcloud pubsub topics create play-rtdn --project synchrofocus-ac0f2
   ```
   ```powershell
   gcloud pubsub topics add-iam-policy-binding play-rtdn --member="serviceAccount:google-play-developer-notifications@system.gserviceaccount.com" --role="roles/pubsub.publisher" --project synchrofocus-ac0f2
   ```
2. Play Console → Lock-In → Monetize with Play → Monetization setup → Real-time developer notifications:
   - Topic name: `projects/synchrofocus-ac0f2/topics/play-rtdn`.
   - Notification content: subscriptions and voided purchases.
   - Save, then **Send test notification** after the deploy. `functions:log --only onPlayRtdn` should show
     `play rtdn {outcome: "test"}`.

## 6. Deploy (NOT run; needs your OK)

APIs the first deploy turns on by itself if they're off: Secret Manager, Pub/Sub, Eventarc, Cloud Run and
Cloud Scheduler (for `pruneBillingEvents`; DEPLOY.md lists the others).

```powershell
cd C:\dev\lock-in-billing
```
```powershell
firebase deploy --only "functions:verifyPlayPurchase,functions:onPlayRtdn,functions:createCheckoutSession,functions:createPortalSession,functions:stripeWebhook,functions:pruneBillingEvents" --project synchrofocus-ac0f2
```

This deploys only those six Functions. It doesn't touch `onSessionStateWritten` or the database rules.
Afterwards:
```powershell
firebase functions:list --project synchrofocus-ac0f2
```
```powershell
firebase functions:log --only stripeWebhook --project synchrofocus-ac0f2
```

To smoke-test the webhook, run the Stripe CLI in test mode: `stripe trigger customer.subscription.updated`. The
endpoint should answer 200 with `outcome: "unknown-customer"`, because the subscription the CLI creates belongs to
no Lock-In account. Stripe's webhook page shows the response.

Rollback (deletes the billing Functions; entitlements already written stay):
```powershell
firebase functions:delete verifyPlayPurchase onPlayRtdn createCheckoutSession createPortalSession stripeWebhook pruneBillingEvents --region asia-southeast1 --project synchrofocus-ac0f2
```

## 7. Legacy accounts (NOT run)

`scripts/legacyGrandfather.ts` marks Windows accounts that Auth created on or before the cutoff
(2026-12-31T23:59:59+08:00) as `{active: true, plan: "legacy", source: "legacy"}`. It counts an account as
"Windows" if it has a Windows device, desktop-only data, or untagged desktop session history (see the file
header). Accounts that already have an active subscription are left alone. Run it after the cutoff, signed in to
gcloud as an owner of the project. The first run is a dry run and prints counts only:

```powershell
gcloud auth application-default login
```
```powershell
$env:GOOGLE_CLOUD_PROJECT = "synchrofocus-ac0f2"
```
```powershell
cd C:\dev\lock-in-billing\functions
```
```powershell
npm run legacy:dry
```

Only when the counts look right:
```powershell
node build/scripts/legacyGrandfather.js --apply
```

## 8. What the apps still need (not part of this branch)

- **Android:**
  - Billing Library: product `lockin_pro`. `setObfuscatedAccountId(sha256Hex(uid))` on every `launchBillingFlow`; without it `verifyPlayPurchase` refuses the purchase.
  - After a purchase, and at start-up for each purchase `queryPurchasesAsync` returns, call `verifyPlayPurchase` in `asia-southeast1`.
  - Read `/entitlements/$uid` and gate on `active`. Read it before offering the purchase too.
- **Web/desktop:**
  - The Pro page calls `createCheckoutSession({plan})` and opens the URL it returns. If the answer is `{alreadyActive}`, it shows "you already have Pro (via Google Play)" instead.
  - "Manage subscription" calls `createPortalSession()`.
  - Pages are needed at `https://lockinme.com/pro/done`, `/pro/cancel` and `/pro`.
- Both apps keep the free floor and the offline grace described in `docs/sync-paywall/DESIGN.md`.

## 9. Going live (later, deliberately)

1. In Stripe live mode, create the same product, prices, portal settings and webhook endpoint (same URL and events). Live mode has its own signing secret.
2. Set the live values:
   ```powershell
   firebase functions:secrets:set STRIPE_SECRET_KEY --project synchrofocus-ac0f2
   ```
   ```powershell
   firebase functions:secrets:set STRIPE_WEBHOOK_SECRET --project synchrofocus-ac0f2
   ```
3. Put the live price ids in `.env.synchrofocus-ac0f2`, then redeploy with the step 6 command.
4. Test-mode entitlements already written have `source: "stripe"` like live ones. Delete any test accounts'
   `/entitlements` and `/billing` entries before launch.

## Tests

```powershell
cd C:\dev\lock-in-billing\functions
```
```powershell
npm test
```
```powershell
npm run test:emu
```
```powershell
cd C:\dev\lock-in-billing\apps\firebase-rules-tests
```
```powershell
npm test
```

`npm test` runs the unit tests: every handler with Google Play and Stripe faked, and no network.
`npm run test:emu` runs the handlers on the database emulator through the Admin SDK, then has clients try 116
ways to write `/entitlements` under the real rules. The rules suite's `billing.test.cjs` proves that no caller can
write any field of any entitlement in 55 different shapes.
