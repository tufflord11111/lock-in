/**
 * Screen harness — development only, never imported by the app.
 *
 * Mounts one screen at a time with fixture props so every screen can be looked
 * at in every theme without a signed-in account. Firebase reads inside the
 * screens simply return nothing here, so what you see is each screen's empty
 * state.
 *
 *   /harness.html?screen=dashboard&theme=botanical&accent=orange
 */
import { createRoot } from "react-dom/client";
import "@lock-in/ui/src/global.css";
import "./theme/tokens.css";
import { ThemeProvider, applyTheme, type AccentName, type ThemeName } from "./theme/ThemeProvider";
import { Login } from "./screens/Login";
import { Dashboard } from "./screens/Dashboard";
import { PerformanceLog } from "./screens/PerformanceLog";
import { ThePack } from "./screens/ThePack";
import { BlockRegistry } from "./screens/BlockRegistry";
import { VerificationGate } from "./components/VerificationGate";
import WelcomeSequence from "./components/WelcomeSequence";
import { DeleteAccountButton } from "./components/DeleteAccountButton";
import { LegalSettingsRow } from "./billing/LegalLinks";
import { ProWaitlist } from "./components/ProWaitlist";
import { BaselineQuestion } from "./components/BaselineQuestion";
import { WriteFailureToasts } from "./components/WriteFailureToasts";
import { WebGuardGate } from "./components/WebGuardGate";
import { AppearancePicker } from "./theme/AppearancePicker";
import { reportWriteFailure } from "./writeFailures";
import { Paywall } from "./billing/Paywall";
import { SubscriptionSettings } from "./billing/Subscription";
import { Home14 } from "./redesign/Home14";
import { Session14 } from "./redesign/Session14";
import { Finish14 } from "./redesign/Finish14";
import { ConnectPhone14 } from "./redesign/ConnectPhone14";
import { Progress14 } from "./redesign/Progress14";
import { parseEntitlement } from "./billing/entitlement";
import type { EntitlementState } from "./billing/useEntitlement";

const params = new URLSearchParams(location.search);
const theme = (params.get("theme") ?? "operator") as ThemeName;
const accent = (params.get("accent") ?? "orange") as AccentName;
const screen = params.get("screen") ?? "login";

// The provider reads the localStorage mirror on mount, so seed it first —
// otherwise it would immediately put the previous theme back.
localStorage.setItem("lockin.theme", theme);
localStorage.setItem("lockin.accent", accent);
applyTheme(theme, accent);

// ?now=2026-12-20T20:15 shows a screen as it is at that moment.
const shown = params.get("now");
if (shown) {
  const Real = Date;
  const shift = new Real(shown).getTime() - Real.now();
  class Shown extends Real {
    constructor(...a: unknown[]) {
      if (a.length === 0) super(Real.now() + shift);
      else super(...(a as [number]));
    }
    static now() {
      return Real.now() + shift;
    }
  }
  (window as unknown as { Date: unknown }).Date = Shown;
}

/** An account with a phone and this laptop: a night lock every night (one broken), and sessions on both. */
const SYNC_FIXTURE = (() => {
  const at = (back: number, h: number, m = 0) => {
    const d = new Date();
    return new Date(d.getFullYear(), d.getMonth(), d.getDate() - back, h, m).getTime();
  };
  const history: Record<string, unknown> = {};
  for (let i = 0; i < 24; i++) {
    const broke = i === 3;
    history[`android-n${i}`] = { device: "android", deviceId: "android-1", kind: "scheduled", schedule: "night", minutes: broke ? 0 : 510, timestamp: at(i, 7), status: broke ? "bailed-out" : "completed", ...(broke ? { bailedOut: true } : {}) };
    if (i % 6 !== 5) history[`android-m${i}`] = { device: "android", deviceId: "android-1", kind: "manual", minutes: 25, timestamp: at(i, 11), status: "completed" };
    if (i % 4 === 1) history[`session-${i}`] = { device: "windows", deviceId: "pc", kind: "manual", minutes: 50, timestamp: at(i, 15), status: "completed" };
    if (i % 7 === 2) history[`android-f${i}`] = { device: "android", deviceId: "android-1", kind: "scheduled", schedule: "focus", minutes: 120, timestamp: at(i, 18), status: "completed" };
  }
  const row = (days: string, startMin: number, endMin: number, enabled = true) => ({ days, startMin, endMin, enabled, deviceId: "android-1", updatedAt: 1 });
  const schedules = {
    "abcd1234-first-run-night": row("1234567", 1350, 420),
    "abcd1234-first-run-focus": row("24", 960, 1080),
    "abcd1234-9f31": row("67", 600, 660, false),
  };
  return { history, schedules };
})();

/** The Pack: ?share=0 the switch off, ?remove=1 the question. */
const PACK_FIXTURE = (() => {
  const now = Date.now();
  const d = new Date(now);
  const monday = new Date(d.getFullYear(), d.getMonth(), d.getDate() - ((d.getDay() + 6) % 7)).toLocaleDateString("en-CA");
  const row = (state: string, back: number) => ({ state, lastChanged: now - back * 60_000 });
  const person = (id: string, name: string, presence: unknown, minutes: number | null, waiting = false) => ({
    id, name, presence, pack: minutes === null ? null : { week: monday, minutes }, waiting,
  });
  return {
    ...SYNC_FIXTURE,
    sharing: params.get("share") !== "0",
    people: [
      person("a", "ANA", { "android-1": row("locked-in", 18), pc: row("online", 3) }, 340),
      person("b", "BEN", { pc: row("online", 12) }, 150),
      person("c", "CHI", { "android-2": row("offline", 60) }, null),
      person("d", "DEV", null, null, true),
    ],
    ...(params.get("remove") ? { removing: { id: "b", name: "BEN" } } : {}),
  };
})();

const UID = "harness-user";
const noop = () => {};
const asyncNoop = async () => {};

const DAY = 86_400_000;
/** 1.4.0 fixtures: /entitlements/$uid as the server writes it. */
const ENTITLEMENTS: Record<string, unknown> = {
  "stripe-trial": { active: true, plan: "yearly", source: "stripe", status: "trial", trialUsed: true, trialEndsAt: Date.now() + 5 * DAY, currentPeriodEnd: Date.now() + 5 * DAY },
  "stripe-yearly": { active: true, plan: "yearly", source: "stripe", status: "active", trialUsed: true, currentPeriodEnd: Date.now() + 300 * DAY },
  "play-monthly": { active: true, plan: "monthly", source: "play", status: "active", trialUsed: false, currentPeriodEnd: Date.now() + 21 * DAY },
  legacy: { active: true, plan: "legacy", source: "legacy", status: "active", trialUsed: false },
  expired: { active: false, plan: "monthly", source: "stripe", status: "expired", trialUsed: true, currentPeriodEnd: Date.now() - 3 * DAY },
  none: null,
};
const fixtureBilling = (key: string): EntitlementState => ({
  paywallOn: true,
  entitlement: { state: "ok", value: parseEntitlement(ENTITLEMENTS[key] ?? null) },
  gate: "paywall",
  cachedEntitlement: null,
  retry: noop,
});

const INTENTIONS = [
  { id: "1", text: "Finish the theme system", completed: true },
  { id: "2", text: "Write the release notes", completed: false },
  { id: "3", text: "Check the contrast table", completed: false },
];

function Shell({ children, pad = true }: { children: React.ReactNode; pad?: boolean }) {
  return (
    <div className="min-h-screen bg-ground" style={{ backgroundImage: "var(--grid-image)", backgroundSize: "var(--grid-size)" }}>
      <div className={pad ? "max-w-[1600px] mx-auto px-10 py-10" : ""}>{children}</div>
    </div>
  );
}

function pick() {
  switch (screen) {
    case "login":
      return <Login onLogin={asyncNoop} onRegister={asyncNoop} onForgotPassword={asyncNoop} />;
    case "verification":
      return (
        <VerificationGate
          email="operator@example.com"
          onCheckStatus={async () => false}
          onResend={asyncNoop}
          onLogout={noop}
        />
      );
    case "welcome":
      return <WelcomeSequence userName="OPERATOR" userId={UID} onComplete={noop} />;
    case "dashboard":
      return (
        <Shell>
          <Dashboard
            userId={UID}
            onStartSession={noop}
            isActive={false}
            timeLeft={0}
            taskLabel=""
            {...(params.get("free")
              ? {
                  followGate: "paywall" as const,
                  remoteSession: { id: "p", startedAt: Date.now() - 600_000, endTime: Date.now() + 35 * 60_000, objective: "", originDeviceId: "android-1", scheduled: false, bailoutEnd: null, bailoutBy: null },
                }
              : {})}
            onEndSession={noop}
            intentions={INTENTIONS}
            setIntentions={noop}
            goal={params.get("empty") ? null : 5}
            fixture={params.get("empty") ? undefined : SYNC_FIXTURE}
            blocklistHydrated
          />
        </Shell>
      );
    case "dashboard-active":
      return (
        <Shell>
          <Dashboard
            userId={UID}
            onStartSession={noop}
            isActive
            timeLeft={params.get("night") ? 30_600 : 1523}
            following={!!params.get("night")}
            taskLabel={params.get("night") ? "Night lock" : "Ship 1.2.5"}
            fixture={SYNC_FIXTURE}
            onEndSession={noop}
            intentions={INTENTIONS}
            setIntentions={noop}
            blocklistHydrated
          />
        </Shell>
      );
    case "planner":
      return (
        <Shell>
          <PerformanceLog userId={UID} schedulesFixture={params.get("empty") ? null : SYNC_FIXTURE.schedules} />
        </Shell>
      );
    case "pack":
      return (
        <Shell>
          <ThePack userId={UID} fixture={params.get("empty") ? undefined : PACK_FIXTURE} />
        </Shell>
      );
    case "pro":
      return (
        <Shell>
          <ProWaitlist userId={UID} onDone={noop} />
        </Shell>
      );
    case "baseline":
      return (
        <Shell>
          <BaselineQuestion userId={UID} onDone={noop} />
        </Shell>
      );
    case "blocks":
      return (
        <Shell>
          <BlockRegistry
            userId={UID}
            userName="OPERATOR"
            blockedApps={["discord.exe", "steam.exe"]}
            addBlock={asyncNoop}
            removeBlock={asyncNoop}
            totalMinutesToday={84}
            _updateAutostart={asyncNoop}
            isSyncing={false}
            engineOffline={false}
            goal={5}
            setGoal={noop}
          />
        </Shell>
      );
    case "appearance":
      return (
        <Shell>
          <div className="max-w-[560px]">
            <AppearancePicker />
          </div>
        </Shell>
      );
    case "delete":
      return (
        <Shell>
          <div className="max-w-[560px]">
            <LegalSettingsRow />
            <div className="h-6" />
            <DeleteAccountButton
              userId={UID}
              reauthPreview={params.get("reauth") ? params.get("reauth")!.split(",") : undefined}
            />
          </div>
        </Shell>
      );
    case "toasts":
      reportWriteFailure("Your session minutes didn't save, so your streak won't count this session.");
      reportWriteFailure("Your session minutes didn't save, so your streak won't count this session.");
      reportWriteFailure("You're offline — your session ended locally but your extension may keep blocking sites until you reconnect.", undefined, "info", { sticky: true });
      return (
        <Shell>
          <WriteFailureToasts />
        </Shell>
      );
    case "webguard-gate":
      // Chrome runs Web Guard on another account; Edge has none and can take it; Opera GX can't.
      return (
        <Shell>
          <WebGuardGate
            storeUrl="https://chromewebstore.google.com/detail/pcmcaccnegefcjhdabjjfhaakjfeocea"
            webGuardQuiet={false}
            closable={["Chrome", "Edge", "Opera GX"]}
            installable={[{ id: "edge", name: "Edge" }]}
            wrongAccount={["Chrome"]}
            canLockDown={true}
            incognitoGaps={[]}
            onStartLockdown={noop}
            onStartAppsOnly={noop}
            onClose={noop}
          />
        </Shell>
      );
    case "lockdown-toasts":
      // The texts Rust sends as "lockdown-warning" (lib.rs lockdown_warning, APPS_ONLY_NOTICE).
      reportWriteFailure("Closing Edge in 10 seconds. Save anything you've typed. Install Web Guard in this browser to keep using it during sessions: https://chromewebstore.google.com/detail/pcmcaccnegefcjhdabjjfhaakjfeocea", undefined, "info");
      reportWriteFailure("Lock-In can't check your browsers, so this session falls back to blocking apps only: it won't close any browser. Web Guard still blocks sites where it's installed. Lock-In keeps trying and starts checking browsers again as soon as it can.", undefined, "info");
      return (
        <Shell>
          <WriteFailureToasts />
        </Shell>
      );
    case "paywall":
    case "paywall-trial-used":
    case "paywall-retry":
      // ?screen=paywall — the 1.4.0 Pro screen over the dashboard.
      return (
        <Shell>
          <Dashboard userId={UID} onStartSession={noop} isActive={false} timeLeft={0} taskLabel="" onEndSession={noop}
            intentions={INTENTIONS} setIntentions={noop} blocklistHydrated />
          <Paywall
            gate={screen === "paywall-retry" ? "retry" : "paywall"}
            entitlement={{ state: "ok", value: screen === "paywall-trial-used" ? parseEntitlement(ENTITLEMENTS.expired) : null }}
            onRetry={noop}
            onClose={noop}
          />
        </Shell>
      );
    case "subscription":
      // ?screen=subscription&ent=stripe-trial|stripe-yearly|play-monthly|legacy|expired|none
      return (
        <Shell>
          <div className="max-w-[560px] flex flex-col gap-6">
            <SubscriptionSettings billing={fixtureBilling(params.get("ent") ?? "stripe-trial")} />
          </div>
        </Shell>
      );
    // 1.4 redesign (REDESIGN_14), mounted here whatever the flag: no account, so the phone reads "not connected".
    case "home14":
      return (
        <Shell>
          {/* The app's header and padding take ~205px above and around Home. */}
          <div className="h-[calc(100vh-205px)]">
            <Home14 userId={UID} onStartSession={noop} devMode={false} companionOut={params.get("companion") === "out"} />
          </div>
        </Shell>
      );
    case "session14":
      // &left=<seconds> (default 18:42), &companion=out
      return (
        <Shell>
          <div className="h-[calc(100vh-205px)]">
            <Session14
              userId={UID}
              timeLeft={Number(params.get("left") ?? 1122)}
              taskLabel="study"
              onEndSession={noop}
              companionOut={params.get("companion") === "out"}
            />
          </div>
        </Shell>
      );
    case "finish14":
      // &status=completed|aborted|bailed-out &min=25 &streak=3
      return (
        <Finish14
          userId={UID}
          record={{
            ended_at: Date.now(),
            minutes: Number(params.get("min") ?? 25),
            status: params.get("status") ?? "completed",
            objective: "study",
            uid: UID,
            session_id: "harness-session",
          }}
          streak={Number(params.get("streak") ?? 3)}
          onDone={noop}
          onConnectPhone={noop}
        />
      );
    case "connect14":
      return <ConnectPhone14 userId={UID} email="you@example.com" onDone={noop} />;
    case "progress14":
      return (
        <Shell>
          <div className="h-[calc(100vh-205px)]">
            <Progress14 userId={UID} streak={3} goal={5} fixture={SYNC_FIXTURE} />
          </div>
        </Shell>
      );
    default:
      return <Shell>Unknown screen: {screen}</Shell>;
  }
}

createRoot(document.getElementById("root")!).render(
  <ThemeProvider>{pick()}</ThemeProvider>
);
