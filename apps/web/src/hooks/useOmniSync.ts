import { useEffect, useState, useMemo, useRef } from "react";
import { db } from "@lock-in/firebase";
import { ref, onValue, get, increment, update } from "firebase/database";
import { invoke } from "@tauri-apps/api/core";
import { getDeviceId } from "../deviceId";
import { onEngineFailure } from "../engineHealth";
import { balanceToWrite, storedMinutes, UNREAD, type BalanceSync } from "../balanceSync";
import { DEVICE_PLATFORM } from "./sync";
import { minutesTodayOf, ownDailyReset } from "./deviceDay";
import { deviceDisplayName, heartbeatFields } from "./deviceHeartbeat";

interface DeviceStats {
  id: string;
  name: string;
  minutes: number;
}

export function useOmniSync(
  userId: string | undefined,
  localMinutes: number,
  setLocalMinutes: (minutes: number) => void
) {
  const [deviceBreakdown, setDeviceBreakdown] = useState<DeviceStats[]>([]);
  // Defaults to "soft" — nothing should opt a user into fullscreen window
  // seizure they never asked for. See the is_locked notes in lib.rs.
  const [lockMode, setLockMode] = useState<"soft" | "hard">("soft");
  const [totalMinutesToday, setTotalMinutesToday] = useState(0);
  const [autostartEnabled, setAutostartEnabled] = useState(false);
  const [customBlocks, setCustomBlocks] = useState<string[]>([]);
  const [focusActive, setFocusActive] = useState(false);
  const [isSyncing, setIsSyncing] = useState(false);
  const [engineOffline, setEngineOffline] = useState(false);
  // Any enforcer command failing — not just sync_lock_state — shows the
  // "engine offline" banner. The next successful sync_lock_state clears it.
  useEffect(() => onEngineFailure(() => setEngineOffline(true)), []);

  // 1. Stable per-install Device ID — shared with useFocusSession, which stamps
  //    it onto sessionState writes so the cross-device mirror can skip its own.
  const deviceId = useMemo(getDeviceId, []);

  // 2. Detect Platform Name (Tauri v2: deviceHeartbeat.ts)
  const deviceName = useMemo(() => deviceDisplayName(), []);

  // ── DAILY RESET LOGIC ──────────────────────────────────────────
  // desktop-sync: only THIS device's entry is reset, never the devices node:
  // wiping it deleted the phone's entry and its FCM token every day. Other
  // devices reset their own; deviceDay.ts makes stale ones count nothing.
  const checkDailyReset = async () => {
    if (!userId) return;
    const today = new Date().toLocaleDateString('en-CA'); // YYYY-MM-DD
    const ownRef = ref(db, `users/${userId}/devices/${deviceId}`);
    const reset = ownDailyReset((await get(ownRef)).val(), today);
    if (reset) {
      await update(ownRef, reset);
      console.log(`🌅 [System] New day detected (${today}). This device's minutes reset.`);
    }
  };


  // 3. Heartbeat — credit the time that has actually passed since the last tick.
  //
  // This used to add exactly 1 minute per setInterval(60000) call. WebView2
  // throttles, then suspends, timers in a hidden or covered window, and Tauri
  // can't turn that off on Windows — so a backgrounded app fired far fewer
  // than one call a minute and undercounted. minutesToday feeds the header's
  // "Uptime today" and the extension's daily-limit lock, which therefore
  // locked late or never. The same flaw the session countdown had.
  //
  // Now each tick measures the wall-clock gap since the previous one and
  // credits it in whole minutes, carrying the remainder. A single gap is
  // capped at MAX_CREDITED_GAP_MS: a longer one is the machine asleep, not
  // the app running, and must not be credited as uptime.
  const lastTickRef = useRef<number | null>(null);
  const carryMsRef = useRef(0);
  useEffect(() => {
    const MAX_CREDITED_GAP_MS = 15 * 60_000;
    lastTickRef.current = Date.now();
    carryMsRef.current = 0;

    const tick = async () => {
      if (!userId) return;
      const now = Date.now();
      const gap = Math.max(0, now - (lastTickRef.current ?? now));
      lastTickRef.current = now;
      carryMsRef.current += Math.min(gap, MAX_CREDITED_GAP_MS);
      const minutes = Math.floor(carryMsRef.current / 60_000);
      carryMsRef.current -= minutes * 60_000;

      try {
        // Check for midnight reset before heartbeat
        await checkDailyReset();

        const deviceRef = ref(db, `users/${userId}/devices/${deviceId}`);
        await update(deviceRef, {
          name: deviceName,
          platform: DEVICE_PLATFORM, // which kind of device this is (desktop-sync)
          ...(minutes > 0 ? { minutesToday: increment(minutes) } : {}),
          minutesDate: new Date(now).toLocaleDateString('en-CA'), // the day these minutes are for
          lastSync: now,
          // lastSeen (server time) and kind: other devices see this one is alive.
          ...heartbeatFields(),
        });
      } catch (error) {
        // Give the minutes back so the next tick retries them.
        carryMsRef.current += minutes * 60_000;
        console.error("❌ OMNI-SYNC ERROR:", error);
      }
    };

    tick();
    const interval = setInterval(tick, 60000);
    return () => clearInterval(interval);
  }, [userId, deviceId, deviceName]);

  // 4. Listen to Firebase State (Devices, Config, Blocks)
  useEffect(() => {
    if (!userId) return;
    const devicesRef = ref(db, `users/${userId}/devices`);
    const configRef = ref(db, `users/${userId}/config`);
    const blocksRef = ref(db, `users/${userId}/customBlocks`);

    const unsubs = [
      onValue(configRef, (snapshot) => {
        const data = snapshot.val();
        if (data?.lockMode) setLockMode(data.lockMode);
        if (data?.autostartEnabled !== undefined) setAutostartEnabled(data.autostartEnabled);
        if (data?.focusActive !== undefined) setFocusActive(data.focusActive);
      }),
      onValue(blocksRef, (snapshot) => {
        const data = snapshot.val();
        const blocks = data ? (Object.values(data) as string[]) : [];
        setCustomBlocks(blocks);
      }),
      onValue(devicesRef, (snapshot) => {
        const data = snapshot.val();
        if (!data) return;

        let total = 0;
        const stats: DeviceStats[] = [];
        const today = new Date().toLocaleDateString('en-CA');
        const dayOf = (ms: number) => new Date(ms).toLocaleDateString('en-CA');

        Object.entries(data).forEach(([id, device]: [string, any]) => {
          // Only minutes for today count: no device wipes the others any more.
          const mins = minutesTodayOf(device, today, dayOf);
          total += mins;
          stats.push({
            id,
            name: device.name || (id === deviceId ? deviceName : id),
            minutes: mins,
          });
        });

        setDeviceBreakdown(stats);
        setTotalMinutesToday(total);
        
      })
    ];

    return () => unsubs.forEach(unsub => unsub());
  }, [userId, deviceId, deviceName]);

  // 5. Sync Minutes only: read once per account, then write only a local change
  //    (balanceSync.ts). Reading and writing in one effect keyed on the value
  //    wrote two values in turn for ever (1.3.2 T9).
  const balanceSync = useRef<BalanceSync>(UNREAD);
  useEffect(() => {
    balanceSync.current = UNREAD;
    if (!userId) return;
    let cancelled = false;
    get(ref(db, `users/${userId}/balance/minutes`))
      .then((snapshot) => {
        if (cancelled) return;
        const minutes = storedMinutes(snapshot.val());
        balanceSync.current = { uid: userId, known: minutes };
        setLocalMinutes(minutes);
      })
      .catch((err) => console.warn("[OmniSync] balance not read; not written this run:", err));
    return () => {
      cancelled = true;
    };
  }, [userId]);

  useEffect(() => {
    const minutes = balanceToWrite(balanceSync.current, userId, localMinutes);
    if (minutes === null || !userId) return;
    balanceSync.current = { uid: userId, known: minutes };
    update(ref(db, `users/${userId}/balance`), { minutes }).catch((err) =>
      console.warn("[OmniSync] balance write failed:", err)
    );
  }, [localMinutes, userId]);

  const syncWithRustEngine = async (blockList: string[]) => {
    setIsSyncing(true);
    try {
      // sync_lock_state returns Result<String,String> — resolves → online, rejects → offline
      // In a plain browser (non-Tauri) this will throw and set engineOffline=true
      await invoke("sync_lock_state", {
        isLocked: false,
        lockMode: lockMode,
        blacklist: blockList,
        focusActive: focusActive
      });
      setEngineOffline(false);
    } catch (err) {
      console.warn("[Enforcer] sync_lock_state failed (not in Tauri or IPC error):", err);
      setEngineOffline(true);
    } finally {
      setIsSyncing(false);
    }
  };

  // 6. Tauri Enforcer Sync (background — fires whenever lock state or blocklist changes)
  useEffect(() => {
    syncWithRustEngine(customBlocks);
  }, [lockMode, customBlocks, focusActive]);



  const updateAutostart = async (enabled: boolean) => {
    if (!userId) return;
    const configRef = ref(db, `users/${userId}/config`);
    await update(configRef, { autostartEnabled: enabled });
  };


  return { 
    deviceBreakdown, 
    lockMode,
    totalMinutesToday,
    autostartEnabled,
    updateAutostart,
    customBlocks,
    isSyncing,
    engineOffline
  };
}

