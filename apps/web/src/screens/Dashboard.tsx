import { useState, useEffect, useMemo } from "react";
import { invoke } from "@tauri-apps/api/core";
import { Trash2, CheckCircle, Circle, Target } from "lucide-react";
import { db } from "@lock-in/firebase";
import { useCopy } from "../theme/copy";
import { useThemeToken } from "../theme/ThemeProvider";
import { useLockInStats } from "../hooks/useLockInStats";
import { bootSnapshot } from "../snapshot";
import { BailOut } from "../components/BailOut";
import { HoldButton } from "../components/HoldButton";
import { LockMark } from "../components/LockMark";
import { Sticker } from "../theme/stickers";
import { ref, onValue } from "firebase/database";
import type { LiveSession } from "../hooks/sync";
import { toLocalTime } from "../hooks/sync";
import { idleSyncLine, laptopLockCap } from "../hooks/followView";
import { serverNow, serverOffset } from "../serverTime";

const presets = [{ minutes: 25 }, { minutes: 45 }, { minutes: 60 }, { minutes: 90 }];

/** Test-only: shown only when %APPDATA%\com.lockin.app\DEV_MODE exists. */
const MICRO_PRESET = { minutes: 2 };

type Intention = { id: string; text: string; completed: boolean };

type DashboardProps = {
  userId: string;
  onStartSession: (minutes: number, taskLabel: string) => void;
  isActive: boolean;
  timeLeft: number;
  taskLabel: string;
  /** The running session is another device's, followed here (desktop-sync). */
  following?: boolean;
  /** When this PC's lock on the running session ends, server time (desktop-sync). */
  lockEnd?: number | null;
  /** Another device's session running now, in server time (desktop-sync). */
  remoteSession?: LiveSession | null;
  onEndSession: () => void;
  intentions: Intention[];
  setIntentions: (intentions: Intention[]) => void;
  /** False until the blockedApps listener has fired at least once. */
  blocklistHydrated: boolean;
  /** DEV_MODE file present: offer the 2-minute Micro session for testing. */
  devMode?: boolean;
};

export function Dashboard({
  userId,
  onStartSession,
  isActive,
  timeLeft,
  taskLabel,
  following = false,
  lockEnd = null,
  remoteSession = null,
  onEndSession,
  intentions,
  setIntentions,
  devMode = false,
  blocklistHydrated
}: DashboardProps) {
  const t = useCopy();
  const layout = useThemeToken("--dashboard-layout", "columns");
  const stats = useLockInStats(userId);
  const bento = layout === "bento";
  const [objective, setObjective] = useState("");
  /** Which preset the start button will use. Bento draws it on the accent. */
  const [selectedMinutes, setSelectedMinutes] = useState(25);
  /** Re-renders once a minute so "Ends at" does not go stale while idle. */
  const [nowTick, setNowTick] = useState(() => Date.now());
  const [newIntention, setNewIntention] = useState("");
  const [selectedDay, setSelectedDay] = useState<any | null>(null);
  const [history, setHistory] = useState<Record<string, number>>(() => bootSnapshot()?.history ?? {});
  /** Raw session entries, for the weekly card. Seeded from the snapshot. */
  /**
   * True only when the enforcer cannot be read at all. The instant abort is
   * reachable in exactly that case: if we cannot see what is armed, the
   * operator must still be able to get out.
   */
  const [enforcerUnknown, setEnforcerUnknown] = useState(false);
  useEffect(() => {
    if (!isActive) return;
    let alive = true;
    const probe = () =>
      invoke("get_enforcer_state")
        .then(() => alive && setEnforcerUnknown(false))
        .catch(() => alive && setEnforcerUnknown(true));
    void probe();
    const id = window.setInterval(probe, 5000);
    return () => {
      alive = false;
      window.clearInterval(id);
    };
  }, [isActive]);

  /**
   * Rust's disarm latch, read while idle with another device's session running:
   * it decides which line says why that session isn't blocking here
   * (desktop-sync). null until read, or if it can't be.
   */
  const [disarmLatch, setDisarmLatch] = useState<boolean | null>(null);
  /** The session whose lock here ended at the 240-minute cap, by id (desktop-sync). */
  const [cappedId, setCappedId] = useState<string | null>(null);
  const remoteLive = !isActive && remoteSession != null;
  useEffect(() => {
    if (!remoteLive) return;
    let alive = true;
    const read = () =>
      invoke<{ disarm_latch?: boolean; capped_session_id?: string | null }>("get_enforcer_state")
        .then((s) => {
          if (!alive) return;
          setDisarmLatch(s.disarm_latch === true);
          setCappedId(s.capped_session_id ?? null);
        })
        .catch(() => alive && setDisarmLatch(null));
    void read();
    const id = window.setInterval(read, 5000);
    return () => {
      alive = false;
      window.clearInterval(id);
    };
  }, [remoteLive]);
  /** A server time as this PC's clock shows it, in the format "Ends at" uses. */
  const clockTime = (server: number) =>
    new Date(toLocalTime(server, serverOffset())).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  // A followed session longer than Rust's 240-minute cap (desktop-sync).
  const cappedAt = laptopLockCap(following, remoteSession?.endTime, lockEnd);
  // Re-checked on the minute re-render (nowTick): no event marks its end.
  const idleLine = idleSyncLine(remoteSession, disarmLatch, serverNow(), cappedId);

  const [sessions, setSessions] = useState<{ minutes?: number; timestamp?: number }[]>(
    () => (bootSnapshot()?.sessionHistory ?? []) as { minutes?: number; timestamp?: number }[]
  );
  /** The operator's own estimate of what a normal day costs them, if they gave one. */
  const [baselineHours, setBaselineHours] = useState<number | null>(() => {
    const cfg = (bootSnapshot()?.config ?? {}) as { baselineHoursLost?: unknown };
    return typeof cfg.baselineHoursLost === "number" ? cfg.baselineHoursLost : null;
  });
  const [avgSessionMins, setAvgSessionMins] = useState<number | null>(() => {
    const sessions = (bootSnapshot()?.sessionHistory ?? []).filter(
      (e) => typeof (e as { minutes?: unknown }).minutes === "number"
    ) as { minutes: number }[];
    if (!sessions.length) return null;
    return Math.round(sessions.reduce((sum, e) => sum + e.minutes, 0) / sessions.length);
  });
  const dailyTarget = 2; // Hours

  // Task 1: Bridge Quick Capture from chrome.storage.local
  useEffect(() => {
    if (typeof (window as any).chrome !== 'undefined' && (window as any).chrome.storage) {
      const listener = (changes: any, namespace: string) => {
        if (namespace === 'local' && changes.lockin_intentions) {
          setIntentions(changes.lockin_intentions.newValue || []);
        }
      };
      (window as any).chrome.storage.onChanged.addListener(listener);
      return () => {
        (window as any).chrome.storage.onChanged.removeListener(listener);
      };
    }
  }, [setIntentions]);

  // Fetch History from Firebase
  useEffect(() => {
    const historyRef = ref(db, `users/${userId}/history`);
    const unsubscribe = onValue(historyRef, (snapshot) => {
      const data = snapshot.val();
      if (data) setHistory(data);
    });
    return () => unsubscribe();
  }, [userId]);

  // The baseline answer, live — so the comparison appears the moment it is given.
  useEffect(() => {
    if (!userId) return;
    const unsub = onValue(
      ref(db, `users/${userId}/config/baselineHoursLost`),
      (snap) => setBaselineHours(typeof snap.val() === "number" ? snap.val() : null),
      () => { /* offline: whatever the snapshot had stands */ }
    );
    return () => unsub();
  }, [userId]);

  // Fetch Session History for AVG SESSION stat
  useEffect(() => {
    if (!userId) return;
    const sessRef = ref(db, `users/${userId}/sessionHistory`);
    const unsub = onValue(sessRef, (snapshot) => {
      const d = snapshot.val();
      if (!d) { setAvgSessionMins(null); setSessions([]); return; }
      const entries = Object.values(d) as any[];
      setSessions(entries);
      const withMins = entries.filter((e: any) => typeof e.minutes === 'number');
      if (withMins.length === 0) { setAvgSessionMins(null); return; }
      const avg = Math.round(
        withMins.reduce((s: number, e: any) => s + e.minutes, 0) / withMins.length
      );
      setAvgSessionMins(avg);
    });
    return () => unsub();
  }, [userId]);

  useEffect(() => {
    const id = window.setInterval(() => setNowTick(Date.now()), 60_000);
    return () => window.clearInterval(id);
  }, []);

  /** 45, 60 and 90 are held to start; 25 and Micro are not. */
  const requiresHold = selectedMinutes >= 45;

  const endsAt = useMemo(() => {
    const end = new Date(nowTick + selectedMinutes * 60_000);
    return end.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
  }, [nowTick, selectedMinutes]);

  const formatTime = (seconds: number) => {
    const m = Math.floor(seconds / 60);
    const s = seconds % 60;
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  };

  const formatLoggedTime = (mins: number) => {
    if (mins === 0) return "0 MINS";
    if (mins < 60) return `${mins} MINS`;
    const h = Math.floor(mins / 60);
    const m = mins % 60;
    if (m === 0) return h === 1 ? "1 HR" : `${h} HRS`;
    return `${h} HR ${m} MINS`;
  };

  const startWithObjective = (minutes: number) => {
    onStartSession(minutes, objective || "Untitled Session");
  };

  const addIntention = () => {
    if (!newIntention.trim()) return;
    setIntentions([...intentions, { id: crypto.randomUUID(), text: newIntention.trim(), completed: false }]);
    setNewIntention("");
  };

  const toggleIntention = (id: string) => {
    setIntentions(intentions.map(i => i.id === id ? { ...i, completed: !i.completed } : i));
  };

  const deleteIntention = (id: string) => {
    setIntentions(intentions.filter(i => i.id !== id));
  };

  const heatmapData = useMemo(() => {
    return Array.from({ length: 30 }, (_, i) => {
      const date = new Date();
      date.setDate(date.getDate() - (29 - i));
      const dateStr = date.toLocaleDateString('en-CA');
      
      const loggedMins = history[dateStr] || 0;
      const loggedHrs = loggedMins / 60;
      
      let state = 'empty';
      if (loggedHrs >= dailyTarget) state = 'met';
      else if (loggedHrs > 0) state = 'partial';
      
      return { 
        date: dateStr, 
        logged: Number(loggedHrs.toFixed(1)), 
        mins: loggedMins,
        state,
        dayIndex: i + 1 
      };
    });
  }, [history, dailyTarget]);

  /**
   * This week's evidence, from history/ and sessionHistory/ only — nothing new
   * is written to produce it. "Per day" divides by the days actually used, not
   * by seven, so a three-day week is not reported as if the other four were
   * failures.
   */
  const week = useMemo(() => {
    const days: string[] = [];
    for (let i = 6; i >= 0; i--) {
      const d = new Date();
      d.setDate(d.getDate() - i);
      days.push(d.toLocaleDateString("en-CA"));
    }
    const minutes = days.reduce((sum, d) => sum + (history[d] || 0), 0);
    const activeDays = days.filter((d) => (history[d] || 0) > 0).length;
    const since = Date.now() - 7 * 86_400_000;
    const count = sessions.filter(
      (e) => typeof e?.minutes === "number" && (typeof e?.timestamp !== "number" || e.timestamp >= since)
    ).length;
    const perDay = activeDays > 0 ? minutes / 60 / activeDays : 0;
    return { minutes, activeDays, sessions: count, perDay: perDay.toFixed(1) };
  }, [history, sessions]);

  /** The last seven days, oldest first, for the Bento streak tile's chart. */
  const weekBars = useMemo(() => {
    const INITIALS = ["S", "M", "T", "W", "T", "F", "S"];
    const days = Array.from({ length: 7 }, (_, i) => {
      const d = new Date();
      d.setDate(d.getDate() - (6 - i));
      const key = d.toLocaleDateString("en-CA");
      return { key, mins: history[key] || 0, label: INITIALS[d.getDay()], today: i === 6 };
    });
    const peak = Math.max(60, ...days.map((d) => d.mins));
    return days.map((d) => ({ ...d, pct: Math.round((d.mins / peak) * 100) }));
  }, [history]);

  // Calculate current streak (consecutive days where history[date] > 0)
  const { currentStreak, bestStreak } = useMemo(() => {
    let streak = 0;
    const today = new Date().toLocaleDateString('en-CA');
    let checkDate = new Date();
    if ((history[today] || 0) === 0) {
      checkDate.setDate(checkDate.getDate() - 1);
    }
    while (true) {
      const dStr = checkDate.toLocaleDateString('en-CA');
      if ((history[dStr] || 0) > 0) {
        streak++;
        checkDate.setDate(checkDate.getDate() - 1);
      } else {
        break;
      }
    }

    // Personal best: find longest run of consecutive days > 0
    const sortedDates = Object.keys(history).sort();
    let best = streak;
    let run = 0;
    for (let i = 0; i < sortedDates.length; i++) {
      if ((history[sortedDates[i]] || 0) > 0) {
        run++;
        if (run > best) best = run;
      } else {
        run = 0;
      }
    }

    return { currentStreak: streak, bestStreak: best };
  }, [history]);

  // Best day of week from last 7 days
  const bestDayOfWeek = useMemo(() => {
    const DOW = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];
    const dayTotals: number[] = [0, 0, 0, 0, 0, 0, 0];
    for (let i = 0; i < 7; i++) {
      const d = new Date();
      d.setDate(d.getDate() - i);
      const dateStr = d.toLocaleDateString('en-CA');
      const mins = history[dateStr] || 0;
      dayTotals[d.getDay()] += mins;
    }
    const maxMins = Math.max(...dayTotals);
    if (maxMins === 0) return null;
    return DOW[dayTotals.indexOf(maxMins)];
  }, [history]);

  const missionCard = (
    <>
      {/* STRATEGIC OBJECTIVE */}
            <section className={`${bento ? "bg-surface-tint" : "bg-surface"} border-1 border-ink rounded-2xl p-8 shadow-[shadow:var(--shadow-2)] relative isolate`}>
              <Sticker slot="mission" />
              <div className="flex items-center gap-3 mb-6">
                <Target size={18} className="text-ink" />
                <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("mission.label")}</h2>
              </div>
              <input
                type="text"
                value={objective}
                onChange={(e) => setObjective(e.target.value)}
                disabled={isActive}
                placeholder={t("mission.placeholder") ?? ""}
                className="w-full bg-transparent border-b border-ink/10 py-3 font-bold text-ink outline-none focus:border-ink transition-all disabled:opacity-50"
              style={{ fontSize: "var(--mission-size)" }}
              />
            </section>
    </>
  );

  const tasksCard = (
    <>
      {/* INTENTIONS / TO-DO LIST */}
            <section className="bg-surface border-1 border-ink rounded-2xl p-8 shadow-[shadow:var(--shadow-2)] relative isolate flex flex-col">
              <Sticker slot="todo" />
              <div className="flex items-center justify-between mb-8">
                <div className="flex items-center gap-3">
                  <CheckCircle size={18} className="text-ink" />
                  <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("todo.label")}</h2>
                </div>
                <span className="text-[10px] font-bold text-ink/20 label-sm">
                  {t("todo.count", { done: String(intentions.filter(i => i.completed).length), total: String(intentions.length) })}
                </span>
              </div>
  
              {/* Input row — stays fixed above the scroll zone */}
              <div className="flex gap-3 mb-6">
                <input
                  type="text"
                  value={newIntention}
                  onChange={(e) => setNewIntention(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && addIntention()}
                  placeholder={t("todo.placeholder") ?? ""}
                  className="flex-1 bg-surface border-1 border-ink shadow-[shadow:var(--shadow-1)] rounded-lg px-5 py-3 text-sm font-bold text-ink placeholder-ink/40 outline-none focus:translate-y-[2px] focus:shadow-none transition-all"
                />
                <button
                  onClick={addIntention}
                  className="bg-ink text-surface-inverse px-5 rounded-lg text-xs font-black label-action-plain active:translate-y-[2px] transition-all border-1 border-ink shadow-[shadow:var(--shadow-2)] active:shadow-none"
                >
                  {t("todo.add")}
                </button>
              </div>
  
              {/* FIX 1: Scrollable intentions list */}
              <div
                className="intentions-scroll flex flex-col space-y-3"
                style={{ maxHeight: '280px', overflowY: 'auto', scrollbarWidth: 'thin' }}
              >
                {intentions.map((item) => (
                  <div 
                    key={item.id}
                    className={`flex items-center justify-between p-4 rounded-xl border-1 border-ink transition-all group ${
                      item.completed ? "bg-ground opacity-70 shadow-none translate-y-[2px]" : "bg-surface shadow-[shadow:var(--shadow-2)]"
                    }`}
                  >
                    <button 
                      onClick={() => toggleIntention(item.id)}
                      className="flex items-center gap-4 flex-1 text-left min-w-0"
                    >
                      {item.completed ? (
                        <CheckCircle size={22} className="text-ink fill-highlight" strokeWidth={2.5} />
                      ) : (
                        <Circle size={22} className="text-ink" strokeWidth={3} />
                      )}
                      <span className={`text-sm font-bold tracking-tight min-w-0 [overflow-wrap:anywhere] ${item.completed ? "line-through" : "text-slate-ink"}`}>
                        {item.text}
                      </span>
                    </button>
                    <button 
                      onClick={() => deleteIntention(item.id)}
                      className="text-ink/0 group-hover:text-ink/20 hover:text-amber-deep transition-all p-1"
                    >
                      <Trash2 size={16} />
                    </button>
                  </div>
                ))}
                {intentions.length === 0 && (
                  <div className="flex flex-col items-center justify-center py-20 opacity-10">
                    <CheckCircle size={48} strokeWidth={1} />
                    <p className="text-[10px] font-black label-plain tracking-[0.3em] mt-4">{t("todo.empty")}</p>
                  </div>
                )}
              </div>
            </section>
    </>
  );

  const sessionCard = (
    <>
      {/* TIMER UNIT */}
            <section className={`${bento ? "bg-surface-dark card-inverse" : "bg-surface"} border-1 border-ink rounded-3xl px-8 py-8 shadow-[shadow:var(--shadow-3)] flex flex-col items-center justify-center text-center relative isolate`}>
              <Sticker slot="session" />
              {/* One mark across idle and running, so starting a session
                  snaps it to locked instead of remounting it. */}
              <LockMark
                state={isActive ? "locked" : "idle"}
                tone={bento ? "cream" : "ink"}
                size={44}
                className="mb-6"
                title={isActive ? "Locked in" : "Not locked in"}
              />
              {isActive ? (
                <div className="animate-in zoom-in-95 duration-500 w-full flex flex-col items-center">
                  <p className="text-[10px] font-black label-plain tracking-[0.5em] text-ink mb-6 animate-pulse">{t("session.running")}</p>
                  
                  <h1 className="text-[6rem] font-black text-ink tracking-tighter tabular-nums mb-2 leading-none drop-shadow-[4px_4px_0px_var(--highlight)]">
                    {formatTime(timeLeft)}
                  </h1>
                  
                  <p className={`text-[10px] font-black label-sm text-ink/60 ${following ? "mb-2" : "mb-10"} text-center w-full truncate px-4`}>
                    {t("session.target", { task: taskLabel || (t("session.untitledTarget") ?? "") })}
                  </p>
                  {following && (
                    <p className="text-[10px] font-bold text-ink-muted mb-8 text-center leading-snug" role="status">
                      {cappedAt === null
                        ? t("sync.following")
                        : t("sync.lockCapped", { time: clockTime(cappedAt), end: clockTime(remoteSession!.endTime) })}
                    </p>
                  )}
  
                  {/* The way out of a running session is the fuse, not a
                      button that undoes the commitment the operator made. The
                      instant abort survives only for the case where we cannot
                      see the enforcer at all — see EnforcerDisarmPanel, which
                      applies the same fail-open rule. */}
                  <BailOut userId={userId} className="w-full" />

                  {enforcerUnknown && (
                    <button
                      onClick={onEndSession}
                      className="mt-4 w-full bg-highlight text-ink py-5 rounded-full font-black label-action-sm text-sm border-1 border-ink shadow-[shadow:var(--shadow-2)] hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all active:translate-y-[4px] active:shadow-none"
                    >
                      Emergency Abort
                    </button>
                  )}
                </div>
              ) : (
                <div className="w-full flex flex-col items-center">
                  {idleLine && (
                    <p className="text-[11px] font-bold text-ink-muted text-center leading-snug mb-6" role="status">
                      {t(idleLine.key, { time: clockTime(idleLine.endServer) })}
                    </p>
                  )}
                  <p className="text-[10px] font-black label-plain tracking-[0.4em] text-ink/30 mb-8">{t("session.label")}</p>
                  {t("session.sub", { apps: String(stats.apps), sites: String(stats.sites) }) && (
                    <p className="text-[11px] font-bold text-ink-muted -mt-6 mb-8">
                      {t("session.sub", { apps: String(stats.apps), sites: String(stats.sites) })}
                    </p>
                  )}
                  
                  <div className="grid grid-cols-2 gap-4 w-full mb-8">
                    {(devMode ? [...presets, MICRO_PRESET] : presets).map((p) => (
                      <button
                        key={p.minutes}
                        aria-pressed={selectedMinutes === p.minutes}
                        onClick={() => setSelectedMinutes(p.minutes)}
                        className={`flex flex-col items-center p-6 border-1 border-ink shadow-[shadow:var(--shadow-1)] rounded-xl hover:-translate-y-1 hover:shadow-[shadow:var(--shadow-2)] transition-all group active:translate-y-[2px] active:shadow-none${p === MICRO_PRESET ? " col-span-2" : ""} ${
                          selectedMinutes === p.minutes ? "bg-accent text-accent-ink" : "bg-surface"
                        }`}
                      >
                        <span className={`text-2xl font-black leading-none mb-1 ${selectedMinutes === p.minutes ? "text-accent-ink" : "text-ink"}`}>{p.minutes}</span>
                        <span className={`text-[8px] font-black label-sm ${selectedMinutes === p.minutes ? "text-accent-ink/80" : "text-ink/40 group-hover:text-ink"}`}>{t(`preset.${p.minutes}` as never)}</span>
                      </button>
                    ))}
                  </div>
  
                  {/* Anything from 45 minutes up has to be held, because it
                      is long enough that starting it by accident matters and
                      there is no cheap way out once it runs. 25 and the
                      2-minute Micro stay a single click. */}
                  {requiresHold ? (
                    <HoldButton
                      onComplete={() => startWithObjective(selectedMinutes)}
                      ariaLabel={t("hold.instruction") ?? "Hold to start"}
                      className="w-full bg-ink text-surface-inverse py-6 rounded-full font-black label-action-sm text-sm border-1 border-ink shadow-[shadow:var(--shadow-2)] transition-all"
                      fillClassName="bg-surface-inverse/25"
                    >
                      {t("hold.instruction")}
                    </HoldButton>
                  ) : (
                    <button
                      onClick={() => startWithObjective(selectedMinutes)}
                      className="w-full bg-ink text-surface-inverse py-6 rounded-full font-black label-action-sm text-sm border-1 border-ink shadow-[shadow:var(--shadow-2)] hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all active:translate-y-[4px] active:shadow-none"
                    >
                      {t("session.start")}
                    </button>
                  )}

                  {requiresHold && (
                    <p className="mt-3 text-[10px] font-bold text-ink-muted text-center leading-snug max-w-[280px]">
                      {t("hold.warning")}
                    </p>
                  )}
  
                  {/* Present in every theme; Bento just draws it much larger. */}
                  <p className={`mt-4 font-bold text-ink-muted tabular-nums ${bento ? "text-[40px] leading-none" : "text-[11px]"}`}>
                    {t("session.endsAt", { time: endsAt })}
                  </p>
  
                  {/* Advisory, not a gate — starting offline is allowed, and the
                      enforcer falls back to its last persisted target list. */}
                  {!blocklistHydrated && (
                    <p className="mt-4 text-[9px] font-black label-plain tracking-wider text-ink/40 text-center leading-relaxed">
                      Blocklist syncing — starting now will use your last saved list
                    </p>
                  )}
                </div>
              )}
            </section>
    </>
  );

  const streakCard = (
    <>
      {/* FIX 2: STREAK CARD — no emoji, three stat pills */}
            <section className={`${bento ? "bg-accent card-accent" : "bg-surface"} border-1 border-ink rounded-2xl p-8 shadow-[shadow:var(--shadow-2)] relative isolate`}>
              <Sticker slot="streak" />
              <div className="flex items-center gap-3 mb-6">
                <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">{t("streak.label")}</h2>
              </div>
              <div className="flex flex-col items-center text-center gap-2">
                <span className="text-[3rem] font-black text-ink leading-none tabular-nums">
                  {currentStreak === 0 ? "0" : currentStreak}
                </span>
                <span className="text-[10px] font-black label-plain tracking-[0.3em] text-ink/30">
                  {currentStreak === 0 ? t("streak.empty") : t("streak.unit")}
                </span>
                {/* FIX 2D: Three pills in one row */}
                <div className="mt-4 flex flex-row gap-2 flex-wrap justify-center">
                  <div className="px-3 py-1.5 bg-ground border border-ink/10 rounded-lg">
                    <span className="text-[9px] font-black label-sm text-ink/40">{t("streak.avg")}: </span>
                    <span className="text-[9px] font-black text-ink/60 label-sm">
                      {avgSessionMins !== null ? `${avgSessionMins} ${t("streak.minUnit")}` : `-- ${t("streak.minUnit")}`}
                    </span>
                  </div>
                  <div className="px-3 py-1.5 bg-ground border border-ink/10 rounded-lg">
                    <span className="text-[9px] font-black label-sm text-ink/40">{t("streak.best")}: </span>
                    <span className="text-[9px] font-black text-ink/60 label-sm">
                      {bestDayOfWeek ?? '--'}
                    </span>
                  </div>
                  <div className="px-3 py-1.5 bg-ground border border-ink/10 rounded-lg">
                    <span className="text-[9px] font-black label-sm text-ink/40">{t("streak.bestEver")}: </span>
                    <span className="text-[9px] font-black text-ink/60 label-sm">{bestStreak} {t("streak.daysUnit")}</span>
                  </div>
                </div>
  
                {/* Seven-day bars. Bento only: the other themes already show the
                    same data, at thirty days, in the history card below. */}
                {bento && (
                  <div className="mt-8 w-full flex items-end justify-between gap-2" style={{ height: 96 }}>
                    {weekBars.map((d) => (
                      <div key={d.key} className="flex-1 flex flex-col items-center justify-end h-full gap-2">
                        <span
                          className="w-full rounded-sm"
                          style={{
                            height: `${Math.max(d.pct, 3)}%`,
                            background: d.today ? "var(--chart-bar-today)" : "var(--chart-bar)",
                          }}
                          title={`${d.mins} min`}
                        />
                        <span className="text-[9px] font-black" style={{ color: "var(--chart-label)" }}>
                          {d.label}
                        </span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </section>
    </>
  );

  const historyCard = (
    <>
      {/* OPERATOR HEATMAP (BOTTOM FULL WIDTH) */}
        <section className="bg-surface border-1 border-ink rounded-2xl p-8 shadow-[shadow:var(--shadow-2)] shrink-0 w-full mb-8 relative isolate">
          <Sticker slot="history" />
          {/* ── This week ───────────────────────────────────────────────
              The one place the app says what the operator actually got back. */}
          <div className="mb-8 pb-6 border-b border-ink/10 flex flex-col gap-2">
            <p className="text-sm font-bold text-ink leading-snug">
              {t("week.summary", {
                minutes: String(week.minutes),
                sessions: String(week.sessions),
                days: String(week.activeDays),
              })}
            </p>
            {baselineHours !== null && (
              <p className="text-[11px] font-bold text-ink-muted leading-snug">
                {t("week.vsBaseline", { baseline: String(baselineHours), perDay: week.perDay })}
              </p>
            )}
          </div>

          <div className="flex justify-between items-center mb-8">
            <h2 className="text-xl font-bold text-ink tracking-tight">{t("history.title")}</h2>
            
            <div className="flex items-center gap-6">
              <div className="bg-highlight border-1 border-ink px-4 py-2 rounded-full shadow-[shadow:var(--shadow-1)]">
                <span className="font-black text-ink label-sm text-xs">Current Streak: {currentStreak} Days</span>
              </div>
            </div>
          </div>
          
          <div className="grid grid-cols-10 gap-3">
            {heatmapData.map((day, idx) => (
              <button 
                key={idx} 
                onClick={() => setSelectedDay(day)}
                className={`aspect-square rounded-md cursor-pointer hover:-translate-y-1 transition-transform ${
                  day.state === 'met' 
                    ? 'bg-highlight border-1 border-ink shadow-[shadow:var(--shadow-1)]' 
                    : day.state === 'partial'
                      ? 'bg-track border border-ink/20'
                      : 'bg-ground border border-ink/20'
                }`}
              />
            ))}
          </div>
  
        </section>
    </>
  );

  return (
    <div className="flex flex-col h-full overflow-y-auto pt-8 -mt-8 pb-40 gap-8 animate-in fade-in slide-in-from-bottom-4 duration-700 pr-2">
      {/* FIX 1: webkit scrollbar styles for intentions list */}
      <style>{`
        .intentions-scroll::-webkit-scrollbar { width: 4px; }
        .intentions-scroll::-webkit-scrollbar-track { background: transparent; }
        .intentions-scroll::-webkit-scrollbar-thumb { background: var(--ink-2); border-radius: 2px; }
      `}</style>

      {bento ? (
        /* Bento: one twelve-column grid. The session and streak tiles are two
           rows tall, so the tasks card sits under the mission card. */
        <div className="grid grid-cols-12 gap-6 w-full shrink-0">
          <div className="col-span-12 min-[1100px]:col-span-5 flex [&>section]:w-full [&>section]:h-full">{missionCard}</div>
          <div className="col-span-12 min-[1100px]:col-span-4 min-[1100px]:row-span-2 flex [&>section]:w-full [&>section]:h-full">{sessionCard}</div>
          <div className="col-span-12 min-[1100px]:col-span-3 min-[1100px]:row-span-2 flex [&>section]:w-full [&>section]:h-full">{streakCard}</div>
          <div className="col-span-12 min-[1100px]:col-span-5 flex [&>section]:w-full [&>section]:h-full">{tasksCard}</div>
          <div className="col-span-12 flex [&>section]:w-full [&>section]:h-full" style={{ minHeight: 200 }}>{historyCard}</div>
        </div>
      ) : (
        <>
          <div className="flex flex-col min-[1100px]:flex-row gap-8 shrink-0 w-full">
            {/* LEFT COLUMN: MISSION & INTENTIONS */}
            <div className="flex-1 flex flex-col gap-8 min-w-0">
              {missionCard}
              {tasksCard}
            </div>

            {/* RIGHT COLUMN: TIMER & ENFORCEMENT */}
            <div className="w-full min-[1100px]:w-[400px] flex flex-col gap-8 shrink-0">
              {sessionCard}
              {streakCard}
            </div>
          </div>
          {historyCard}
        </>
      )}

      {/* TELEMETRY DETAIL MODAL */}
      {selectedDay && (
        <div className="fixed inset-0 z-[100] bg-shadow-ink/40 flex items-center justify-center backdrop-blur-sm">
          <div className="bg-ground border-1 border-ink shadow-[shadow:var(--shadow-2)] p-8 max-w-md w-full rounded-xl flex flex-col animate-in zoom-in-95 duration-200">
            <h2 className="text-2xl font-black text-ink mb-6">{selectedDay.date} // Telemetry Data</h2>
            
            <div className="flex flex-col gap-2 mb-8">
              <span className="text-sm font-bold text-ink/60 label-sm">{t("history.total")}</span>
              <span className="text-5xl font-black text-ink leading-none mb-2 tabular-nums">
                {formatLoggedTime(selectedDay.mins)} <span className="text-lg opacity-50">/ {dailyTarget} HRS</span>
              </span>
              
              <div className="mt-2 text-left">
                {selectedDay.mins >= (dailyTarget * 60) ? (
                  <span className="inline-block bg-highlight text-ink border-1 border-ink px-4 py-1.5 rounded-full font-black text-xs label-sm">
                    Status: Secured
                  </span>
                ) : selectedDay.mins > 0 ? (
                  <span className="inline-block bg-track text-ink border-1 border-ink/50 px-4 py-1.5 rounded-full font-black text-xs label-sm">
                    Status: On Track
                  </span>
                ) : (
                  <span className="inline-block bg-surface text-ink/50 border-1 border-ink/20 px-4 py-1.5 rounded-full font-black text-xs label-sm">
                    Status: MIA
                  </span>
                )}
              </div>
            </div>

            <button 
              onClick={() => setSelectedDay(null)}
              className="w-full bg-surface border-1 border-ink text-ink py-4 rounded-lg font-black label-action-plain text-sm shadow-[shadow:var(--shadow-2)] active:translate-y-[4px] active:shadow-none hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all"
            >
              Close
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
