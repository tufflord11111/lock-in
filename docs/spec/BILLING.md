# Billing: entitlement model, plans and the trial

Platform-neutral. Server side and deploy steps: `functions/BILLING.md` (the newest version is on the
billing-server branch, which adds the existing-users rule below). Android code:
`apps/android/app/src/main/java/com/lockin/android/billing/BillingRules.kt` (pure rules),
`apps/android/app/src/main/java/com/lockin/android/billing/Paywall.kt` (access, copy),
`apps/android/app/src/main/java/com/lockin/android/billing/BillingRepository.kt` (store + server). Rules with their
tests: RULES.md sections 5–6. `SpecSyncTest` fails if the store ids below drift from `BillingIds`.

## Entitlement

One subscription per **Lock-In account**, bought on any platform, unlocks every device on that account (phone,
PC, and an iOS app later). The server is the only truth; apps read and never write it.

`/entitlements/$uid` (owner-read, no client write):

```
{ active: bool,
  plan: "yearly" | "monthly" | "legacy",
  source: "play" | "stripe" | "legacy",        // an iOS app would add "apple"
  status: "trial" | "active" | "grace" | "on_hold" | "canceled" | "expired",
  trialUsed: bool,          // sticky: once true, never false
  trialEndsAt: ms,          // only while status is "trial"
  currentPeriodEnd: ms,     // absent for legacy
  updatedAt: ms }
```

- Gate on `active` only. Use `status` for words: grace = payment problem, still unlocked; on_hold = payment failed,
  locked; canceled = won't renew, unlocked until `currentPeriodEnd`.
- One subscription per account: if `active` is true, don't open the store's purchase flow; say which store the
  account is already subscribed through (`source`). The server refuses a second one (`alreadyActive`); a refused
  Play purchase is never acknowledged and Google refunds it after 3 days.
- A purchase is sent to the server to verify (`verifyPlayPurchase` callable for Play). Only the server's answer
  unlocks. The store is given SHA-256(uid) as the account id, never the uid.
- `verifyPlayPurchase` data: `purchaseToken`, `productId`, and `displayPrice` (string): Play's `formattedPrice` of
  the yearly base plan's recurring pricing phase (priceAmountMicros > 0, never the free-trial phase), from the
  ProductDetails the paywall loaded. Left out when they haven't loaded (`DisplayPrice.of`).

## Plans (Google Play)

| | Product | Base plan | Offer | Price (SGD, set in the store) |
|---|---|---|---|---|
| Yearly | `lockin_pro` | `yearly` | `trial-7d` (7 days free) | S$44.98 / year |
| Monthly | `lockin_pro` | `monthly` | `trial-7d` (7 days free; to be added in Play Console) | S$7.98 / month |

Prices shown in the app always come from the store at run time (the store formats them); they are never typed into
the app. "Per month" under yearly is the yearly price ÷ 12, rounded down to the cent, in the store's format.

Web/PC: Stripe Checkout with the same two plans (`createCheckoutSession`), managed in the Stripe customer portal
(`createPortalSession`). Android: managed in Google Play's subscriptions page.

## The trial

- 7 days free, on **either plan on Google Play**, **once per Lock-In account**, whichever store it is taken on. The app
  says "1 week free" on a plan only while Play lists `trial-7d` with 7 free days on it. Stripe (web): yearly only.
- `trialUsed` turns true the first time any store reports a trial, and never turns false.
- Stores apply their own eligibility per store account (Google account, Apple ID), which knows nothing about
  Lock-In accounts. So the app must: when `trialUsed` is true, sell the base plan **without** the trial
  offer. If it can't read the entitlement, it must not promise the trial (treat as used).
- The reminder (RULES E7): trial start + 2 days (5 calendar days before the end), moved earlier while fewer than 3
  Singapore working days are left before the end (CPFTA opt-out rules: at least 3, at most 14), never before the
  trial starts. A notification and a Focus card stating the end date, the price that starts, and how to cancel
  (Manage in Google Play). Working days: Mon-Fri minus MOM's gazetted holidays (`billing/WorkingDays.kt`, 2026 and
  2027 listed; add each year when MOM publishes it).

## Existing users (decided 9 Dec)

- Every account created **before the paywall launch** keeps free access for good: the server gives it
  `{active: true, plan: "legacy", source: "legacy"}` (one-off script, by Firebase Auth's creation time only).
- The launch moment is `/config/paywall/launchedAt` (ms). `/config/paywall/enabled` (bool) says the paywall is on.
  Both are readable by anyone (signed out included) and writable by no client.
- Billing is on only when **both** the build allows it (`BILLING_ENABLED`) and `/config/paywall/enabled` is a
  literal `true` (a string "true", 1, null or a missing node are all off). With no answer from the server, the app
  uses the last value it heard; never heard: off. Off means everything is open and the entitlement isn't read.

## Offline: the last answer the server gave

- The app keeps the switch and the last `/entitlements/$uid` the server sent, for that one account (keyed by
  SHA-256(uid); fields as above, nothing else: no token, no purchase). Deleting the account forgets it.
- **No answer** (no network, the database says it's offline, or the read times out): the kept entitlement stands
  in. A paying account offline stays unlocked and never sees the sales screen.
- **A failed read** (the server refused, or answered with something unusable): the kept entitlement is never used.
  Access is unknown: new sessions wait, and the screen says "Couldn't reach Lock-In just now. Try again in a moment."
  with **Try again**, never the plans.
- The free week is promised only from a live read that says `trialUsed` is false, or, with no answer yet, a kept
  entitlement that says so. Nothing known, or a failed read: never promised (desktop: `trialUsedFor`).

## Paywall copy rules

No countdowns, no fake discounts. The one percentage is "Save N%" on yearly next to 12 months of monthly, worked out from
the store's own two prices; none, if it isn't true. No "can't turn it off" claims. Cancel anytime in the store.
Terms and privacy are linked from the paywall (`https://lockinme.com/terms`, `https://lockinme.com/privacy`).
