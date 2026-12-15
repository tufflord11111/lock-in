# Lock-In Pro on Android: billing plan (design only)

Status: plan, no code. v0.1 ships the **waitlist** only (no billing): `users/$uid/proInterest`.

Items marked **DECIDE** need the founder.

## 1. Library

- **Version:** Google Play Billing Library **9.1.0** (released 18 June 2026, checked 11 Nov 2026 on developer.android.com's release notes), with its Kotlin extensions (`billing-ktx`). 9.0.0 was 19 May 2026.
- **Play's deadline rule:** Play requires new apps and updates to stay on a supported major version, and each one is supported for about two years. Re-check the deadline when building.
- **SDK fit:** 9.x must build on our compileSdk 36. AndroidX is pinned for that, so check 9.1.0's minimum compileSdk first, and raise it to 37 only if forced (**DECIDE** if it is).

## 2. Products

| Product | Type | Price (DECIDE) | Notes |
|---|---|---|---|
| `pro_monthly` | auto-renewing subscription, base plan monthly | from the waitlist answers (S$2 / S$3 / S$5) | no trial |
| `pro_yearly` | same subscription, base plan yearly | about 10× monthly | **free trial** offer on this base plan only (7 days? **DECIDE**) |

- **Structure:** one subscription product (`pro`) with two base plans, so Play shows them as one subscription and upgrades/downgrades are proration-safe.
- **Prices:** set per country in Play Console. SGD is the anchor.

## 3. Paywall

- **When:**
  - At the end of onboarding, after the first session's done screen (where the waitlist screen sits today).
  - From Settings → "lock-in pro".
  - Nowhere mid-session, and never on the block screen.
- **Dismissible:** "not now" is as visible as the buy button. Blocking, sessions, bail-out, the parrot, history and the weekly goal never stop working without Pro.
- **Copy rules:**
  - Price and period shown as Play returns them (`ProductDetails`), never hard-coded.
  - The trial text says the date it converts and the price after.
  - No countdowns, no "limited time".

## 4. Purchase verification (server side)

- **Flow:**
  1. Client: `launchBillingFlow` → `onPurchasesUpdated`.
  2. The client sends `purchaseToken`, the product id and its uid to a **callable Firebase Function** (`verifyPlayPurchase`).
  3. The Function calls the **Google Play Developer API** (`purchases.subscriptionsv2.get`) with a service account. It checks the package `com.lockin.android`, the product, state ACTIVE / IN_GRACE_PERIOD, and that the token hasn't been linked to another uid.
  4. It writes `users/$uid/entitlements/pro = { active, productId, basePlan, expiresAt, source: "play", orderId, updatedAt }`.
  5. It **acknowledges** the purchase server-side (Play refunds unacknowledged purchases after 3 days).
- **Real-time developer notifications (RTDN):** Play → Pub/Sub topic → a Function that re-fetches the subscription and updates `entitlements/pro`. Covers renewals, grace period, account hold, pauses, cancellations, revocations and refunds.
- **Shared with desktop:** desktop reads the same `entitlements/pro`. A future Stripe/web purchase would write the same node with `source: "web"`.
- **Rules:** clients can **read** their own `entitlements`, and only the Admin SDK (Functions) **writes** it (`".write": false`). Rules plus tests on a branch first, then deployed only with the founder's go.
- **The app trusts only `entitlements/pro`:** never the local purchase object, so a rooted phone can't grant itself Pro.

## 5. Restore purchases

- **On every start and sign-in:** `queryPurchasesAsync(SUBS)`, and any active token not yet verified goes to `verifyPlayPurchase`.
- **Settings button:** "restore purchases" does the same on demand.
- **One Google account, several Lock-In accounts:** the token is bound to the first uid that verified it. A second uid gets "this subscription belongs to another Lock-In account". **DECIDE:** allow moving it?

## 6. Manage, cancel, refund

- **Manage/cancel:** Settings → "manage subscription" opens `https://play.google.com/store/account/subscriptions?sku=pro&package=com.lockin.android`. Cancelling happens in Play; the app shows "pro until {date}" after a cancel.
- **Refund wording (as given):** "within 48 hours, request a refund in Google Play. after that, contact us."
- **How we refund from Play Console:**
  1. Order management → find the order (search by order id from `entitlements/pro.orderId`, or by the user's email in the purchase).
  2. Refund (full or partial).
  3. Tick "revoke" to end access immediately, if wanted.
  4. RTDN (`SUBSCRIPTION_REVOKED` / voided purchase) clears `entitlements/pro`.
  5. We also poll the Voided Purchases API daily in a scheduled Function as a safety net.

## 7. Free vs Pro (from the waitlist)

| Stays free, forever | Pro |
|---|---|
| blocking | parrot outfits and perches |
| no-quit sessions with bail out | day plan |
| the parrot | the pack pro |
| history | deeper stats |
| weekly goal | scheduled sessions |

Nothing that exists free today moves behind Pro.

## 8. Prerequisites (the founder)

1. **Play Console payments profile** with **tax info** completed (and the Singapore GST setup if needed). Merchant account linked.
2. **App published** on at least an internal or closed testing track (subscriptions can't be tested on an unpublished app). Licence testers added.
3. **Firebase Blaze plan** with a **budget alert and spend cap**. Callable Functions and Pub/Sub need Blaze.
4. **Service account** with the Android Publisher API enabled and access granted in Play Console (API access), kept only in Functions config, never in the repo.
5. **Pub/Sub topic** for RTDN, with Play's service account allowed to publish.

## 9. Build estimate, in phases

| Phase | Work | Estimate |
|---|---|---|
| P1 | Play Console products and base plans, test track, licence testers, service account, Blaze + cap | 0.5 day (the founder) + 0.5 day |
| P2 | Functions: `verifyPlayPurchase`, RTDN handler, voided-purchases sweep, `entitlements` rules + emulator tests | 2–3 days |
| P3 | Android: BillingClient wrapper, `ProductDetails` paywall, purchase flow, restore, manage link, entitlement listener, unit tests | 3–4 days |
| P4 | Gate the Pro features on `entitlements/pro` (each feature is its own work; not counted here) | per feature |
| P5 | Test matrix on the Redmi: buy, trial, renew (test cards' accelerated renewals), cancel, grace/hold, refund + revoke, restore on a new install, two-uid conflict | 1–2 days |
| P6 | Desktop reads `entitlements/pro` (desktop work, separate) | — |

Total for Android plus Functions: about **7–10 working days** after P1, not counting the Pro features themselves.

## 10. Needs a decision (DECIDE)

1. Prices per period (the waitlist's price answers should come first), and the trial length on yearly.
2. Whether one Play subscription may move between Lock-In accounts.
3. Raising compileSdk if Billing 9.x requires it.
4. Whether desktop can sell Pro too (Stripe), which makes `entitlements` multi-source from day one.
5. When the waitlist turns into the paywall, and whether waitlist sign-ups get anything (an early-supporter price would be a real offer: clear wording, no fake urgency).
