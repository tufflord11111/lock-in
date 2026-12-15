import { useEffect, useRef } from "react";
import { db } from "@lock-in/firebase";
import { ref, update, push, serverTimestamp, get } from "firebase/database";
import { invoke } from "@tauri-apps/api/core";
import { getDeviceId } from "../deviceId";
import { serverNow } from "../serverTime";
import { DEVICE_PLATFORM, disarmClearPatch, remoteSessionView } from "./sync";

/** Mirrors the Rust EnforcerState struct (serde emits these names as declared). */
type EnforcerState = {
  is_locked: boolean;
  focus_active: boolean;
  exe_blacklist_len: number;
  permanent_exe_len: number;
  disarm_latch: boolean;
  bailout_deadline?: number | null;
};

/**
 * Disarm recovery.
 *
 * The disarm latch lives in Rust memory, so it dies with the process. A trapped
 * operator's instinct is to quit and relaunch — which would drop the latch and
 * let the stale `config/focusActive: true` re-trap them on the next sync.
 *
 * This closes that hole at the source: on the first successful auth after a
 * disarm, clear the stale Firebase flags, log the disarm, and only then release
 * the latch.
 *
 * Must NOT live in DegradedScreen — that component unmounts the instant auth
 * succeeds, which is exactly when this needs to run.
 */
export function useDisarmRecovery(userId: string | undefined) {
  // In-flight guard ONLY — never a "done" flag. Rust's disarm_latch is the
  // idempotency source: a run that finds it false is a no-op, so EVERY userId
  // transition re-probes (one cheap IPC call) and only concurrent runs are
  // suppressed. The previous "once per boot" ref burned on the first auth of
  // the process; a Login-screen disarm followed by sign-in is a SECOND
  // transition in the same process, and recovery silently never ran.
  const inFlight = useRef(false);

  useEffect(() => {
    if (!userId || inFlight.current) return;
    inFlight.current = true; // set BEFORE the first await — no concurrent runs

    (async () => {
      try {
        let state: EnforcerState;
        try {
          state = await invoke<EnforcerState>("get_enforcer_state");
        } catch (err) {
          // Not running under Tauri, or IPC failed. Nothing to recover.
          console.warn("[LOCK-IN] disarm recovery: get_enforcer_state failed:", err);
          return;
        }

        if (!state.disarm_latch) {
          console.info("[LOCK-IN] disarm recovery: latch not set — nothing to do");
          return;
        }

        // A bail-out fuse still burning is not stale state to clean up. Rust
        // ends that session itself when the fuse reaches zero, and it writes
        // the voided record; logging an EMERGENCY DISARM entry here would
        // double-record the same session under the wrong name.
        if (typeof state.bailout_deadline === "number" && state.bailout_deadline > Date.now()) {
          console.info("[LOCK-IN] disarm recovery: bail-out fuse pending — leaving the session to Rust");
          return;
        }

        console.info("[LOCK-IN] disarm recovery: latch is SET — clearing stale session state");

        try {
          // desktop-sync (decision 5): an emergency disarm is local to this
          // PC. Another device's session still running is not stale state:
          // it is neither cleared nor recorded from here, and the latch stays
          // set so the remote mirror can't re-arm it here. A later pass (the
          // next sign-in or launch, once it has ended) or a local start
          // releases the latch.
          const deviceId = getDeviceId();
          const node = (await get(ref(db, `users/${userId}/sessionState`))).val();
          if (remoteSessionView(node, deviceId, serverNow())) {
            console.info("[LOCK-IN] disarm recovery: another device's session is running — left alone, latch kept");
            return;
          }

          // (a) Clear the flags that would otherwise re-arm the enforcer, and the
          //     one the Chrome extension reads. update() (not set()) so sibling
          //     fields such as endTime/objective/blockedUrls survive.
          await update(ref(db, `users/${userId}/config`), { focusActive: false });
          console.info("[LOCK-IN] disarm recovery: cleared config/focusActive");

          //     The stop carries THIS PC's id (disarmClearPatch): a session the
          //     phone started still has the phone's, and the phone ignores a
          //     stop with its own id as the echo of its own write.
          await update(ref(db, `users/${userId}/sessionState`), disarmClearPatch(deviceId));
          console.info("[LOCK-IN] disarm recovery: cleared sessionState/isActive");

          // (b) Record the disarm as an aborted session. minutes:0 so it cannot
          //     inflate the AVG SESSION stat, and users/{uid}/history is
          //     deliberately NOT written so the streak stays untouched.
          await push(ref(db, `users/${userId}/sessionHistory`), {
            objective: "EMERGENCY DISARM",
            minutes: 0,
            timestamp: serverTimestamp(),
            status: "aborted",
            device: DEVICE_PLATFORM, // desktop-sync
            deviceId,
            kind: "manual",
          });
          console.info("[LOCK-IN] disarm recovery: logged aborted session record");
        } catch (err) {
          // Leave the latch ARMED. While the stale flags are still out there the
          // enforcer must remain un-re-armable, so this is the safe failure.
          console.error(
            "[LOCK-IN] disarm recovery: Firebase write failed — latch left ARMED:",
            err,
          );
          return;
        }

        // (c) Stale state is gone — only now is it safe to release the latch.
        try {
          const res = await invoke<string>("clear_disarm_latch");
          console.info("[LOCK-IN] disarm recovery: latch cleared —", res);
        } catch (err) {
          console.error("[LOCK-IN] disarm recovery: clear_disarm_latch failed:", err);
        }
      } finally {
        inFlight.current = false;
      }
    })();
  }, [userId]);
}
