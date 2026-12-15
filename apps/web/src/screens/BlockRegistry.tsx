import { useState, useEffect, useCallback, useMemo } from "react";
import { focusSessions, type LogEntry } from "../hooks/accountLog";
import { useAccountLog } from "../hooks/useAccountLog";
import { normalizeSite } from "./siteInput";
import { Sticker } from "../theme/stickers";
import { motion, AnimatePresence } from "framer-motion";
import { Plus, Trash2, ShieldAlert, AlertTriangle, Lock, Clock, User, Search, MousePointer2, FolderOpen, RefreshCcw, X, Power } from "lucide-react";
import { listen } from "@tauri-apps/api/event";
import { invoke } from "@tauri-apps/api/core";
import { open } from "@tauri-apps/plugin-dialog";
import { db } from "@lock-in/firebase";
import { ref, onValue, set, remove, update } from "firebase/database";
import { guardWrite, reportWriteFailure } from "../writeFailures";
import { logUiEvent } from "../uiEventLog";
import { getDeviceId } from "../deviceId";
import { DeleteAccountButton } from "../components/DeleteAccountButton";
import { WeeklyGoalSettings } from "../components/WeeklyGoalSettings";
import type { Goal, GoalNext } from "../hooks/weeklyGoal";
import { CompanionSettings } from "../components/CompanionSettings";
import { ProWaitlistRow } from "../components/ProWaitlist";
import { useEntitlement } from "../billing/useEntitlement";
import { SubscriptionSettings } from "../billing/Subscription";
import { LegalSettingsRow } from "../billing/LegalLinks";
import { StudyConsentRow } from "../components/Study";
import { AppearancePicker } from "../theme/AppearancePicker";
import { useCopy } from "../theme/copy";
import { HELD_LABEL, heldSites, heldToast } from "./heldBlocks";
import type { EnforcerState } from "../components/EnforcerDisarmPanel";

export const DEFAULT_WEB_BLOCKS = [
  'tiktok.com', 'youtube.com', 'netflix.com', 'instagram.com', 'facebook.com',
  'twitter.com', 'crazygames.com', 'reddit.com', 'twitch.tv', 'x.com',
  'pinterest.com', 'snapchat.com',
];

interface BlockRegistryProps {
  userId: string;
  userName: string;
  blockedApps: string[];
  addBlock: (exe: string) => Promise<void>;
  removeBlock: (exe: string) => Promise<void>;
  totalMinutesToday: number;
  _updateAutostart: (enabled: boolean) => Promise<void>;
  isSyncing: boolean;
  engineOffline: boolean;
  /** A session is running: removals apply after it ends (1.3.1 H1). */
  sessionActive?: boolean;
  /** The account's weekly goal, shared with the phone. */
  goal?: Goal;
  /** A lower goal waiting for next Monday. */
  goalNext?: GoalNext | null;
  setGoal?: (g: Goal) => void;
}

export function BlockRegistry({
  userId,
  userName,
  blockedApps,
  addBlock,
  removeBlock,
  totalMinutesToday,
  _updateAutostart,
  isSyncing,
  engineOffline,
  sessionActive = false,
  goal = null,
  goalNext = null,
  setGoal
}: BlockRegistryProps) {
  const billing = useEntitlement(userId);
  const [newExe, setNewExe] = useState("");

  // ── 1.3.1 H1: removals during a session apply after it ──────────────────
  // Sites: what the session started with (sessionState.blockedUrls) less what
  // the lists show now. Apps: what Rust still kills that the lists dropped.
  const [sessionUrls, setSessionUrls] = useState<unknown>(undefined);
  const [heldApps, setHeldApps] = useState<string[]>([]);
  const refreshHeldApps = useCallback(() => {
    invoke<EnforcerState>("get_enforcer_state")
      .then((s) => setHeldApps(s.session_held ?? []))
      .catch(() => {});
  }, []);
  useEffect(() => {
    if (!sessionActive) {
      setSessionUrls(undefined);
      setHeldApps([]);
      return;
    }
    const off = onValue(ref(db, `users/${userId}/sessionState/blockedUrls`), (snap) => setSessionUrls(snap.val()));
    refreshHeldApps();
    const timer = setInterval(refreshHeldApps, 4000);
    return () => {
      off();
      clearInterval(timer);
    };
  }, [sessionActive, userId, refreshHeldApps]);
  /** Say so when a removal waits for the session's end, instead of a silent no-op. */
  const noteHeld = (name: string) => {
    if (!sessionActive) return;
    reportWriteFailure(heldToast(name), undefined, "info");
    setTimeout(refreshHeldApps, 800);
  };
  const [isDragging, setIsDragging] = useState(false);
  const [errorMessage, setErrorMessage] = useState("");
  const [runningApps, setRunningApps] = useState<string[]>([]);
  const [isScannerOpen, setIsScannerOpen] = useState(false);
  const [isScanning, setIsScanning] = useState(false);
  const [scannerSearch, setScannerSearch] = useState("");

  // Permanent lock state
  const [permanentApps, setPermanentApps] = useState<string[]>([]);
  const [permanentWebBlocks, setPermanentWebBlocks] = useState<Record<string, string>>({});
  // Opt-in: renders OFF until the OS says otherwise. Was `true`, which showed
  // the toggle lit before get_autostart_state had answered.
  const [autostartOn, setAutostartOn] = useState(false);
  // Store build only: Windows refused because the user turned it off in Settings.
  const [autostartNote, setAutostartNote] = useState<string | null>(null);
  // Default on; Rust owns the value.
  const [closeToTray, setCloseToTray] = useState(true);

  // Vault Status Panel state
  const [extensionLastSeen, setExtensionLastSeen] = useState<number | null>(null);
  const [blockedAppsCount, setBlockedAppsCount] = useState(0);
  // The last session the user started, on any device.
  const log = useAccountLog(userId);
  const lastSessionMins = useMemo(
    () => focusSessions(log.entries).reduce<LogEntry | null>((a, e) => (a && a.endedAt >= e.endedAt ? a : e), null)?.minutes ?? null,
    [log]
  );
  const t = useCopy();
  const [now, setNow] = useState(Date.now());

  // Web Blocker Registry state
  const [customWebBlocks, setCustomWebBlocks] = useState<Record<string, boolean>>({});
  const [removedDefaults, setRemovedDefaults] = useState<string[]>([]);
  const [newWebDomain, setNewWebDomain] = useState('');

  useEffect(() => {
    const interval = setInterval(() => setNow(Date.now()), 10000);
    return () => clearInterval(interval);
  }, []);

  // The switch shows what Windows says. Read on mount, after every toggle, and
  // whenever the window regains focus: it can also change in Settings > Apps >
  // Startup while Lock-In is open.
  const readAutostart = useCallback(
    (reportFailure: boolean) =>
      invoke<boolean>('get_autostart_state')
        .then((enabled) => setAutostartOn(enabled))
        .catch((err) => {
          // A failed read must not claim autostart is on. Opt-in means OFF
          // unless the OS positively confirms it. Say so, or OFF looks true.
          setAutostartOn(false);
          logUiEvent('autostart-error', userId);
          if (reportFailure) {
            reportWriteFailure("Couldn't read launch-on-startup from Windows, so this switch may be wrong.", err);
          }
        }),
    [userId]
  );

  useEffect(() => {
    readAutostart(true);
    const onFocus = () => readAutostart(false);
    window.addEventListener('focus', onFocus);
    return () => window.removeEventListener('focus', onFocus);
  }, [readAutostart]);

  useEffect(() => {
    invoke<{ close_to_tray?: boolean }>('get_enforcer_state')
      .then((s) => setCloseToTray(s.close_to_tray !== false))
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (!userId) return;
    const extRef = ref(db, `users/${userId}/extension_state/last_seen`);
    const unsubExt = onValue(extRef, (snap) => setExtensionLastSeen(snap.val()));

    const blocksRef = ref(db, `users/${userId}/blockedApps`);
    const unsubBlocks = onValue(blocksRef, (snap) => {
      const d = snap.val();
      setBlockedAppsCount(d ? Object.keys(d).length : 0);
    });

    const permExeRef = ref(db, `users/${userId}/permanentExe`);
    const unsubPermExe = onValue(permExeRef, (snap) => {
      const d = snap.val();
      setPermanentApps(d ? (Object.values(d) as string[]).filter(v => typeof v === 'string') : []);
    });

    const permWebRef = ref(db, `users/${userId}/permanentBlocks`);
    const unsubPermWeb = onValue(permWebRef, (snap) => {
      setPermanentWebBlocks(snap.val() || {});
    });

    return () => { unsubExt(); unsubBlocks(); unsubPermExe(); unsubPermWeb(); };
  }, [userId]);

  const webGuardStatus = extensionLastSeen !== null && (now - extensionLastSeen) < 300000;

  // Web Blocker Registry — Firebase reads. The open-tabs scanner that used to
  // subscribe to users/{uid}/openTabs is gone: tab lists are no longer uploaded
  // (F5) and the rules now reject openTabs writes outright.
  useEffect(() => {
    if (!userId) return;
    const u2 = onValue(ref(db, `users/${userId}/customBlocks`), s => setCustomWebBlocks(s.val() || {}));
    const u3 = onValue(ref(db, `users/${userId}/removedDefaults`), s => setRemovedDefaults(s.val() || []));
    return () => { u2(); u3(); };
  }, [userId]);

  // ── Add-entry gate ────────────────────────────────────────────────────────
  // EVERY path that adds an exe (typed, picker, drag-drop, browse) goes
  // through here. Rust classifies the term first — ok / warn / rejected —
  // and nothing is written to Firebase until the operator confirms in a
  // dialog that states plainly the app will be force-closed, without a save
  // prompt, whenever a session runs. Rejections surface their reason in the
  // registry error banner instead of vanishing at the Rust boundary.
  type BlockEntryVerdict = {
    verdict: "ok" | "warn" | "rejected";
    cleaned: string | null;
    reason: string | null;
  };
  const [pendingAdd, setPendingAdd] = useState<{ exe: string; verdict: BlockEntryVerdict } | null>(null);
  const [pendingBusy, setPendingBusy] = useState(false);

  const requestAddBlock = useCallback(async (exe: string) => {
    if (blockedApps.includes(exe)) return;
    let verdict: BlockEntryVerdict;
    try {
      verdict = await invoke<BlockEntryVerdict>("classify_block_entry", { raw: exe });
    } catch {
      // Not running under Tauri (plain-browser dev). Still confirm — the
      // enforcer re-validates at its own boundary regardless.
      verdict = { verdict: "ok", cleaned: exe, reason: null };
    }
    if (verdict.verdict === "rejected") {
      setErrorMessage(`"${exe}" refused — ${verdict.reason ?? "invalid block entry"}`);
      return;
    }
    setErrorMessage("");
    setPendingAdd({ exe, verdict });
  }, [blockedApps]);

  const confirmPendingAdd = async () => {
    if (!pendingAdd) return;
    setPendingBusy(true);
    try {
      await addBlock(pendingAdd.exe);
      setPendingAdd(null);
    } catch (err) {
      setErrorMessage("Failed to save block entry.");
      console.error(err);
    } finally {
      setPendingBusy(false);
    }
  };

  useEffect(() => {
    const unlistenDrop = listen<string[]>('tauri://file-drop', async (event) => {
      setIsDragging(false);
      const filePaths = event.payload;
      if (!filePaths || filePaths.length === 0) return;
      
      const path = filePaths[0];
      const fileName = path.split('\\').pop()!.split('/').pop()!;
      const extension = fileName.split('.').pop()?.toLowerCase();

      // 1. Resolve Shortcuts (.lnk)
      if (extension === 'lnk') {
        try {
          const resolvedPath = await invoke<string>('resolve_shortcut', { shortcutPath: path });
          const resolvedFileName = resolvedPath.split('\\').pop()!.split('/').pop()!;
          const resolvedExtension = resolvedFileName.split('.').pop()?.toLowerCase();
          
          if (resolvedExtension !== 'exe') {
             setErrorMessage("Shortcut does not point to an .exe file.");
             return;
          }
          
          const normalizedExe = resolvedFileName.toLowerCase();
          setErrorMessage("");
          if (!blockedApps.includes(normalizedExe)) {
            requestAddBlock(normalizedExe);
          }
        } catch (err) {
          setErrorMessage("Failed to resolve shortcut.");
          console.error(err);
        }
        return;
      }
      
      // 2. Strict .exe Validation
      if (extension !== 'exe') {
        setErrorMessage("Only .exe files are supported.");
        return;
      }

      // 3. Prevent Duplicates and Normalize Case
      const normalizedExe = fileName.toLowerCase();
      setErrorMessage(""); // Clear errors
      
      if (!blockedApps.includes(normalizedExe)) {
        requestAddBlock(normalizedExe);
      }
    });

    const unlistenHover = listen('tauri://file-drop-hover', () => {
      setIsDragging(true);
    });

    const unlistenCancelled = listen('tauri://file-drop-cancelled', () => {
      setIsDragging(false);
    });

    return () => {
      unlistenDrop.then(f => f());
      unlistenHover.then(f => f());
      unlistenCancelled.then(f => f());
    };
  }, [blockedApps, requestAddBlock]);

  const handleAdd = async () => {
    if (!newExe.trim()) return;
    const name = newExe.trim().toLowerCase();
    const finalName = name.endsWith(".exe") ? name : `${name}.exe`;
    setNewExe("");
    // Gate, don't write. The confirm dialog carries the name from here.
    await requestAddBlock(finalName);
  };

  // Web Blocker helpers
  const visibleDefaultDomains = DEFAULT_WEB_BLOCKS.filter(d => !removedDefaults.includes(d));
  const shownSite = (key: string, value: unknown) => (typeof value === 'string' ? value : key.replace(/_/g, '.'));
  // Every site in the list below, once each: what the count says.
  const listedSites = [
    ...new Set([
      ...visibleDefaultDomains,
      ...Object.entries(customWebBlocks).map(([k, v]) => shownSite(k, v)),
      ...Object.entries(permanentWebBlocks).map(([k, v]) => shownSite(k, v)),
    ]),
  ];
  const siteCheck = normalizeSite(newWebDomain);
  const siteTaken = siteCheck.ok && listedSites.includes(siteCheck.domain);
  const sitePreview = !newWebDomain.trim()
    ? null
    : siteCheck.ok
      ? siteTaken
        ? { bad: true, text: t("blocks.site.already", { domain: siteCheck.domain }) }
        : { bad: false, text: t("blocks.site.willBlock", { domain: siteCheck.domain }) }
      : { bad: true, text: siteCheck.reason === "app" ? t("blocks.site.app") : t("blocks.site.bad") };

  // Every Block Registry write goes through guardWrite: fire-and-forget so no
  // button can hang offline, and a refusal is a toast instead of an uncaught
  // rejection in a console nobody sees.
  const removeDefaultBlock = (domain: string) => {
    noteHeld(domain);
    // removedDefaults is stored as an array; always write it whole. Deleting a
    // single index would turn it into an object and break every .includes().
    guardWrite(
      set(ref(db, `users/${userId}/removedDefaults`), [...removedDefaults, domain]),
      `Couldn't remove ${domain} from your default blocks. It's still blocked.`
    );
  };

  const removeCustomBlock = (domain: string) => {
    noteHeld(domain);
    const safeKey = domain.replace(/\./g, '_');
    guardWrite(
      remove(ref(db, `users/${userId}/customBlocks/${safeKey}`)),
      `Couldn't remove ${domain}. It's still blocked.`
    );
  };

  const addWebBlockManual = () => {
    // "youtube", "https://www.YouTube.com/watch?v=x" … all become youtube.com (siteInput.ts).
    const checked = normalizeSite(newWebDomain);
    if (!checked.ok) return;
    const domain = checked.domain;
    if (listedSites.includes(domain)) return;
    const safeKey = domain.replace(/\./g, '_');
    setNewWebDomain('');
    guardWrite(
      set(ref(db, `users/${userId}/customBlocks/${safeKey}`), domain),
      `Couldn't add ${domain} to your blocks. It isn't blocked yet — try again.`
    );
  };

  const handleToggleCloseToTray = async () => {
    const next = !closeToTray;
    try {
      setCloseToTray(await invoke<boolean>('set_close_to_tray', { enabled: next }));
    } catch (err) {
      reportWriteFailure(
        `Couldn't change that setting, so closing the window still ${closeToTray ? 'keeps Lock-In running' : 'quits Lock-In'}.`,
        err
      );
    }
  };

  const handleToggleAutostart = async () => {
    const previous = autostartOn;
    const newState = !previous;
    // The switch follows what Windows reports back, never what was asked for:
    // in the Store build a StartupTask the user disabled in Settings stays off.
    let result: { enabled: boolean; state: string };
    try {
      result = await invoke<{ enabled: boolean; state: string }>('toggle_autostart', { enable: newState });
    } catch (err) {
      logUiEvent('autostart-error', userId);
      reportWriteFailure(
        `Couldn't turn launch-on-startup ${newState ? 'on' : 'off'}. The switch shows what Windows says now.`,
        err
      );
      await readAutostart(false);
      return;
    }
    setAutostartOn(result.enabled);
    setAutostartNote(result.state === 'DisabledByUser' ? 'Turn it on in Settings > Apps > Startup' : null);
    await readAutostart(true);
    if (result.enabled === previous) return;
    // Firebase only mirrors the setting for other surfaces; don't block on it.
    guardWrite(
      _updateAutostart(result.enabled),
      "Launch-on-startup changed on this PC, but the setting didn't sync to your account."
    );
  };

  // Moving an entry between session and permanent is ONE multi-path update, so
  // it is always in exactly one list. These used to be 2-3 separate writes:
  // a failure part-way left an entry in both lists or neither, and between
  // the steps of a move to session it was briefly not blocked at all.
  const makeExePermanent = (exe: string) => {
    const safeKey = exe.replace(/\./g, '_');
    guardWrite(
      update(ref(db), {
        [`users/${userId}/permanentExe/${safeKey}`]: exe,
        [`users/${userId}/blockedApps/${safeKey}`]: null,
        [`users/${userId}/blockedApps_meta/${safeKey}`]: null,
      }),
      `Couldn't make ${exe} permanent. It's still a session block.`
    );
  };

  const makeExeSession = async (exe: string) => {
    const safeKey = exe.replace(/\./g, '_');
    // This PC is adding it, as handleAddExe does: Rust approves it here instead
    // of staging it for approval (M4). Outside the desktop app there's no enforcer.
    await invoke("note_local_exe", { name: exe }).catch(() => {});
    guardWrite(
      update(ref(db), {
        [`users/${userId}/permanentExe/${safeKey}`]: null,
        [`users/${userId}/blockedApps/${safeKey}`]: exe,
        // For desktop 1.3.0 on other PCs; this build doesn't read it.
        [`users/${userId}/blockedApps_meta/${safeKey}`]: getDeviceId(),
      }),
      `Couldn't move ${exe} back to session blocks. It's still permanent.`
    );
  };

  const removePermanentExe = (exe: string) => {
    noteHeld(exe);
    const safeKey = exe.replace(/\./g, '_');
    guardWrite(
      remove(ref(db, `users/${userId}/permanentExe/${safeKey}`)),
      `Couldn't remove the permanent block on ${exe}. It's still blocked.`
    );
  };

  // PERM is only offered on custom entries, so removedDefaults is deliberately
  // left alone. (This used to delete the whole removedDefaults list, turning
  // every default the user had removed back on.)
  const makeWebPermanent = (domain: string) => {
    const safeKey = domain.replace(/\./g, '_');
    guardWrite(
      update(ref(db), {
        [`users/${userId}/permanentBlocks/${safeKey}`]: domain,
        [`users/${userId}/customBlocks/${safeKey}`]: null,
      }),
      `Couldn't make ${domain} permanent. It's still a session block.`
    );
  };

  const makeWebSession = (domain: string) => {
    const safeKey = domain.replace(/\./g, '_');
    guardWrite(
      update(ref(db), {
        [`users/${userId}/permanentBlocks/${safeKey}`]: null,
        [`users/${userId}/customBlocks/${safeKey}`]: domain,
      }),
      `Couldn't move ${domain} back to session blocks. It's still permanent.`
    );
  };

  const removePermanentWeb = (key: string, domain: string) => {
    noteHeld(domain);
    guardWrite(
      remove(ref(db, `users/${userId}/permanentBlocks/${key}`)),
      `Couldn't remove the permanent block on ${domain}. It's still blocked.`
    );
  };

  const handleBrowse = async () => {
    try {
      const selected = await open({
        multiple: false,
        filters: [{ name: 'Applications', extensions: ['exe', 'lnk'] }]
      });
      if (!selected) return;
      
      const path = selected;
      const fileName = path.split('\\').pop()!.split('/').pop()!;
      const extension = fileName.split('.').pop()?.toLowerCase();
      
      if (extension === 'lnk') {
        const targetPath = await invoke<string>('resolve_shortcut', { shortcutPath: path });
        const targetFileName = targetPath.split('\\').pop()!.split('/').pop()!;
        const normalizedExe = targetFileName.toLowerCase();
        if (!blockedApps.includes(normalizedExe)) {
          await requestAddBlock(normalizedExe);
        }
      } else if (extension === 'exe') {
        const normalizedExe = fileName.toLowerCase();
        if (!blockedApps.includes(normalizedExe)) {
          await requestAddBlock(normalizedExe);
        }
      }
    } catch (err) {
      setErrorMessage("Failed to browse files.");
      console.error(err);
    }
  };

  const handleOpenScanner = async () => {
    setIsScannerOpen(true);
    setIsScanning(true);
    try {
      const apps = await invoke<string[]>('get_running_apps');
      setRunningApps(apps);
    } catch (err) {
      console.error("Failed to scan running apps:", err);
      setErrorMessage("Scanner failed.");
    } finally {
      setIsScanning(false);
    }
  };

  const filteredRunningApps = runningApps.filter(app => 
    app.toLowerCase().includes(scannerSearch.toLowerCase())
  );

  return (
    <div className="h-full overflow-y-auto pt-8 -mt-8 pb-40 animate-in fade-in slide-in-from-bottom-4 duration-700">
      <div className="flex flex-col min-[1100px]:flex-row gap-8 w-full" style={{ paddingBottom: '200px', alignItems: 'flex-start' }}>
        {/* LEFT COLUMN: GLOBAL CONTROLS */}
        <div className="w-full min-[1100px]:w-[450px] shrink-0 flex flex-col gap-8 self-start">
        {/* APPEARANCE — first, because it changes everything below it */}
        <AppearancePicker />

        {/* IDENTITY */}
        <section className="bg-surface border-1 border-ink p-8 rounded-2xl shadow-[shadow:var(--shadow-2)]">
          <div className="relative isolate flex items-center gap-3 mb-6">
            <Sticker slot="blocks.identity" />
            <User size={18} className="text-ink" />
            <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("blocks.identity")}</h2>
          </div>
          <input
            value={userName}
            readOnly
            className="w-full bg-ground border-1 border-dashed border-ink/20 rounded-lg px-5 py-4 text-3xl font-bold text-ink/40 outline-none cursor-not-allowed select-none transition-all"
            spellCheck="false"
            placeholder="DESIGNATION"
          />
          <p className="text-[9px] font-bold text-ink/30 label-plain mt-3 italic tracking-wider">
            OPERATOR HANDLE LOCKED — SET ON REGISTRATION
          </p>
        </section>

        {/* UPTIME TRACKER */}
        <section className="bg-surface border-1 border-ink p-8 rounded-2xl shadow-[shadow:var(--shadow-2)] flex flex-col justify-between">
          <div>
            <div className="relative isolate flex items-center gap-3 mb-8">
            <Sticker slot="blocks.telemetry" />
              <Clock size={18} className="text-ink" />
              <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("blocks.telemetry")}</h2>
            </div>
            
            <div className="flex flex-col gap-6 mb-8">
              <div className="flex justify-between items-end">
                <span className="text-5xl font-black text-ink tracking-tighter tabular-nums">
                  {!totalMinutesToday ? "00:00 — STANDBY" : `${String(Math.floor(totalMinutesToday / 60)).padStart(2, '0')}:${String(Math.floor(totalMinutesToday % 60)).padStart(2, '0')}`}
                </span>
              </div>
            </div>
          </div>
          
          <div className="w-full bg-ground border-1 border-dashed border-ink/20 py-4 rounded-lg flex items-center justify-center">
             <span className="font-black label-plain text-[10px] tracking-widest text-ink/40">{t("blocks.uptime")}</span>
          </div>
        </section>

        {/* BOOT INITIALIZATION */}
        <section className="bg-surface border-1 border-ink p-6 rounded-2xl shadow-[shadow:var(--shadow-2)]">
          <div className="relative isolate flex items-center gap-3 mb-4">
            <Sticker slot="blocks.boot" />
            <Power size={18} className="text-ink" />
            <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("blocks.boot")}</h2>
          </div>
          <div className="flex items-center justify-between">
            <div>
              <p className="text-sm font-black text-ink label-plain tracking-tight">{t("blocks.autostart")}</p>
              <p className="text-[9px] font-bold text-ink/40 mt-1">Lock-In opens when your PC starts so uptime tracking begins automatically</p>
              {autostartNote && (
                <p className="text-[9px] font-bold text-ink mt-1">{autostartNote}</p>
              )}
            </div>
            <button
              onClick={handleToggleAutostart}
              style={{
                position: 'relative',
                display: 'inline-flex',
                alignItems: 'center',
                width: '48px',
                height: '26px',
                borderRadius: '999px',
                border: '2px solid var(--ink-2)',
                background: autostartOn ? 'var(--highlight-2)' : 'transparent',
                cursor: 'pointer',
                transition: 'background 0.2s',
                flexShrink: 0,
                padding: 0,
                outline: 'none',
              }}
            >
              <span
                style={{
                  position: 'absolute',
                  top: '2px',
                  left: autostartOn ? '24px' : '2px',
                  width: '18px',
                  height: '18px',
                  borderRadius: '50%',
                  background: 'var(--ink-2)',
                  transition: 'left 0.2s',
                }}
              />
            </button>
          </div>
          <div className="flex items-center justify-between mt-5">
            <div>
              <p className="text-sm font-black text-ink label-plain tracking-tight">Keep running when the window is closed</p>
              <p className="text-[9px] font-bold text-ink/40 mt-1">Lock-In stays in the tray. During a session, closing always hides it</p>
            </div>
            <button
              onClick={handleToggleCloseToTray}
              role="switch"
              aria-checked={closeToTray}
              aria-label="Keep running when the window is closed"
              style={{
                position: 'relative',
                display: 'inline-flex',
                alignItems: 'center',
                width: '48px',
                height: '26px',
                borderRadius: '999px',
                border: '2px solid var(--ink-2)',
                background: closeToTray ? 'var(--highlight-2)' : 'transparent',
                cursor: 'pointer',
                transition: 'background 0.2s',
                flexShrink: 0,
                padding: 0,
                outline: 'none',
              }}
            >
              <span
                style={{
                  position: 'absolute',
                  top: '2px',
                  left: closeToTray ? '24px' : '2px',
                  width: '18px',
                  height: '18px',
                  borderRadius: '50%',
                  background: 'var(--ink-2)',
                  transition: 'left 0.2s',
                }}
              />
            </button>
          </div>
        </section>

        {setGoal && <WeeklyGoalSettings goal={goal} next={goalNext} onChange={setGoal} />}

        <CompanionSettings userId={userId} />

        {/* OPTIONAL STUDY (1.3.1): off unless turned on */}
        <StudyConsentRow userId={userId} />

        {/* SUBSCRIPTION (1.4.0): only while the paywall is on */}
        <SubscriptionSettings billing={billing} />

        {/* PRO WAITLIST (1.3.1): not built, nothing sold. Gone while the paywall is on. */}
        {!billing.paywallOn && <ProWaitlistRow userId={userId} />}

        {/* TERMS AND PRIVACY */}
        <LegalSettingsRow />

        {/* ACCOUNT DELETION (F6) */}
        <DeleteAccountButton userId={userId} />

        {/* WEB BLOCKER REGISTRY */}
        <section className="w-full bg-surface-alt border-1 border-ink-2 p-6 rounded-2xl shadow-[4px_4px_0px_var(--ink-2)] flex flex-col gap-4" style={{ height: 'auto', alignSelf: 'flex-start' }}>
          <div className="relative isolate flex items-center gap-3">
            <Sticker slot="blocks.web" />
            <Lock size={18} className="text-ink-2" />
            <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink-2/60">{t("blocks.web")}</h2>
          </div>

          {/* BLOCKED SITES REGISTRY */}
          <div>
            <div className="flex items-center gap-2 mb-2">
              <span className="text-[9px] font-black label-sm text-ink-2/50">{t("blocks.sites")}</span>
              <span className="text-[8px] font-black bg-ink-2 text-surface-inverse px-1.5 py-0.5 rounded-full" title={`${listedSites.length} sites in the list below`}>{listedSites.length}</span>
            </div>
            <div style={{ maxHeight: '200px', overflowY: 'auto' }} className="flex flex-col gap-1">
              <p className="text-[8px] font-black label-plain tracking-[0.3em] text-ink-2/30 mb-1">{t("blocks.default")}</p>
              {visibleDefaultDomains.map(domain => (
                <div key={domain} className="flex items-center justify-between px-3 py-1.5 bg-surface border border-ink-2/10 rounded-md">
                  <span className="text-[10px] font-mono text-ink-2/70">{domain}</span>
                  <button onClick={() => removeDefaultBlock(domain)} className="text-[8px] font-black text-danger-soft hover:text-danger-deep label-action-sm transition-colors">{t("blocks.remove")}</button>
                </div>
              ))}
              <p className="text-[8px] font-black label-plain tracking-[0.3em] text-ink-2/30 mt-2 mb-1">{t("blocks.custom")}</p>
              {Object.keys(customWebBlocks).length === 0 && Object.keys(permanentWebBlocks).length === 0 && heldSites(sessionUrls, listedSites).length === 0 ? (
                <p className="text-[9px] font-black label-plain tracking-wider text-ink-2/25 py-2 text-center">{t("blocks.none")}</p>
              ) : (
                <>
                  {Object.entries(customWebBlocks).map(([key, value]) => {
                    const displayDomain = typeof value === 'string' ? value : key.replace(/_/g, '.');
                    return (
                      <div key={key} className="flex flex-wrap items-center justify-between px-3 py-1.5 bg-surface border border-ink-2/10 rounded-md gap-x-2 gap-y-1">
                        <span className="text-[10px] font-mono text-ink-2/70 flex-1 truncate">{displayDomain}</span>
                        <span title={t("blocks.scope.siteSessionTip") ?? ""} aria-label={`${t("blocks.scope.session")}. ${t("blocks.scope.siteSessionTip") ?? ""}`} className="text-[7px] font-black label-plain px-1.5 py-0.5 border border-ink-2 text-ink-2 rounded whitespace-nowrap cursor-help">{t("blocks.scope.session")}</span>
                        <button onClick={() => makeWebPermanent(displayDomain)} title={t("blocks.scope.toAlwaysTip") ?? ""} className="text-[7px] font-black label-action-plain px-1.5 py-0.5 border border-ink-2/30 rounded text-ink-2/50 hover:bg-ink-2 hover:text-surface-inverse transition-colors whitespace-nowrap">{t("blocks.scope.toAlways")}</button>
                        <button onClick={() => removeCustomBlock(displayDomain)} className="text-[8px] font-black text-danger-soft hover:text-danger-deep label-action-sm transition-colors">✕</button>
                      </div>
                    );
                  })}
                  {heldSites(sessionUrls, listedSites).map((domain) => (
                    <div key={`held-${domain}`} className="flex flex-wrap items-center justify-between px-3 py-1.5 bg-surface border border-dashed border-ink-2/30 rounded-md gap-x-2 gap-y-1">
                      <span className="text-[10px] font-mono text-ink-2/50 flex-1 truncate line-through">{domain}</span>
                      <span className="text-[7px] font-black label-plain px-1.5 py-0.5 border border-ink-2/40 text-ink-2/70 rounded whitespace-nowrap">{HELD_LABEL}</span>
                    </div>
                  ))}
                  {Object.entries(permanentWebBlocks).map(([key, value]) => {
                    const displayDomain = typeof value === 'string' ? value : key.replace(/_/g, '.');
                    return (
                      <div key={key} className="flex flex-wrap items-center justify-between px-3 py-1.5 bg-highlight-2/10 border border-highlight-2 rounded-md gap-x-2 gap-y-1">
                        <span className="text-[10px] font-mono text-ink-2 flex-1 truncate">{displayDomain}</span>
                        <span title={t("blocks.scope.siteAlwaysTip") ?? ""} aria-label={`${t("blocks.scope.always")}. ${t("blocks.scope.siteAlwaysTip") ?? ""}`} className="text-[7px] font-black label-plain px-1.5 py-0.5 bg-highlight-2 text-ink-2 border border-ink-2 rounded whitespace-nowrap cursor-help">{t("blocks.scope.always")}</span>
                        <button onClick={() => makeWebSession(displayDomain)} title={t("blocks.scope.toSessionTip") ?? ""} className="text-[7px] font-black label-action-plain px-1.5 py-0.5 border border-ink-2/30 rounded text-ink-2/50 hover:bg-ink-2 hover:text-surface-inverse transition-colors whitespace-nowrap">{t("blocks.scope.toSession")}</button>
                        <button onClick={() => removePermanentWeb(key, displayDomain)} className="text-[8px] font-black text-danger-soft hover:text-danger-deep label-action-sm transition-colors">✕</button>
                      </div>
                    );
                  })}
                </>
              )}
            </div>
          </div>

          {/* C: MANUAL ADD */}
          <div className="flex flex-col gap-1.5 pt-3 border-t border-ink-2/10">
            <div className="flex gap-2">
              <input type="text" aria-describedby="site-preview site-help" value={newWebDomain} onChange={(e) => setNewWebDomain(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && addWebBlockManual()} placeholder={t("blocks.sitePlaceholder") ?? ""} className="flex-1 bg-surface border border-ink-2/30 rounded-lg px-3 py-2 text-[10px] font-mono text-ink-2 placeholder:text-ink-2/30 outline-none focus:border-ink-2 transition-colors" />
              <button onClick={addWebBlockManual} disabled={!siteCheck.ok || siteTaken} className="bg-ink-2 text-surface-inverse px-4 py-2 rounded-lg text-[9px] font-black label-action-sm hover:bg-ink transition-colors disabled:opacity-40">{t("blocks.addSite")}</button>
            </div>
            <p id="site-preview" role="status" className={`text-[10px] font-bold min-h-[14px] ${sitePreview?.bad ? 'text-danger-deep' : 'text-ink-2'}`}>{sitePreview?.text ?? ""}</p>
            <p id="site-help" className="text-[9px] font-bold text-ink-2/60 leading-snug">{t("blocks.scope.siteHelp")}</p>
          </div>
        </section>
      </div>

      {/* RIGHT COLUMN: BLACKLIST REGISTRY */}
      <div className="flex-1 flex flex-col gap-8 self-start">
        <section className="bg-surface border-1 border-ink rounded-2xl p-8 shadow-[shadow:var(--shadow-2)] flex flex-col" style={{ paddingBottom: '40px' }}>
          <div className="relative isolate flex items-center gap-3 mb-8">
            <Sticker slot="blocks.apps" />
            <ShieldAlert size={18} className="text-ink" />
            <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("blocks.apps")}</h2>
          </div>

          {errorMessage && (
            <motion.div 
              initial={{ opacity: 0, y: -10 }}
              animate={{ opacity: 1, y: 0 }}
              className="mb-6 p-4 bg-danger-50 border-1 border-danger-200 text-danger-600 text-[10px] font-bold label-plain tracking-wider rounded-xl flex items-center gap-3"
            >
              <ShieldAlert size={16} />
              {errorMessage}
            </motion.div>
          )}

          <div 
            className={`relative mb-8 border-1 border-dashed rounded-2xl p-10 flex flex-col items-center justify-center transition-all duration-300 ${
              isDragging 
                ? "border-ink bg-ink/5 scale-[1.02] shadow-lg" 
                : "border-ink/10 bg-ground hover:border-ink/20"
            }`}
          >
             <Plus size={40} strokeWidth={1} className={`mb-4 transition-colors duration-300 ${isDragging ? 'text-ink' : 'text-ink/20'}`} />
             <p className={`text-[10px] font-black label-plain tracking-[0.3em] text-center mb-6 transition-colors duration-300 ${isDragging ? 'text-ink' : 'text-ink/40'}`}>
               {isDragging ? t("blocks.dropActive") : t("blocks.drop")}
             </p>

             <button
               onClick={handleBrowse}
               className="hover-lift bg-surface text-ink border-1 border-ink px-6 py-3 rounded-lg font-black text-[9px] label-action-sm flex items-center gap-3 hover:-translate-y-1 hover:shadow-[shadow:var(--shadow-2)] active:translate-y-[2px] active:shadow-none transition-all shadow-[shadow:var(--shadow-1)]"
             >
               <FolderOpen size={14} />
               Browse Files
             </button>
          </div>
          
          <div className="flex gap-4 mb-8">
            <input
              type="text"
              value={newExe}
              onChange={(e) => setNewExe(e.target.value)}
              placeholder={t("blocks.appPlaceholder") ?? ""}
              className="flex-1 bg-surface border-1 border-ink shadow-[shadow:var(--shadow-1)] focus:translate-y-[2px] focus:shadow-none rounded-lg px-6 py-4 font-bold text-sm text-ink placeholder:text-ink/40 focus:outline-none transition-all disabled:opacity-50"
            />
            <button
              onClick={handleAdd}
              disabled={!newExe.trim() || isSyncing}
              className="hover-lift bg-ink text-surface-inverse border-1 border-ink px-8 rounded-lg font-black transition-all hover:-translate-y-1 hover:shadow-[shadow:var(--shadow-2)] active:translate-y-[2px] active:shadow-none disabled:opacity-50 flex items-center justify-center shadow-[shadow:var(--shadow-1)] min-w-[140px]"
            >
              {isSyncing ? (
                <span className="text-[10px] tracking-widest flex items-center gap-2">
                  <motion.div
                    animate={{ rotate: 360 }}
                    transition={{ repeat: Infinity, duration: 1, ease: "linear" }}
                  >
                    <Clock size={14} />
                  </motion.div>
                  SYNCING...
                </span>
              ) : (
                <Plus size={22} strokeWidth={3} className="text-highlight" />
              )}
            </button>
          </div>

          <p className="-mt-5 mb-6 text-[10px] font-bold text-ink/60 leading-snug">{t("blocks.scope.appHelp")}</p>

          <button
            onClick={handleOpenScanner}
            className="mb-8 w-full bg-ground border-1 border-ink border-dashed p-4 rounded-xl flex items-center justify-center gap-4 text-ink/40 hover:text-ink hover:border-solid hover:bg-surface transition-all group"
          >
            <MousePointer2 size={16} className="group-hover:animate-bounce" />
            <span className="text-[10px] font-black label-sm">{t("blocks.browse")}</span>
          </button>

          <div className="space-y-3 pr-2 pb-4">
            <h3 className="text-[9px] font-black label-plain tracking-[0.4em] text-ink/20 mb-4 px-2">
              LISTED PROTOCOLS // {blockedApps.length + permanentApps.length}
            </h3>
            <style>
              {`
                .custom-scrollbar::-webkit-scrollbar { width: 4px; }
                .custom-scrollbar::-webkit-scrollbar-track { background: transparent; }
                .custom-scrollbar::-webkit-scrollbar-thumb { background: var(--ink-2); border-radius: 2px; }
              `}
            </style>
            <div className="grid grid-cols-1 gap-3 overflow-y-auto custom-scrollbar" style={{ maxHeight: '200px', overflowY: 'auto', scrollbarWidth: 'thin', paddingRight: '4px' }}>
              {blockedApps.map((exe) => (
                <motion.div
                  layout
                  key={exe}
                  className="hover-lift group flex items-center justify-between bg-surface border-1 border-ink p-4 rounded-xl hover:-translate-y-1 hover:shadow-[shadow:var(--shadow-2)] transition-all shadow-[shadow:var(--shadow-1)]"
                >
                  <span className="font-bold text-sm truncate pr-2 text-ink/80 tracking-tight italic flex-1">{exe}</span>
                  <div className="flex items-center gap-2 shrink-0">
                    <span title={t("blocks.scope.appSessionTip") ?? ""} aria-label={`${t("blocks.scope.session")}. ${t("blocks.scope.appSessionTip") ?? ""}`} className="text-[7px] font-black label-plain px-1.5 py-0.5 border-1 border-ink text-ink rounded whitespace-nowrap cursor-help">{t("blocks.scope.session")}</span>
                    <button onClick={() => makeExePermanent(exe)} title={t("blocks.scope.toAlwaysTip") ?? ""} className="text-[7px] font-black label-action-plain px-2 py-0.5 border border-ink/30 rounded text-ink/40 hover:border-highlight-2 hover:text-ink transition-colors whitespace-nowrap">{t("blocks.scope.toAlways")}</button>
                    <button onClick={() => { noteHeld(exe); removeBlock(exe); }} className="text-ink/20 hover:text-danger-soft transition-colors ml-1">
                      <Trash2 size={14} />
                    </button>
                  </div>
                </motion.div>
              ))}
              {permanentApps.map((exe) => (
                <motion.div
                  layout
                  key={exe}
                  className="group flex items-center justify-between bg-highlight-2/10 border-1 border-highlight-2 p-4 rounded-xl transition-all"
                >
                  <span className="font-bold text-sm truncate pr-2 text-ink tracking-tight italic flex-1">{exe}</span>
                  <div className="flex items-center gap-2 shrink-0">
                    <span title={t("blocks.scope.appAlwaysTip") ?? ""} aria-label={`${t("blocks.scope.always")}. ${t("blocks.scope.appAlwaysTip") ?? ""}`} className="text-[7px] font-black label-plain px-1.5 py-0.5 bg-highlight-2 border-1 border-ink text-ink rounded whitespace-nowrap cursor-help">{t("blocks.scope.always")}</span>
                    <button onClick={() => makeExeSession(exe)} title={t("blocks.scope.toSessionTip") ?? ""} className="text-[7px] font-black label-action-plain px-2 py-0.5 border border-ink/30 rounded text-ink/40 hover:border-ink transition-colors whitespace-nowrap">{t("blocks.scope.toSession")}</button>
                    <button onClick={() => removePermanentExe(exe)} className="text-ink/20 hover:text-danger-soft transition-colors ml-1">
                      <Trash2 size={14} />
                    </button>
                  </div>
                </motion.div>
              ))}
              {heldApps.map((exe) => (
                <div
                  key={`held-${exe}`}
                  className="flex items-center justify-between bg-surface border-1 border-dashed border-ink/30 p-4 rounded-xl"
                >
                  <span className="font-bold text-sm truncate pr-2 text-ink/40 tracking-tight italic flex-1 line-through">{exe}</span>
                  <span className="text-[7px] font-black label-plain px-1.5 py-0.5 border-1 border-ink/40 text-ink/60 rounded whitespace-nowrap">{HELD_LABEL}</span>
                </div>
              ))}
              {blockedApps.length === 0 && permanentApps.length === 0 && heldApps.length === 0 && (
                <div className="flex flex-col items-center justify-center p-4 opacity-10" style={{ height: '80px', padding: '1rem' }}>
                  <ShieldAlert size={32} strokeWidth={1} />
                  <p className="text-[10px] font-black label-plain tracking-[0.3em] mt-2">{t("blocks.clear")}</p>
                </div>
              )}
            </div>
          </div>
        </section>

        <footer className="p-6 rounded-2xl border-1 border-ink shadow-[shadow:var(--shadow-3)] bg-ink text-surface-inverse" style={{ marginBottom: '180px' }}>
          <p className="text-[9px] font-black label-sm mb-4 text-surface-inverse/40">Vault Status</p>
          <div className="grid grid-cols-2 gap-px bg-surface-inverse/10 rounded-lg overflow-hidden border border-surface-inverse/10">
            {/* WEB GUARD */}
            <div className="bg-ink p-4 flex flex-col gap-1">
              <span className="text-[9px] font-black label-sm text-surface-inverse/40">Web Guard</span>
              <span className={`text-sm font-black label-plain tracking-tight ${webGuardStatus ? 'text-highlight-2' : 'text-alert'}`}>
                {webGuardStatus ? 'PAIRED' : 'OFFLINE'}
              </span>
            </div>
            {/* RUST SNIPER */}
            <div className="bg-ink p-4 flex flex-col gap-1 border-l border-surface-inverse/10">
              <span className="text-[9px] font-black label-sm text-surface-inverse/40">Rust Sniper</span>
              <span className={`text-sm font-black label-plain tracking-tight ${!engineOffline ? 'text-highlight-2' : 'text-alert'}`}>
                {!engineOffline ? 'ACTIVE' : 'OFFLINE'}
              </span>
            </div>
            {/* BLOCKED APPS */}
            <div className="bg-ink p-4 flex flex-col gap-1 border-t border-surface-inverse/10">
              <span className="text-[9px] font-black label-sm text-surface-inverse/40">Blocked Apps</span>
              <span className="text-sm font-black text-highlight-2">{blockedAppsCount}</span>
            </div>
            {/* LAST SESSION */}
            <div className="bg-ink p-4 flex flex-col gap-1 border-t border-l border-surface-inverse/10">
              <span className="text-[9px] font-black label-sm text-surface-inverse/40">Last Session</span>
              <span className={`text-sm font-black label-plain ${lastSessionMins !== null ? 'text-highlight-2' : 'text-surface-inverse/20'}`}>
                {lastSessionMins !== null ? `${lastSessionMins} MIN` : 'NONE'}
              </span>
            </div>
          </div>
        </footer>
      </div>
    </div>

      {/* ADD-ENTRY CONFIRMATION — every add path lands here before any write */}
      <AnimatePresence>
        {pendingAdd && (
          <div className="fixed inset-0 z-[60] flex items-center justify-center p-6">
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => !pendingBusy && setPendingAdd(null)}
              className="absolute inset-0 bg-ink/60 backdrop-blur-sm"
            />
            <motion.div
              initial={{ scale: 0.9, opacity: 0, y: 20 }}
              animate={{ scale: 1, opacity: 1, y: 0 }}
              exit={{ scale: 0.9, opacity: 0, y: 20 }}
              className={`relative w-full max-w-[480px] bg-surface border-2 p-8 flex flex-col gap-6 ${
                pendingAdd.verdict.verdict === "warn"
                  ? "border-danger-600 shadow-[12px_12px_0px_var(--danger-deep)]"
                  : "border-ink shadow-[shadow:var(--shadow-5)]"
              }`}
            >
              <div className="flex items-center gap-4">
                <div
                  className={`w-10 h-10 border-1 flex items-center justify-center ${
                    pendingAdd.verdict.verdict === "warn"
                      ? "bg-danger-100 border-danger-600"
                      : "bg-highlight border-ink"
                  }`}
                >
                  {pendingAdd.verdict.verdict === "warn" ? (
                    <AlertTriangle size={20} className="text-danger-600" />
                  ) : (
                    <ShieldAlert size={20} />
                  )}
                </div>
                <div>
                  <h2 className="text-xl font-black text-ink label-plain tracking-tight">
                    {pendingAdd.verdict.verdict === "warn" ? "Block a work app?" : "Confirm block"}
                  </h2>
                  <p className="text-[9px] font-black text-ink/30 label-sm">
                    {pendingAdd.exe}
                  </p>
                </div>
              </div>

              <p className="text-sm font-bold text-ink leading-relaxed">
                <span className="font-black">{pendingAdd.exe}</span> will be closed
                immediately, without saving, every 2 seconds for as long as a
                session is running.
              </p>

              {pendingAdd.verdict.verdict === "warn" && (
                <p className="text-[11px] font-bold text-danger-deep leading-relaxed bg-danger-50 border-1 border-danger-200 p-4">
                  {pendingAdd.verdict.reason} Anything unsaved in it is lost the
                  moment a session starts.
                </p>
              )}

              <div className="flex gap-3">
                <button
                  onClick={() => setPendingAdd(null)}
                  disabled={pendingBusy}
                  className="flex-1 py-4 border-1 border-ink bg-surface text-ink font-black text-[10px] label-action-sm hover:bg-ground transition-all disabled:opacity-40"
                >
                  Cancel
                </button>
                <button
                  onClick={confirmPendingAdd}
                  disabled={pendingBusy}
                  className={`flex-1 py-4 border-1 font-black text-[10px] label-action-sm transition-all disabled:opacity-40 ${
                    pendingAdd.verdict.verdict === "warn"
                      ? "bg-danger-600 border-danger-800 text-surface-inverse hover:bg-danger-deep"
                      : "bg-ink border-ink text-surface-inverse hover:bg-highlight hover:text-ink"
                  }`}
                >
                  {pendingBusy
                    ? "Saving..."
                    : pendingAdd.verdict.verdict === "warn"
                      ? "Block it anyway"
                      : "Block it"}
                </button>
              </div>
            </motion.div>
          </div>
        )}
      </AnimatePresence>

      {/* SCANNER MODAL */}
      <AnimatePresence>
        {isScannerOpen && (
          <div className="fixed inset-0 z-50 flex items-center justify-center p-6">
            <motion.div 
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => setIsScannerOpen(false)}
              className="absolute inset-0 bg-ink/60 backdrop-blur-sm"
            />
            <motion.div 
              initial={{ scale: 0.9, opacity: 0, y: 20 }}
              animate={{ scale: 1, opacity: 1, y: 0 }}
              exit={{ scale: 0.9, opacity: 0, y: 20 }}
              className="relative w-full max-w-[500px] bg-surface border-2 border-ink shadow-[shadow:var(--shadow-5)] p-8 flex flex-col max-h-[80vh]"
            >
              <div className="flex items-center justify-between mb-8">
                <div className="flex items-center gap-4">
                  <div className="w-10 h-10 bg-highlight border-1 border-ink flex items-center justify-center">
                    <RefreshCcw size={20} className={isScanning ? "animate-spin" : ""} />
                  </div>
                  <div>
                    <h2 className="text-xl font-black text-ink label-plain tracking-tight">Live Scanner</h2>
                    <p className="text-[9px] font-black text-ink/30 label-sm">Select Active Process</p>
                  </div>
                </div>
                <button onClick={() => setIsScannerOpen(false)} className="text-ink/20 hover:text-ink transition-colors">
                  <X size={24} />
                </button>
              </div>

              <div className="relative mb-6">
                <Search className="absolute left-4 top-1/2 -translate-y-1/2 text-ink/20" size={18} />
                <input 
                  autoFocus
                  placeholder="FILTER PROCESSES..."
                  value={scannerSearch}
                  onChange={(e) => setScannerSearch(e.target.value)}
                  className="w-full bg-ground border-1 border-ink rounded-lg pl-12 pr-6 py-4 font-bold text-sm outline-none focus:bg-surface transition-all"
                />
              </div>

              <div className="flex-1 overflow-y-auto pr-2 space-y-2 no-scrollbar">
                {isScanning ? (
                  <div className="py-20 flex flex-col items-center justify-center opacity-20">
                    <RefreshCcw size={40} className="animate-spin mb-4" />
                    <p className="text-[10px] font-black label-sm">Polling OS...</p>
                  </div>
                ) : filteredRunningApps.length > 0 ? (
                  filteredRunningApps.map(app => (
                    <button
                      key={app}
                      onClick={async () => {
                        // Close the scanner FIRST so the confirm dialog is not
                        // stacked under it, then gate — never write directly.
                        setIsScannerOpen(false);
                        await requestAddBlock(app);
                      }}
                      className="hover-lift w-full text-left bg-surface border-1 border-ink p-4 flex items-center justify-between group hover:bg-highlight transition-all hover:-translate-y-1 hover:shadow-[shadow:var(--shadow-2)] active:translate-y-0 active:shadow-none"
                    >
                      <span className="font-bold text-sm text-ink">{app}</span>
                      <Plus size={16} className="opacity-0 group-hover:opacity-100 transition-opacity" />
                    </button>
                  ))
                ) : (
                  <div className="py-20 flex flex-col items-center justify-center opacity-20">
                    <Search size={40} className="mb-4" />
                    <p className="text-[10px] font-black label-sm">No Matches Found</p>
                  </div>
                )}
              </div>
            </motion.div>
          </div>
        )}
      </AnimatePresence>
    </div>
  );
}
