import { db } from "@lock-in/firebase";
import { markProDue } from "../proWaitlist";
import { ref, update, increment, onValue, get, set, runTransaction } from "firebase/database";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { deviceKind, getDeviceId } from "../deviceId";
import { touchDevice } from "./deviceHeartbeat";
import { finalRow, liveRow, writeSessionDevice } from "./sessionDevices";
import { dismissWriteFailure, guardWrite, reportWriteFailure } from "../writeFailures";
import { logUiEvent } from "../uiEventLog";
import { reportEngineFailure } from "../engineHealth";
import type { EnforcerState } from "../components/EnforcerDisarmPanel";
import { standDownAction } from "./standDown";
import { endWithOneRetry } from "./b2";
import { isConnected, serverNow, serverOffset } from "../serverTime";
import { REDESIGN_14 } from "../redesign/flag";
import { announceFinish } from "../redesign/finish";
import {
  type LiveSession,
  buildStartState,
  decideStart,
  historyEntry,
  liveSession,
  newSessionId,
  plannedMinutesLeft,
  remoteSessionView,
  secondsUntil,
  shouldFollowFuse,
  startTransactionUpdate,
  toLocalTime,
  toServerTime,
} from "./sync";
import { followerShouldWriteEnd, isSessionRunningRefusal, serverSessionToRearm } from "./sessionGuards";
import { mergedBlockedUrls } from "./followView";
import type { RunningHere } from "./pack";
import { noteLocalSessions } from "./localSessions";
import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";

/** How long a session-end write may go unacknowledged before we say so. */
const SESSION_END_ACK_MS = 5000;
/**
 * How long a start waits for its transaction before starting here anyway
 * (desktop-sync). Online it answers in well under a second; offline it isn't
 * waited for at all.
 */
const START_WAIT_MS = 3000;

/**
 * Tell the operator when the end of a session hasn't reached Firebase.
 *
 * .info/connected is read only to pick the wording, never to decide whether to
 * warn: the SDK's keepalive has no ack timeout, so on a half-open connection
 * (resume from sleep, captive portal) it can report connected for a long time
 * while writes sit in the queue. The missing ack is the signal.
 *
 * The notice is sticky — it stays until the queued write is acknowledged (then
 * it clears itself) or the operator closes it. A timed toast raised while the
 * window was in the background was gone before anyone looked.
 */
function warnIfSessionEndUnsaved(write: Promise<void>, uid: string): void {
  let settled = false;
  let warned = false;
  let toastId: number | null = null;

  const onSettled = (acked: boolean) => {
    settled = true;
    // Both outcomes are logged once the operator has been warned, so the
    // trail ends either way: acked means the queued write landed, refused
    // means it came back rejected and guardWrite raised the error toast.
    if (warned) logUiEvent(acked ? "session-end-acked" : "session-end-refused", uid);
    // Acked: the notice is no longer true. Refused: guardWrite shows the error.
    if (toastId !== null) dismissWriteFailure(toastId);
  };
  write.then(
    () => onSettled(true),
    () => onSettled(false)
  );

  setTimeout(() => {
    if (settled) return;
    onValue(
      ref(db, ".info/connected"),
      (snap) => {
        if (settled) return;
        warned = true;
        const connected = snap.val() === true;
        logUiEvent(
          connected ? "session-end-timeout-connected" : "session-end-timeout-offline",
          uid
        );
        toastId = reportWriteFailure(
          connected
            ? "Still saving the end of your session…"
            : "You're offline — your session ended locally but your extension may keep blocking sites until you reconnect.",
          undefined,
          "info",
          { sticky: true }
        );
      },
      { onlyOnce: true }
    );
  }, SESSION_END_ACK_MS);
}

export function useFocusSession(
  userId: string | undefined,
  setTotalMinutesFocused: Dispatch<SetStateAction<number>>,
  blockedApps: string[] = [],
  blockedWebsites: string[] = [],
  /** Rust re-armed this PC's session from Firebase (M7): the block lists must reach it again. */
  onRearmed?: () => void,
  /**
   * False without Pro, or before that is known (the app's start gate): this PC
   * then doesn't follow another device's session (docs/sync/SYNC_SPEC.md 8).
   * Stops, the line about it and a session already running here don't ask.
   */
  mayFollow = true
) {
  const mayFollowRef = useRef(mayFollow);
  mayFollowRef.current = mayFollow;
  // The server's sessionState, for a refused end write's one retry (B2).
  const readSession = () =>
    userId ? get(ref(db, `users/${userId}/sessionState`)).then((s) => s.val()) : Promise.resolve(null);
  const [isActive, setIsActive] = useState(false);
  const [timeLeft, setTimeLeft] = useState(0);
  const [taskLabel, setTaskLabel] = useState("");
  // The running session is another device's, followed here (desktop-sync).
  const [following, setFollowing] = useState(false);
  // The running session's own start (server time) and kind, for presence.
  const [running, setRunning] = useState<RunningHere | null>(null);
  // Another device's session running now, by server time, whether or not it
  // is enforced here (desktop-sync). Times are server time.
  const [remoteSession, setRemoteSession] = useState<LiveSession | null>(null);
  const intervalRef = useRef<ReturnType<typeof setInterval> | null>(null);
  const totalMinutesRef = useRef(0);
  const initialSecondsRef = useRef(0);
  // Deadline of the running session in SERVER time (epoch ms), or null. The
  // countdown is derived from it rather than decremented once per tick:
  // WebView2 throttles — and after ~5 minutes suspends — timers in a hidden or
  // covered window, and Tauri can't turn that off on Windows
  // (backgroundThrottling is unsupported there). A per-tick countdown fell
  // minutes behind the real deadline.
  const endTimeRef = useRef<number | null>(null);
  // True from session start (or adoption) until the session has ended ONCE.
  // The countdown and the Rust deadline can both reach the end; only the
  // first may run endSession.
  const sessionLiveRef = useRef(false);
  // Latest endSession, for listeners and timers that subscribe once.
  const endSessionRef = useRef<() => void>(() => {});
  // A local start is deciding between starting and joining (desktop-sync).
  // The remote mirror leaves sessionState alone meanwhile: the start decides.
  const startingRef = useRef(false);
  // Has the mirror look at the running session again, once following is allowed.
  const followNowRef = useRef<(() => void) | null>(null);
  // Latest adoptRunning (declared further down), for the remote mirror.
  const adoptRunningRef = useRef<(endServer: number, label: string, follower: boolean, run: RunningHere) => void>(() => {});
  // Same, for writing the history entries Rust has decided on.
  const flushRecordsRef = useRef<() => void>(() => {});

  /** Whole seconds left before the deadline, or null with no session. */
  const secondsRemaining = useCallback((): number | null => {
    if (endTimeRef.current == null) return null;
    return secondsUntil(endTimeRef.current, serverNow());
  }, []);

  const clearTimer = useCallback(() => {
    if (intervalRef.current !== null) {
      clearInterval(intervalRef.current);
      intervalRef.current = null;
    }
  }, []);

  // ── Rust is the truth; the session UI follows it ──────────────────────────
  // isActive/timeLeft are React-local and used to be reconciled with Rust
  // NOWHERE. App never unmounts across sign-out, so a countdown started before
  // signing out kept ticking through a Login-screen emergency disarm and the
  // Dashboard showed SESSION ACTIVE while nothing was being enforced.
  //
  // Two mechanisms, both reducing to one idempotent LOCAL reset — with one
  // exception. A disarm or a remote stop must not call endSession: its
  // Firebase writes belong to useDisarmRecovery / the other device, and
  // calling it here would double-write them. But "deadline-expired" IS this
  // session ending on time; Rust simply got there before the webview's
  // throttled countdown. That one runs endSession, or the session-end writes
  // (and the offline notice) would never happen at all.

  // Mirrored so the listeners below read the live value without re-subscribing
  // on every session start/stop.
  const isActiveRef = useRef(isActive);
  useEffect(() => {
    isActiveRef.current = isActive;
  }, [isActive]);
  const followingRef = useRef(following);
  useEffect(() => {
    followingRef.current = following;
  }, [following]);
  // Why Rust last stood down, for endSession when the stand-down started it.
  const standDownReasonRef = useRef<string | null>(null);

  /** Local-only stand-down. Idempotent: every step is a no-op when already reset. */
  const resetLocalSession = useCallback(
    (reason: string) => {
      console.info(`[LOCK-IN] session UI reset to match Rust (${reason})`);
      clearTimer();
      sessionLiveRef.current = false;
      endTimeRef.current = null;
      totalMinutesRef.current = 0;
      initialSecondsRef.current = 0;
      setIsActive(false);
      setTimeLeft(0);
      setTaskLabel("");
      setFollowing(false);
      setRunning(null);
      if (typeof (window as any).chrome !== "undefined" && (window as any).chrome.storage) {
        (window as any).chrome.storage.local.set({ timeLeft: null });
      }
    },
    [clearTimer]
  );

  // When Rust last stood down, by our clock. The adopt path below compares
  // this against the moment its probe was SENT: a probe answered "armed"
  // before a stand-down event landed is a stale snapshot and must not adopt.
  const lastStoodDownRef = useRef(0);

  // (1) PUSH — Rust emits "enforcer-stood-down" on EVERY focus_active
  // true→false transition: emergency disarm, local/remote session end,
  // deadline expiry, restore-time stand-downs. Payload carries the reason.
  useEffect(() => {
    const unlisten = listen<{ reason: string; retained_targets: number }>(
      "enforcer-stood-down",
      async (event) => {
        const reason = event.payload?.reason ?? "unknown";
        // 1.3.1 L7: the event alone never ends a session. Rust's own state is
        // read first; still armed (or unreadable) means the event is ignored.
        let rust: EnforcerState | null = null;
        try {
          rust = await invoke<EnforcerState>("get_enforcer_state");
        } catch (err) {
          console.warn("[LOCK-IN] stand-down event: Rust state unreadable, ignoring it:", err);
        }
        const action = standDownAction(
          reason,
          { sessionLive: sessionLiveRef.current, isActive: isActiveRef.current },
          rust
        );
        if (action === "ignore") {
          console.warn(`[LOCK-IN] ignored enforcer-stood-down (${reason}): Rust has not stood down`);
          logUiEvent("stood-down-ignored", userId);
          return;
        }
        lastStoodDownRef.current = Date.now();
        flushRecordsRef.current();
        if (reason === "bailout-expired") {
          console.info("[LOCK-IN] bail-out fuse burned down — ending the session, voided");
          logUiEvent("bailout-fired", userId);
        }
        if (action === "end-session") {
          console.info(`[LOCK-IN] Rust ended the session (${reason}) — ending it here`);
          standDownReasonRef.current = reason;
          endSessionRef.current();
          return;
        }
        if (action === "reset") {
          resetLocalSession(`enforcer-stood-down: ${reason}`);
        }
      }
    );
    return () => {
      unlisten.then((f) => f());
    };
  }, [resetLocalSession]);

  // (2) PULL lives below startSession — it needs startCountdown, which is
  // declared there, and a hook's deps array is evaluated in source order.

  // sync_blocklist now lives in App.tsx, which owns the blockedApps + origin
  // metadata needed to auto-approve this device's own entries (H1).

  // Kept in a ref so the sessionState listener below can read the current
  // blocklist without resubscribing every time Firebase pushes a new array.
  const blockedAppsRef = useRef<string[]>(blockedApps);
  useEffect(() => {
    blockedAppsRef.current = blockedApps;
  }, [blockedApps]);
  const blockedWebsitesRef = useRef<string[]>(blockedWebsites);
  useEffect(() => {
    blockedWebsitesRef.current = blockedWebsites;
  }, [blockedWebsites]);

  /**
   * A session joined or followed here blocks this PC's full list, as one
   * started here does (desktop-sync): Rust gets this PC's apps, and its sites
   * and apps are added to the session's blockedUrls for Web Guard. Added only,
   * by transaction, so two PCs joining at once both land.
   */
  const addBlockListToSession = useCallback(
    (list: string[]) => {
      if (!userId) return;
      runTransaction(ref(db, `users/${userId}/sessionState/blockedUrls`), (cur) => mergedBlockedUrls(cur, list)).catch(
        (err) => console.warn("[LOCK-IN] couldn't add this PC's block list to the joined session:", err)
      );
    },
    [userId]
  );
  const addBlockListRef = useRef(addBlockListToSession);
  useEffect(() => {
    addBlockListRef.current = addBlockListToSession;
  }, [addBlockListToSession]);

  // Stable per-install id, shared with useOmniSync. Stamped onto every
  // sessionState write so the mirror can recognise — and ignore — its own.
  const deviceId = useMemo(getDeviceId, []);

  // A heartbeat at each start and end, own or followed (deviceHeartbeat.ts):
  // other devices see this PC alive at the moments that matter, not up to 60 s late.
  useEffect(() => {
    touchDevice(userId, deviceId);
  }, [userId, deviceId, isActive]);

  // ── Cross-device session mirror ───────────────────────────────────────────
  // update_enforcement is the single owner of arming, so a session started on
  // another machine reaches this one through here. Two rules keep it from
  // fighting the local session flow:
  //
  //   1. ORIGIN — Firebase raises onValue on the WRITING client immediately,
  //      before the server ack, so every local start/stop would echo straight
  //      back here. Payloads stamped with this device's id are ignored. This
  //      is an identity check, not a timing assumption.
  //   2. INITIAL PAYLOAD IS ARM-ONLY — the first payload after subscribing
  //      is the current state, not a transition. It may ARM (this device
  //      booted while a session is live on another) but may never DISARM:
  //      acting on a mount-time {isActive:false} is what used to stand the
  //      enforcer down on every boot. Restoring local state is Rust's job
  //      (restore_profile), not this listener's.
  //
  // fromRemote:true means the call may not lift the disarm latch and is
  // refused outright while the latch is set.
  useEffect(() => {
    if (!userId) {
      setRemoteSession(null);
      return;
    }
    // Per-subscription, so a re-subscribe (login/logout) skips its own
    // initial payload too.
    let seenInitialPayload = false;
    // One Bail out per account per day, and the fuse shows and burns on every
    // device (desktop-sync). Rust's arm_bailout keeps its own once-a-day rule
    // and its own five minutes, so this can only end a session the way this
    // PC's own Bail out could.
    const followRemoteFuse = async (data: unknown) => {
      const rust = await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
      if (!shouldFollowFuse(data, deviceId, serverNow(), serverOffset(), rust)) return;
      const res = await invoke<{ armed: boolean; refused: string | null }>("arm_bailout").catch(() => null);
      console.info(
        `[LOCK-IN] another device bailed out of this session — fuse here ${res?.armed ? "armed" : `not armed (${res?.refused ?? "unreachable"})`}`
      );
      if (res?.armed) logUiEvent("bailout-armed", userId);
    };
    const sessRef = ref(db, `users/${userId}/sessionState`);
    const onNode = (data: any, isInitialPayload: boolean) => {
        // What the UI says about another device's session (desktop-sync).
        setRemoteSession(remoteSessionView(data, deviceId, serverNow()));
        if (!data) return;
        // desktop-sync: a Bail out fuse another device armed on the session
        // running here starts this PC's own, so both stand down together.
        // Before the origin check: the phone bailing out of THIS PC's session
        // writes into a node stamped with this PC's id.
        if (typeof data.bailoutEnd === "number") void followRemoteFuse(data);
        // Origin check runs BEFORE the initial-payload gate, so a boot-time
        // payload this device wrote itself is dropped like any other echo.
        if (data.originDeviceId === deviceId) return; // our own echo

        const remoteActive = data.isActive === true;
        // Initial payload may arm but never disarm (see rule 2 above).
        if (isInitialPayload && !remoteActive) return;
        // Never arm on a session that can't be running: one with no endTime
        // (it would never expire on its own) or one whose endTime has passed
        // (e.g. a phone session that ended offline and was never cleared —
        // every desktop launch used to arm on it). Rust refuses these too.
        if (remoteActive) {
          const end = typeof data.endTime === "number" ? data.endTime : null;
          // endTime is server time (desktop-sync), so it's judged by the server's clock.
          if (end === null || end <= serverNow()) {
            console.info(
              `[LOCK-IN] ignoring remote session from a ${deviceKind(data.originDeviceId)} device — ${
                end === null ? "it has no endTime" : "its endTime has already passed"
              }`
            );
            return;
          }
          // Nor on one whose Bail out fuse has burned down: it is over, and
          // only waiting for its device to say so (desktop-sync).
          if (!liveSession(data, serverNow())) {
            console.info(`[LOCK-IN] ignoring remote session from a ${deviceKind(data.originDeviceId)} device — its bail-out fuse has burned down`);
            return;
          }
        }
        // A local start is deciding between starting and joining: it joins
        // this session itself if it's running, so the mirror stays out of it.
        if (remoteActive && startingRef.current) return;
        // Without Pro, or before that is known: shown, not locked. A session
        // already running here is Rust's, and finishes.
        if (remoteActive && !mayFollowRef.current) {
          console.info("[LOCK-IN] another device's session is not followed here without Pro");
          return;
        }
        const exeList = blockedAppsRef.current.filter(
          (b) => b.endsWith(".exe") || !b.includes(".")
        );
        console.info(
          `[LOCK-IN] remote session ${remoteActive ? "START" : "STOP"} from a ${
            deviceKind(data.originDeviceId)
          } device`
        );
        // desktop-sync: another device's session locks this PC too (Rust
        // refuses it only while the disarm latch is set, and ignores it over a
        // session already armed here), and the countdown shows it.
        invoke("update_enforcement", {
          isActive: remoteActive,
          blockedList: remoteActive ? exeList : [],
          // Rust keeps deadlines in this PC's clock.
          endTime: remoteActive ? toLocalTime(data.endTime, serverOffset()) : null,
          fromRemote: true,
          // For the desktop's log line: the kind of device, never its id.
          remoteDevice: deviceKind(data.originDeviceId),
          ...(remoteActive
            ? {
                objective: typeof data.objective === "string" ? data.objective : "",
                uid: userId,
                plannedMinutes: plannedMinutesLeft(data.endTime, serverNow()),
                sessionId: typeof data.id === "string" ? data.id : null,
                follower: true,
                scheduled: data.kind === "scheduled",
              }
            : {}),
        })
          .then(async () => {
            if (!remoteActive || isActiveRef.current) return;
            const rust = await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
            if (!rust?.focus_active || !rust.session_follower || rust.session_end_time == null) return;
            if (isActiveRef.current) return;
            addBlockListRef.current([...blockedWebsitesRef.current, ...blockedAppsRef.current]);
            // Rust's deadline: the countdown shows what is enforced here.
            adoptRunningRef.current(
              toServerTime(rust.session_end_time, serverOffset()),
              typeof data.objective === "string" ? data.objective : "",
              true,
              { startedAt: typeof data.startedAt === "number" ? data.startedAt : serverNow(), scheduled: data.kind === "scheduled" }
            );
          })
          .catch((err) => console.warn("[Enforcer] remote session mirror failed:", err));
    };
    let last: unknown = null;
    const unsub = onValue(
      sessRef,
      (snap) => {
        const isInitialPayload = !seenInitialPayload;
        seenInitialPayload = true;
        last = snap.val();
        onNode(last, isInitialPayload);
      },
      (err) => console.error("[LOCK-IN] sessionState listener error:", err)
    );
    // Pro turned on, or just known: a session still running is joined now. Arm-only, like the first payload.
    followNowRef.current = () => {
      if (seenInitialPayload && !isActiveRef.current) onNode(last, true);
    };
    return () => {
      followNowRef.current = null;
      unsub();
    };
  }, [userId, deviceId]);
  useEffect(() => {
    if (mayFollow) followNowRef.current?.();
  }, [mayFollow]);

  // Rust ends each session and decides what it earned, with or without this
  // window, and keeps the entry until Firebase has it. This only delivers them.
  // The key comes from the session's end time and is checked first, so a retry
  // after a crash can't credit a session twice. Offline, get() rejects and the
  // next attempt picks it up.
  const flushingRef = useRef(false);
  const flushSessionRecords = useCallback(async () => {
    if (!userId || flushingRef.current) return;
    flushingRef.current = true;
    try {
      const state = await invoke<EnforcerState>("get_enforcer_state");
      // Honest minutes: this PC's row for the session it is enforcing now, own
      // or followed (sessionDevices.ts). Not awaited: it must never hold up history.
      void writeSessionDevice(userId, deviceId, liveRow(state, Date.now(), serverOffset()), isConnected());
      // The week, the streak and the history count them from now on, up or not.
      noteLocalSessions(userId, (state.pending_records ?? []).filter((r) => !r.uid || r.uid === userId), serverOffset());
      for (const record of state.pending_records ?? []) {
        // Another account signed in on this PC: leave it for its owner.
        if (record.uid && record.uid !== userId) continue;
        // 1.4 redesign: the finish screen hears of it once, before anything below can skip it (offline included).
        if (REDESIGN_14) announceFinish(record);
        // Its row's last word (to = the end, Rust's final locked time), before the
        // record is let go. Offline, the record waits here until the next flush.
        if (record.session_id && record.started_at != null) {
          if (!isConnected()) continue;
          await writeSessionDevice(userId, deviceId, finalRow(record, serverOffset()), true);
        }
        // desktop-sync: another device's session, followed here. Its entry is
        // that device's to write, so the session counts once.
        if (record.follower) {
          await invoke("ack_session_record", { endedAt: record.ended_at });
          continue;
        }
        const key = `session-${record.ended_at}`;
        const [existing, sessionNode] = await Promise.all([
          get(ref(db, `users/${userId}/sessionHistory/${key}`)),
          get(ref(db, `users/${userId}/sessionState`)),
        ]);
        if (!existing.exists()) {
          const updates: Record<string, unknown> = {
            // Tagged device "windows" and the session's id (desktop-sync).
            [`users/${userId}/sessionHistory/${key}`]: historyEntry(record, serverOffset(), deviceId),
          };
          if (record.minutes > 0) {
            const day = new Date(record.ended_at).toLocaleDateString("en-CA");
            updates[`users/${userId}/history/${day}`] = increment(record.minutes);
          }
          // If nothing else cleared this device's session, this does. No session
          // is running here, and it's our own, so nothing live can be touched.
          const node = sessionNode.val();
          if (!state.focus_active && node?.isActive === true && node.originDeviceId === deviceId) {
            updates[`users/${userId}/sessionState`] = { isActive: false, originDeviceId: deviceId };
            updates[`users/${userId}/config/focusActive`] = false;
          }
          // Retried once if the rules refuse the clear (a clock ahead of the server's).
          const write = endWithOneRetry(() => update(ref(db), updates), readSession, serverNow);
          guardWrite(
            write,
            "Couldn't save your last session's minutes. Lock-In will keep trying, so nothing is lost."
          );
          await write;
          logUiEvent("session-recorded", userId);
          // The Pro waitlist card may show after the first completed session.
          if (record.status === "completed") markProDue();
          if (record.minutes > 0) setTotalMinutesFocused((prev) => prev + record.minutes);
        }
        await invoke("ack_session_record", { endedAt: record.ended_at });
      }
    } catch (err) {
      console.warn("[LOCK-IN] session entries not delivered yet:", err);
    } finally {
      flushingRef.current = false;
    }
  }, [userId, deviceId, setTotalMinutesFocused]);
  useEffect(() => {
    flushRecordsRef.current = flushSessionRecords;
    if (!userId) return;
    // Sign-in, then on a timer and on focus: a hidden window's timers are
    // throttled, not stopped, so whatever's owed still lands.
    flushSessionRecords();
    const timer = setInterval(flushSessionRecords, 60_000);
    window.addEventListener("focus", flushSessionRecords);
    return () => {
      clearInterval(timer);
      window.removeEventListener("focus", flushSessionRecords);
    };
  }, [userId, flushSessionRecords]);

  const endSession = useCallback(async () => {
    if (!userId) return;
    // The countdown and the Rust deadline can both get here; end once.
    if (!sessionLiveRef.current) return;
    sessionLiveRef.current = false;

    // desktop-sync: was this another device's session, and did a Bail out
    // fuse end it? Read before Rust stands down and forgets both (when the
    // stand-down started this, Rust has already, and its reason says).
    const stoodDownFor = standDownReasonRef.current;
    standDownReasonRef.current = null;
    const before = await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
    const endedHow = {
      follower: followingRef.current || before?.session_follower === true,
      voided: stoodDownFor === "bailout-expired" || typeof before?.bailout_deadline === "number",
    };

    // STEP 0 (1.3.1 H2): Rust decides whether the session may end. Before its
    // deadline it refuses, and the way out is Bail out. Any other failure (an
    // enforcer we can't reach) still ends the session here: fail open.
    try {
      const res = await invoke("update_enforcement", { isActive: false, blockedList: [], endTime: null });
      console.log("[Enforcer] Stand-down confirmed:", res);
      flushRecordsRef.current();
    } catch (err) {
      if (isSessionRunningRefusal(err)) {
        console.warn("[Enforcer] stand-down refused — the session is still running:", err);
        sessionLiveRef.current = true;
        // If the PC's clock was moved, Rust moved the deadline with it
        // (clock.rs): follow Rust's, quietly. Without this the countdown sat
        // at zero and asked to stop every second until the real end.
        const rust = await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
        if (rust?.focus_active && rust.session_end_time != null && rust.session_end_time > Date.now()) {
          endTimeRef.current = toServerTime(rust.session_end_time, serverOffset());
        } else {
          reportWriteFailure(err instanceof Error ? err.message : String(err), undefined, "info");
        }
        // The countdown may have stopped itself at zero a moment early.
        if (intervalRef.current === null) queueMicrotask(() => startCountdownRef.current());
        return;
      }
      reportEngineFailure(
        "update_enforcement(stop)",
        "The enforcer didn't confirm the end of your session, so blocked apps may keep closing until its original end time. Restart Lock-In if they do.",
        err
      );
    }

    // STEP 1: Clear timer immediately
    clearTimer();
    endTimeRef.current = null;

    // STEP 2: Reset ALL UI state immediately
    // This happens synchronously — UI unfreezes NOW
    totalMinutesRef.current = 0;
    initialSecondsRef.current = 0;
    setIsActive(false);
    setTimeLeft(0);
    setTaskLabel("");
    setFollowing(false);
    setRunning(null);

    // STEP 3: Rust stood down in STEP 0 and decided what the session earned;
    // the entry goes out with flushSessionRecords.

    // STEP 4: Clear chrome storage if available
    if (typeof (window as any).chrome !== 'undefined'
        && (window as any).chrome.storage) {
      (window as any).chrome.storage.local.set({ timeLeft: null });
    }

    // desktop-sync: another device's session that reached its end is that
    // device's to clear (it ends there at the same server time).
    // After a Bail out fuse, whoever's session it was, the clear goes out from
    // here too: it is what tells Web Guard the fuse has burned down.
    if (!followerShouldWriteEnd(endedHow)) {
      console.log("[SESSION] endSession complete — another device's session; its own device clears it");
      return;
    }

    // STEP 5: ONE atomic write for the session flag and the extension's flag.
    // Fired WITHOUT await; the UI is already unfrozen.
    const updates: Record<string, unknown> = {
      // Whole-node, as the previous set() was: clears endTime, blockedUrls
      // and objective. originDeviceId lets the cross-device mirror skip
      // this write's echo.
      [`users/${userId}/sessionState`]: { isActive: false, originDeviceId: deviceId },
      [`users/${userId}/config/focusActive`]: false,
    };

    let write: Promise<void>;
    try {
      // Retried once if the rules refuse it: a clock ahead of the server's (1.3.1 B2).
      write = endWithOneRetry(() => update(ref(db), updates), readSession, serverNow);
    } catch (err) {
      // update() validates synchronously and throws before returning a
      // promise, which guardWrite would never see.
      reportWriteFailure(
        "Couldn't save the end of your session. Your browser extension may keep blocking sites.",
        err
      );
      write = Promise.resolve();
    }

    // A server refusal (PERMISSION_DENIED) still surfaces as an error.
    guardWrite(
      write,
      "Couldn't save the end of your session. Other devices may still show it running, and your browser extension may keep blocking sites."
    );

    // Offline, the write neither resolves nor rejects — it queues until the
    // connection returns (and is lost if the app closes first), so guardWrite
    // alone says nothing. Race the ack against a timer instead. A connected
    // write acks well under a second. The write stays queued either way.
    warnIfSessionEndUnsaved(write, userId);

    console.log('[SESSION] endSession complete — UI reset, Firebase writes firing');
  }, [clearTimer, userId, deviceId]);
  useEffect(() => {
    endSessionRef.current = endSession;
  }, [endSession]);
  // Latest startCountdown, for endSession (declared before it).
  const startCountdownRef = useRef<() => void>(() => {});
  const onRearmedRef = useRef(onRearmed);
  useEffect(() => {
    onRearmedRef.current = onRearmed;
  }, [onRearmed]);

  /**
   * The 1 s countdown. Factored out of startSession so a session ADOPTED from
   * Rust after a restart ticks exactly like one started here. Assumes timeLeft
   * has already been set. Reaching zero ends the session for real (endSession)
   * — that is the one place the timer is allowed to touch Firebase.
   */
  const startCountdown = useCallback(() => {
    clearTimer();
    intervalRef.current = setInterval(() => {
      // Read the clock, don't count ticks: a throttled tick must land on the
      // right value, not one second on from a stale one.
      const fromClock = secondsRemaining();
      setTimeLeft((prev) => {
        const next = fromClock ?? prev - 1;
        if (typeof (window as any).chrome !== 'undefined' && (window as any).chrome.storage) {
          (window as any).chrome.storage.local.set({ timeLeft: Math.max(0, next) });
        }
        if (next <= 0) {
          if (intervalRef.current !== null) {
            clearInterval(intervalRef.current);
            intervalRef.current = null;
          }
          queueMicrotask(() => endSessionRef.current());
          return 0;
        }
        return next;
      });
    }, 1000);
  }, [clearTimer, secondsRemaining]);
  useEffect(() => {
    startCountdownRef.current = startCountdown;
  }, [startCountdown]);

  /**
   * Show a running session's countdown here and tick it to its end. Used for a
   * session joined at Start and one armed from the remote mirror (desktop-sync).
   * `endServer` is server time; `follower` says it's another device's.
   */
  const adoptRunning = useCallback(
    (endServer: number, label: string, follower: boolean, run: RunningHere) => {
      const remaining = secondsUntil(endServer, serverNow());
      endTimeRef.current = endServer;
      sessionLiveRef.current = true;
      totalMinutesRef.current = Math.ceil(remaining / 60);
      initialSecondsRef.current = remaining;
      setTaskLabel(label);
      setTimeLeft(remaining);
      setIsActive(true);
      setFollowing(follower);
      startCountdown();
      setRunning(run);
    },
    [startCountdown]
  );
  useEffect(() => {
    adoptRunningRef.current = adoptRunning;
  }, [adoptRunning]);

  const startSession = useCallback(
    (minutes: number, label: string, options: { appsOnly?: boolean; lockdown?: boolean; blocksSites?: boolean } = {}) => {
      if (!userId) return;
      // One start at a time: the first is still deciding whether to join.
      if (startingRef.current) return;
      if (options.appsOnly) logUiEvent("start-apps-only", userId);
      clearTimer();
      const seconds = Math.max(0, Math.floor(minutes * 60));
      if (seconds === 0) return;
      const objective = label.trim();

      totalMinutesRef.current = minutes;
      initialSecondsRef.current = seconds;
      setTaskLabel(objective);
      setTimeLeft(seconds);
      setIsActive(true);
      setFollowing(false);

      // ── Build split payloads ────────────────────────────────────────
      // exeList  → Rust sniper (process names only)
      // masterBlockList → Firebase → Chrome Extension (websites + exe names)
      const exeList = blockedApps.filter(b => b.endsWith(".exe") || !b.includes("."));
      console.log('[Session] blockedApps received:', blockedApps);
      console.log('[Session] exeList after filter:', exeList);

      // Apps-only: no site list goes out for this session.
      const masterBlockList = [
        ...(options.appsOnly ? [] : blockedWebsites),
        ...blockedApps,
      ];

      // Server time (desktop-sync): the session's times are the same on every
      // device whatever each one's clock says. Rust gets them in this PC's clock.
      const proposed = buildStartState({
        id: newSessionId(),
        startedAt: serverNow(), // also lets this PC re-arm the session if its state file is lost (M7)
        lengthMs: seconds * 1000,
        kind: "manual",
        objective,
        blockedUrls: masterBlockList,
        originDeviceId: deviceId, // lets the cross-device mirror skip this write's echo
      });
      // It carries guard 2: Web Guard and the rules hold it to its end (1.3.1 B2).
      const startMessage =
        "Couldn't save the start of your session. Your browser extension may not block sites during it, and other devices won't see it running.";

      // ── Start, or join the session already running (desktop-sync) ──────
      // A transaction on sessionState: if another device's session is running
      // (by server time) this one is not written, and this PC joins that one
      // instead, so two devices starting at once end up in ONE session.
      //
      // config/focusActive is written only after the new sessionState has
      // committed. 1.3.1 wrote the two in one atomic update for the same
      // reason: focusActive:true landing without the new sessionState left the
      // extension blocking with the previous session's endTime-less state, and
      // boot reconciliation could never clear it. A transaction can't be part
      // of a multi-path update, so the order now gives that guarantee.
      startingRef.current = true;
      const sessionRef = ref(db, `users/${userId}/sessionState`);
      const focusRef = ref(db, `users/${userId}/config/focusActive`);
      const writeStart = () =>
        runTransaction(sessionRef, (current) => startTransactionUpdate(current, proposed, serverNow())).then(
          (r) => ({ committed: r.committed, value: r.snapshot.val() as unknown })
        );
      const afterTx = (r: { committed: boolean; value: unknown }, retried: boolean): void => {
        if (r.committed) {
          // A commit that only arrived after the session's end (it sat queued
          // offline) must not raise focusActive for a session that's over.
          if (proposed.endTime > serverNow()) guardWrite(set(focusRef, true), startMessage);
          return;
        }
        // Aborted for a session that has ended since: write ours after all.
        if (!retried && !liveSession(r.value, serverNow())) {
          writeStart().then((again) => afterTx(again, true), (err) => reportWriteFailure(startMessage, err));
        }
        // Otherwise another device's session is running: this PC joined it, or
        // (an offline start) runs its own here only — the design accepts that.
      };
      let tx: Promise<{ committed: boolean; value: unknown }>;
      try {
        tx = writeStart();
      } catch (err) {
        // runTransaction validates synchronously, before a promise exists.
        tx = Promise.reject(err);
      }
      tx.then((r) => afterTx(r, false), (err) => reportWriteFailure(startMessage, err));

      const armHere = (args: Record<string, unknown>) =>
        invoke("update_enforcement", {
          isActive: true,
          blockedList: exeList,
          uid: userId,
          lockdown: options.lockdown === true,
          blocksSites: options.blocksSites === true && !options.appsOnly,
          ...args,
        });
      const engineFailed = (err: unknown) =>
        reportEngineFailure(
          "update_enforcement(start)",
          "The enforcer didn't start, so apps won't be blocked this session. Restart Lock-In and start again.",
          err
        );

      void decideStart(tx, { connected: isConnected(), waitMs: START_WAIT_MS, serverNow }).then(async (outcome) => {
        startingRef.current = false;
        if (outcome.kind === "join") {
          const joined = outcome.session;
          const follower = joined.originDeviceId !== deviceId;
          console.info(
            `[LOCK-IN] joining the session already running from a ${deviceKind(joined.originDeviceId)} device until ${new Date(joined.endTime).toISOString()}`
          );
          let rust: EnforcerState | null = null;
          try {
            await armHere({
              endTime: toLocalTime(joined.endTime, serverOffset()),
              objective: joined.objective || objective,
              // All of it, however long: Rust holds another device's session to its real end.
              plannedMinutes: plannedMinutesLeft(joined.endTime, serverNow()),
              sessionId: joined.id,
              follower,
              scheduled: joined.scheduled,
            });
          } catch (err) {
            // The remote mirror may have armed it here a moment ago: then
            // Rust is running it already, and that's the session to show.
            rust = await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
            if (!rust?.focus_active) engineFailed(err);
          }
          rust ??= await invoke<EnforcerState>("get_enforcer_state").catch(() => null);
          // The session's own focusActive is set; this only repairs one that
          // isn't (the other device's write was lost). Allowed mid-session.
          guardWrite(set(focusRef, true), startMessage);
          // This PC's full list, the one a start here would have written.
          addBlockListToSession(masterBlockList);
          // Rust's deadline, as the mirror shows it: the countdown shows
          // what's enforced here.
          adoptRunning(
            rust?.focus_active && rust.session_end_time != null
              ? toServerTime(rust.session_end_time, serverOffset())
              : joined.endTime,
            joined.objective || objective,
            follower,
            { startedAt: joined.startedAt ?? serverNow(), scheduled: joined.scheduled }
          );
          return;
        }

        // Start here. endTime travels to Rust so a session that outlives this
        // webview (quit + relaunch) still has a deadline the enforcer can
        // expire it against.
        endTimeRef.current = proposed.endTime;
        sessionLiveRef.current = true;
        console.log("REACT: Firing Rust sniper ACTIVE signal...", exeList);
        armHere({
          endTime: toLocalTime(proposed.endTime, serverOffset()),
          objective,
          // Rust caps the deadline at now + this (1.3.1 H2).
          plannedMinutes: Math.ceil(minutes),
          sessionId: proposed.id,
          follower: false,
        })
          .then((res) => console.log("RUST RESPONSE:", res))
          .catch(engineFailed);
        startCountdown();
        setRunning({ startedAt: proposed.startedAt, scheduled: false });
      });
    },
    [clearTimer, startCountdown, adoptRunning, addBlockListToSession, blockedApps, blockedWebsites, userId, deviceId],
  );

  // (2) PULL — on every userId transition, ask Rust and reconcile BOTH ways.
  //   React active, Rust idle   → RESET  (stale countdown after a stand-down)
  //   React idle,   Rust active → ADOPT  (restart mid-session: Rust restored
  //                                       the session from disk, React booted
  //                                       blank and would show the Dashboard
  //                                       idle while apps are being killed)
  // The two branches are mutually exclusive on one probe; they cannot fight.
  useEffect(() => {
    if (!userId) return;
    let cancelled = false;
    const probeSentAt = Date.now();

    // M7: Rust has no session, but Firebase says this PC's session is still
    // live (the state file was lost or edited while the app was closed). Ask
    // Rust to re-arm it; Rust refuses one that already ended here. Resolves to
    // Rust's state afterwards.
    const rearmFromServer = async (s: EnforcerState): Promise<EnforcerState> => {
      if (s.focus_active) return s;
      try {
        const snap = await get(ref(db, `users/${userId}/sessionState`));
        const session = serverSessionToRearm(snap.val(), deviceId, userId, serverNow(), serverOffset());
        if (!session) return s;
        const rearmed = await invoke<boolean>("rearm_from_server", { session });
        if (!rearmed) return s;
        console.info("[LOCK-IN] re-armed this PC's session from Firebase");
        logUiEvent("session-rearmed", userId);
        onRearmedRef.current?.();
        return await invoke<EnforcerState>("get_enforcer_state");
      } catch (err) {
        console.info("[LOCK-IN] no session re-armed from Firebase:", err);
        return s;
      }
    };

    invoke<EnforcerState>("get_enforcer_state")
      .then(rearmFromServer)
      .then((s) => {
        if (cancelled) return;

        if (isActiveRef.current && !s.focus_active) {
          resetLocalSession("auth-transition probe: Rust focus_active=false");
          return;
        }

        if (!isActiveRef.current && s.focus_active && s.session_end_time != null) {
          // A stand-down event that landed AFTER this probe was sent means the
          // "armed" answer is a stale snapshot. Rust's current truth is idle.
          if (lastStoodDownRef.current > probeSentAt) {
            console.info("[LOCK-IN] not adopting — Rust stood down after the probe was sent");
            return;
          }
          const remaining = Math.floor((s.session_end_time - Date.now()) / 1000);
          if (remaining <= 0) {
            // Past its deadline. Rust's own expiry stands it down on the next
            // tick; adopting would show a session about to vanish.
            console.info("[LOCK-IN] not adopting — restored session already expired");
            return;
          }

          console.info(`[LOCK-IN] adopting restored session from Rust — ${remaining}s remaining`);
          // Minutes logged at the end are counted from adoption, not from the
          // original start — the pre-restart portion was never observed here.
          totalMinutesRef.current = Math.ceil(remaining / 60);
          initialSecondsRef.current = remaining;
          endTimeRef.current = toServerTime(s.session_end_time, serverOffset());
          sessionLiveRef.current = true;
          setFollowing(s.session_follower === true);
          setTaskLabel("Untitled Session");
          setTimeLeft(remaining);
          setIsActive(true);
          startCountdown();
          setRunning({
            startedAt: s.session_started_at != null ? toServerTime(s.session_started_at, serverOffset()) : serverNow(),
            scheduled: s.session_scheduled === true,
          });

          // The objective lives in Firebase, not Rust. Best-effort and
          // non-blocking — adoption must not wait on the network.
          get(ref(db, `users/${userId}/sessionState/objective`))
            .then((snap) => {
              const label = snap.val();
              if (!cancelled && typeof label === "string" && label.trim()) {
                setTaskLabel(label);
              }
            })
            .catch(() => {});
        }
      })
      .catch((err) => console.warn("[LOCK-IN] session/Rust reconcile probe failed:", err));

    return () => {
      cancelled = true;
    };
  }, [userId, deviceId, resetLocalSession, startCountdown]);

  // (3) RECONCILE — clear a session this device ended but never told Firebase
  // about. Session-end writes made offline only queue in memory; closing the
  // app before reconnecting drops them, leaving config/focusActive:true and
  // sessionState.isActive:true on the server. Rust expires its own copy on
  // restore, but nothing else rewrites the flags, so the Chrome extension kept
  // blocking indefinitely.
  //
  // Only this device's own, provably expired session is cleared:
  //   - originDeviceId === deviceId → another device's live session is never
  //     touched.
  //   - endTime < server now → a session with no deadline is left alone.
  //     endTime is server time (desktop-sync); one 1.3.1 wrote is in this PC's
  //     clock, which is off from the server's by the skew at most.
  //   - isActiveRef → a session started here since boot is never clobbered.
  //     A start made before the snapshot is delivered is also safe: its
  //     optimistic write is already in the local view, so the snapshot shows
  //     the new, unexpired session.
  //
  // onValue(onlyOnce), not get(): get() rejects on an offline boot with nothing
  // cached, whereas onValue waits for the server — so an offline boot still
  // reconciles once the connection comes up.
  useEffect(() => {
    if (!userId) return;
    let cancelled = false;
    const unsub = onValue(
      ref(db, `users/${userId}/sessionState`),
      (snap) => {
        if (cancelled) return;
        const s = snap.val();
        if (!s || s.isActive !== true) return;
        if (s.originDeviceId !== deviceId) return;
        if (typeof s.endTime !== "number" || s.endTime >= serverNow()) return;
        if (isActiveRef.current) {
          console.info("[LOCK-IN] reconcile: stale session found, but a local session has started — skipping");
          return;
        }

        console.info("[LOCK-IN] reconcile: clearing a session that ended without reaching Firebase");
        logUiEvent("reconcile-write", userId);
        // One atomic write: the two flags go together or not at all.
        guardWrite(
          endWithOneRetry(
            () =>
              update(ref(db), {
                [`users/${userId}/config/focusActive`]: false,
                [`users/${userId}/sessionState/isActive`]: false,
              }),
            readSession,
            serverNow
          ),
          "Couldn't clear a session that ended while you were offline. Your browser extension may keep blocking sites."
        );
      },
      (err) => console.warn("[LOCK-IN] reconcile: sessionState read failed:", err),
      { onlyOnce: true }
    );
    return () => {
      cancelled = true;
      unsub();
    };
  }, [userId, deviceId]);

  useEffect(() => () => clearTimer(), [clearTimer]);

  // A followed session's own start and kind come from its starter, once heard
  // (after a restart Rust only knows when this PC joined it).
  const runningHere = useMemo<RunningHere | null>(() => {
    if (!running || !following || !remoteSession) return running;
    return {
      startedAt: remoteSession.startedAt ?? running.startedAt,
      scheduled: running.scheduled || remoteSession.scheduled,
    };
  }, [running, following, remoteSession]);

  return {
    isActive,
    /** What presence says of it (usePresence.ts); null when nothing runs here. */
    runningHere,
    timeLeft,
    taskLabel,
    /** The running session is another device's, followed here (desktop-sync). */
    following,
    /** Another device's session running now, enforced here or not (desktop-sync). */
    remoteSession,
    startSession,
    endSession,
  };
}


