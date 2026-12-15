import { useState, useEffect, useMemo, useRef } from "react";
import { Sticker } from "../theme/stickers";
import { db } from "@lock-in/firebase";
import { ref, onValue, get } from "firebase/database";
import { useFriends, FriendAddError } from "../hooks/useFriends";
import { useCopy } from "../theme/copy";
import { reportWriteFailure } from "../writeFailures";
import { PACK_TEXT, inviteText } from "../hooks/b2";
import { toLocalTime } from "../hooks/sync";
import { listenAgain } from "../hooks/listenAgain";
import { useAccountLog } from "../hooks/useAccountLog";
import { shareWeek, useSharing } from "../hooks/usePackSync";
import {
  PACK_COPY,
  friendKeys,
  lockedSince,
  packBoard,
  packMinutes,
  packTime,
  presenceStatus,
  sharedMinutes,
  weekKey,
} from "../hooks/pack";
import { isConnected, serverNow, serverOffset } from "../serverTime";

interface FriendStatus {
  id: string;
  name: string;
  /** "waiting": you added them, they have not added you, so their status is theirs to share (B2). */
  status: "online" | "offline" | "locked-in" | "waiting";
  /** When their session started, while they're locked in (server time). */
  since: number | null;
  /** Their minutes this week; null when they don't share them. */
  minutes: number | null;
}

/** A friend as the database says: three nodes, none of them trusted to be there. */
interface Person {
  id: string;
  name: string;
  presence: unknown;
  pack: unknown;
  waiting: boolean;
}

/** onValue on a friend's node, taken up again after a refusal (listenAgain.ts). */
const listenFriend = (path: string, onNode: (v: unknown) => void, onRefused: () => void) =>
  listenAgain(
    (node, refused) => onValue(ref(db, path), (s) => node(s.val()), refused),
    onNode,
    onRefused,
    () => document.hidden
  );

interface ThePackProps {
  userId: string;
  /** Harness only: a Pack to show instead of Firebase's. */
  fixture?: { history: unknown; schedules: unknown; sharing: boolean; people: Person[]; removing?: { id: string; name: string } };
}

export function ThePack({ userId, fixture }: ThePackProps) {
  const [people, setPeople] = useState<Person[]>(() => fixture?.people ?? []);
  const log = useAccountLog(userId, fixture);
  const shared = useSharing(userId);
  const sharing = fixture ? fixture.sharing : shared;
  const [copied, setCopied] = useState(false);
  const [inviteUsername, setInviteUsername] = useState("");
  const inviteInputRef = useRef<HTMLInputElement | null>(null);
  const [visibleFriends, setVisibleFriends] = useState(10);
  const [visibleBoard, setVisibleBoard] = useState(10);
  const [isAdding, setIsAdding] = useState(false);
  const [addSuccess, setAddSuccess] = useState(false);

  const { addFriend, addBack, dismissRequest, removeFriend } = useFriends(userId);
  const t = useCopy();
  // People who added you and wait for you to add back: { uid, name }.
  const [requests, setRequests] = useState<{ id: string; name: string }[]>([]);
  const [friendIds, setFriendIds] = useState<Set<string>>(new Set());
  const [myHandle, setMyHandle] = useState<string | null>(null);
  /** Per friend: ask for their nodes again now, if they were refused. */
  const askAgain = useRef(new Map<string, () => void>());

  useEffect(() => {
    get(ref(db, `users/${userId}/config/username`))
      .then((s) => setMyHandle(typeof s.val() === "string" ? s.val() : null))
      .catch(() => setMyHandle(null));
  }, [userId]);

  // Friend requests to you (1.3.1 B2). The rules before 1.3.1 refuse this
  // read: then there are simply none to show.
  useEffect(() => {
    const names: Record<string, string | undefined> = {};
    const offNames = new Map<string, () => void>();
    let ids: string[] = [];
    const publish = () => setRequests(ids.map((id) => ({ id, name: names[id] || id })));
    const off = onValue(
      ref(db, `friendRequests/${userId}`),
      (snap) => {
        ids = Object.keys((snap.val() ?? {}) as Record<string, unknown>);
        // From someone you added: they've just added you back.
        for (const id of ids) askAgain.current.get(id)?.();
        for (const [id, offName] of offNames) {
          if (!ids.includes(id)) {
            offName();
            offNames.delete(id);
          }
        }
        for (const id of ids) {
          if (offNames.has(id)) continue;
          offNames.set(
            id,
            onValue(
              ref(db, `users/${id}/public`),
              (p) => {
                names[id] = p.val()?.userName;
                publish();
              },
              () => {}
            )
          );
        }
        publish();
      },
      () => setRequests([])
    );
    return () => {
      off();
      for (const offName of offNames.values()) offName();
    };
  }, [userId]);

  useEffect(() => {
    if (fixture) return;
    const friendsRef = ref(db, `users/${userId}/friends`);

    // One presence listener and one public-name listener per friend, kept in a
    // map and torn down when that friend leaves the list or the screen
    // unmounts. They used to be nested — a new public listener created on
    // every presence change — and never unsubscribed, so listeners piled up
    // for as long as the app ran.
    const perFriend = new Map<string, () => void>();
    const presence: Record<string, unknown> = {};
    const packs: Record<string, unknown> = {};
    const names: Record<string, string | undefined> = {};
    // Presence refused: they haven't added you back (B2).
    const waiting: Record<string, boolean> = {};

    const publish = () =>
      setPeople(
        Array.from(perFriend.keys()).map((id) => ({
          id,
          name: names[id] || "",
          presence: presence[id],
          pack: packs[id],
          waiting: waiting[id] === true,
        }))
      );

    const unsubscribe = onValue(friendsRef, (snapshot) => {
      const ids = new Set(Object.keys(friendKeys(snapshot.val())));
      setFriendIds(ids);

      for (const [id, off] of perFriend) {
        if (!ids.has(id)) {
          off();
          perFriend.delete(id);
        }
      }

      for (const id of ids) {
        if (perFriend.has(id)) continue;
        // Friends read public, presence and pack, and nothing else of each
        // other's. config is owner-only: it carries their email.
        const theirs = [
          listenFriend(
            `users/${id}/presence`,
            (v) => {
              waiting[id] = false;
              presence[id] = v;
              publish();
            },
            () => {
              if (waiting[id]) return; // refused again: nothing new
              // Refused: only people they've added see their status.
              waiting[id] = true;
              presence[id] = null;
              publish();
            }
          ),
          listenFriend(
            `users/${id}/pack`,
            (v) => {
              packs[id] = v;
              publish();
            },
            () => {
              if (packs[id] === null) return;
              packs[id] = null;
              publish();
            }
          ),
        ];
        const offName = onValue(ref(db, `users/${id}/public`), (s) => {
          names[id] = s.val()?.userName;
          publish();
        });
        askAgain.current.set(id, () => theirs.forEach((l) => l.again()));
        perFriend.set(id, () => {
          theirs.forEach((l) => l.stop());
          offName();
          askAgain.current.delete(id);
          delete presence[id];
          delete packs[id];
          delete names[id];
          delete waiting[id];
        });
      }

      publish();
    });

    return () => {
      unsubscribe();
      for (const off of perFriend.values()) off();
      perFriend.clear();
    };
  }, [userId]);

  const handleAddFriend = async () => {
    if (!inviteUsername.trim() || isAdding) return;
    setIsAdding(true);
    try {
      await addFriend(inviteUsername);
      setAddSuccess(true);
      setInviteUsername("");
      // Adding one friend is usually adding three, and the input is disabled
      // while the write is in flight, which drops focus. Put it back.
      inviteInputRef.current?.focus();
      setTimeout(() => setAddSuccess(false), 2000);
    } catch (err) {
      if (err instanceof FriendAddError) {
        // "Already in your Pack" is a no-op, not a failure.
        reportWriteFailure(err.message, undefined, err.code === "already" ? "info" : "error");
      } else {
        const code = (err as { code?: string; message?: string })?.code;
        reportWriteFailure(
          `Couldn't add that operator${code ? ` (${code})` : ""}. Check your connection and try again.`,
          err
        );
      }
    } finally {
      setIsAdding(false);
    }
  };

  const handleCopy = () => {
    // A handle to add, never a uid (B2).
    navigator.clipboard.writeText(inviteText(myHandle));
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  const handleShowMoreFriends = () => setVisibleFriends(prev => prev + 10);

  // Every device of each friend's as one status, by the server's clock (pack.ts).
  const friends = useMemo<FriendStatus[]>(
    () =>
      people.map((p) => ({
        id: p.id,
        name: p.name || (t("pack.unknown") ?? ""),
        status: p.waiting ? "waiting" : presenceStatus(p.presence, Math.max(log.now, serverNow())),
        since: lockedSince(p.presence, Math.max(log.now, serverNow())),
        minutes: sharedMinutes(p.pack, weekKey(log.now)),
      })),
    [people, log.now, t]
  );
  const { activeFriends, onlineFriends, offlineFriends, waitingFriends } = useMemo(() => {
    const of = (s: FriendStatus["status"]) =>
      friends.filter((f) => f.status === s).sort((a, b) => a.name.localeCompare(b.name));
    return {
      // The newest session first.
      activeFriends: of("locked-in").sort((a, b) => (b.since ?? 0) - (a.since ?? 0)),
      onlineFriends: of("online"),
      offlineFriends: of("offline"),
      waitingFriends: of("waiting"),
    };
  }, [friends]);
  const shownOffline = Math.max(0, visibleFriends - activeFriends.length - onlineFriends.length);

  const board = useMemo(() => packBoard(packMinutes(log.entries, log.now), friends), [log, friends]);
  const clock = (ms: number) =>
    new Date(toLocalTime(ms, serverOffset())).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });

  const [switching, setSwitching] = useState(false);
  const toggleShare = async () => {
    if (sharing === null || switching) return;
    // Never queued: a switched-off board must be off the server, not waiting in memory.
    if (!isConnected()) {
      reportWriteFailure(PACK_COPY.offline, undefined, "info");
      return;
    }
    setSwitching(true);
    try {
      await shareWeek(userId, log, !sharing);
    } catch (err) {
      reportWriteFailure("Couldn't change that. Check your connection and try again.", err);
    } finally {
      setSwitching(false);
    }
  };

  const [removing, setRemoving] = useState<{ id: string; name: string } | null>(() => fixture?.removing ?? null);
  const [removeBusy, setRemoveBusy] = useState(false);
  const confirmRemove = async () => {
    if (!removing || removeBusy) return;
    if (!isConnected()) {
      reportWriteFailure(PACK_COPY.offline, undefined, "info");
      return;
    }
    setRemoveBusy(true);
    try {
      await removeFriend(removing.id);
      setRemoving(null);
    } catch (err) {
      reportWriteFailure("Couldn't remove them. Check your connection and try again.", err);
    } finally {
      setRemoveBusy(false);
    }
  };
  const removeButton = (f: FriendStatus) => (
    <button
      onClick={() => setRemoving({ id: f.id, name: f.name })}
      aria-label={`${PACK_COPY.remove} ${f.name}`}
      className="text-[11px] font-bold text-ink-muted underline underline-offset-2 hover:text-danger"
    >
      {PACK_COPY.remove}
    </button>
  );

  // A request from someone already in your Pack has nothing left to ask.
  const openRequests = useMemo(() => requests.filter((r) => !friendIds.has(r.id)), [requests, friendIds]);
  useEffect(() => {
    for (const r of requests) if (friendIds.has(r.id)) void dismissRequest(r.id).catch(() => {});
  }, [requests, friendIds]);

  const handleRequest = async (id: string, accept: boolean) => {
    try {
      if (accept) await addBack(id);
      else await dismissRequest(id);
    } catch (err) {
      if (err instanceof FriendAddError) reportWriteFailure(err.message, undefined, "error");
      else reportWriteFailure("Couldn't answer that request. Check your connection and try again.", err);
    }
  };

  return (
    <div className="h-full overflow-y-auto pt-8 -mt-8 pb-40 animate-in fade-in slide-in-from-bottom-4 duration-700">
      
      {/* TOP RECRUITMENT BAR */}
      <div className="flex flex-row justify-between items-center gap-6 p-4 border-b-1 border-ink mb-8">
        <div className="relative isolate flex items-center gap-4">
            <Sticker slot="pack.add" />
          <h2 className="text-lg font-bold text-ink">{t("pack.add")}</h2>
          <div className="flex gap-2">
            <input
              ref={inviteInputRef}
              type="text"
              value={inviteUsername}
              onChange={(e) => setInviteUsername(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && handleAddFriend()}
              placeholder={t("pack.placeholder") ?? ""}
              disabled={isAdding}
              className={`w-48 bg-surface border-1 border-ink rounded-lg px-4 py-2 text-sm font-bold text-ink placeholder-ink/40 outline-none focus:translate-y-[2px] transition-all shadow-[shadow:var(--shadow-1)] focus:shadow-none ${isAdding ? 'opacity-50' : ''}`}
            />
            <button 
              onClick={handleAddFriend}
              disabled={isAdding || !inviteUsername.trim()}
              className={`${addSuccess ? 'bg-success-500 text-surface-inverse' : 'bg-ink text-surface-inverse'} border-1 border-ink w-10 h-10 rounded-lg font-black text-xl flex items-center justify-center shadow-[shadow:var(--shadow-1)] active:translate-y-[2px] active:shadow-none transition-all disabled:opacity-50`}
            >
              {isAdding ? "..." : (addSuccess ? "✓" : "+")}
            </button>
          </div>
        </div>
        
        <div className="relative flex flex-col items-center">
          <button
            onClick={handleCopy}
            className="bg-highlight text-ink border-1 border-ink rounded-lg py-2 px-6 font-black label-action-plain text-sm shadow-[shadow:var(--shadow-2)] active:translate-y-[4px] active:shadow-none hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all whitespace-nowrap"
          >
            Copy Invite Link
          </button>
          {copied && (
            <div className="absolute top-full mt-2 bg-highlight-2 text-ink-2 px-3 py-1 rounded border-1 border-ink-2 font-mono label-plain text-[10px] font-bold whitespace-nowrap z-10 animate-in fade-in slide-in-from-top-1">
              INVITE LINK COPIED
            </div>
          )}
        </div>
      </div>

      {/* TWO COLUMN GRID */}
      <div className="flex gap-12 px-8">
        
        {/* LEFT COLUMN: LIVE STATUS */}
        <div className="flex-1 flex flex-col min-w-0">
          {/* Friend requests: they added you (B2). */}
          {openRequests.length > 0 && (
            <div className="flex flex-col gap-3 mb-8" aria-label="Friend requests">
              {openRequests.map((r) => (
                <div
                  key={r.id}
                  className="flex items-center justify-between gap-3 py-3 px-4 rounded-lg bg-highlight border-1 border-ink shadow-[shadow:var(--shadow-1)]"
                >
                  <span className="text-sm font-bold text-ink">{PACK_TEXT.request(r.name)}</span>
                  <div className="flex gap-2 shrink-0">
                    <button
                      onClick={() => void handleRequest(r.id, true)}
                      className="bg-ink text-surface-inverse border-1 border-ink px-3 py-1.5 rounded-md font-bold text-xs active:translate-y-[2px] transition-all"
                    >
                      {PACK_TEXT.addBack}
                    </button>
                    <button
                      onClick={() => void handleRequest(r.id, false)}
                      className="bg-surface text-ink border-1 border-ink px-3 py-1.5 rounded-md font-bold text-xs active:translate-y-[2px] transition-all"
                    >
                      {PACK_TEXT.dismiss}
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}

          {/* Active Operators */}
          <div className="relative isolate mb-4">
            <Sticker slot="pack.online" />
            <h2 className="text-xl font-bold text-ink">{t("pack.online")}</h2>
          </div>
          <div className="flex flex-col gap-3 mb-8">
            {activeFriends.map((friend) => (
              <div 
                key={friend.id}
                className="flex items-center justify-between py-3 px-4 rounded-lg bg-surface border-1 border-ink shadow-[shadow:var(--shadow-1)]"
              >
                <div className="flex items-center gap-3">
                  <div className="w-2.5 h-2.5 bg-alert-bright rounded-full animate-pulse border border-ink shadow-[0_0_8px_rgb(var(--alert-bright-rgb)/0.5)]"></div>
                  <span className="text-base font-bold text-ink capitalize tracking-tight">
                    {friend.name}
                  </span>
                </div>
                
                <div className="flex items-center gap-3">
                  {friend.since !== null && (
                    <span className="text-[11px] font-bold text-ink-muted tabular-nums">{PACK_COPY.since(clock(friend.since))}</span>
                  )}
                  <div className="bg-highlight text-ink border-1 border-ink px-3 py-1.5 rounded-full font-bold text-[10px] label-sm">
                    Locked In
                  </div>
                  {removeButton(friend)}
                </div>
              </div>
            ))}

            {onlineFriends.map((friend) => (
              <div 
                key={friend.id}
                className="flex items-center justify-between py-3 px-4 rounded-lg bg-surface border-1 border-ink shadow-[shadow:var(--shadow-1)]"
              >
                <div className="flex items-center gap-3">
                  <div className="w-2.5 h-2.5 bg-online rounded-full border border-ink shadow-[0_0_8px_rgb(var(--online-rgb)/0.5)]"></div>
                  <span className="text-base font-bold text-ink capitalize tracking-tight">
                    {friend.name}
                  </span>
                </div>
                
                <div className="flex items-center gap-3">
                  <span className="text-ink-muted font-bold text-[10px] label-sm">Online</span>
                  {removeButton(friend)}
                </div>
              </div>
            ))}
          </div>

          {/* Offline Operators */}
          <div className="relative isolate mb-4">
            <Sticker slot="pack.offline" />
            <h2 className="text-xl font-bold text-ink">{t("pack.offline")}</h2>
          </div>
          <div className="flex flex-col gap-3">
            {offlineFriends.slice(0, shownOffline).map((friend) => (
              <div 
                key={friend.id}
                className="flex items-center justify-between py-3 px-4 rounded-lg bg-surface border-1 border-ink/30 shadow-none border-dashed"
              >
                <div className="flex items-center gap-3">
                  <div className="w-2.5 h-2.5 bg-offline rounded-full border border-ink/20"></div>
                  <span className="text-base font-bold text-ink/50 capitalize tracking-tight">
                    {friend.name}
                  </span>
                </div>
                
                <div className="flex items-center gap-3">
                  <span className="text-ink-muted font-bold text-[10px] label-sm">Offline</span>
                  {removeButton(friend)}
                </div>
              </div>
            ))}
            
            {/* You added them; they haven't added you. No status. */}
            {waitingFriends.map((friend) => (
              <div
                key={friend.id}
                className="flex items-center justify-between py-3 px-4 rounded-lg bg-surface border-1 border-ink/30 shadow-none border-dashed"
              >
                <span className="text-base font-bold text-ink/60 capitalize tracking-tight">{friend.name}</span>
                <div className="flex items-center gap-3">
                  <span className="text-ink-muted font-bold text-[10px]">{PACK_TEXT.waiting}</span>
                  {removeButton(friend)}
                </div>
              </div>
            ))}

            {shownOffline < offlineFriends.length && (
              <button 
                onClick={handleShowMoreFriends}
                className="w-full bg-surface border-1 border-ink text-ink font-bold py-3 mt-2 rounded-lg hover:bg-ground transition-all"
              >
                SHOW MORE ↓
              </button>
            )}
          </div>
        </div>

        {/* RIGHT COLUMN: THIS WEEK'S BOARD */}
        <div className="flex-1 flex flex-col min-w-0 border-l-1 border-ink/10 pl-12">
          <div className="relative isolate mb-6">
            <Sticker slot="pack.leaderboard" />
            <h2 className="text-xl font-bold text-ink">{t("pack.leaderboard")}</h2>
          </div>

          <div className="flex items-center justify-between gap-4 py-4 px-4 mb-6 rounded-lg bg-surface border-1 border-ink">
            <div>
              <p id="pack-share" className="text-sm font-black text-ink">{PACK_COPY.share}</p>
              <p className="text-[11px] font-bold text-ink-muted mt-1 leading-snug">{PACK_COPY.shareNote}</p>
            </div>
            <button
              onClick={() => void toggleShare()}
              role="switch"
              aria-checked={sharing === true}
              aria-labelledby="pack-share"
              disabled={sharing === null || switching}
              className={`relative shrink-0 w-12 h-[26px] rounded-full border-2 border-ink transition-colors disabled:opacity-50 ${sharing ? "bg-highlight-2" : "bg-ink/15"}`}
            >
              {/* Each theme gives the track its own border width, so the knob is sized and placed from the inner edge: 2px clear all round. */}
              <span
                className="absolute rounded-full bg-ink transition-all"
                style={{
                  top: "50%",
                  height: "calc(100% - 4px)",
                  aspectRatio: "1",
                  left: sharing ? "calc(100% - 2px)" : "2px",
                  transform: sharing ? "translate(-100%, -50%)" : "translateY(-50%)",
                }}
              />
            </button>
          </div>

          {sharing === false && <p className="text-sm font-bold text-ink-muted">{PACK_COPY.shareOff}</p>}
          {sharing && (
            <div className="flex flex-col gap-3">
              {board.slice(0, visibleBoard).map((p) => (
                <div
                  key={p.id}
                  className={`flex items-center justify-between gap-4 py-3 px-4 rounded-lg border-1 border-ink shadow-[shadow:var(--shadow-1)] ${p.me ? "bg-highlight" : "bg-surface"}`}
                >
                  <div className="flex items-center gap-4 min-w-0">
                    <span className="w-6 text-xl font-black text-ink tabular-nums">{p.rank}.</span>
                    <span className="text-base font-bold text-ink tracking-tight truncate">{p.name}</span>
                  </div>
                  <span className="text-lg font-black text-ink tabular-nums shrink-0">{packTime(p.minutes)}</span>
                </div>
              ))}
              {board.length === 1 && <p className="text-sm font-bold text-ink-muted">{PACK_COPY.alone}</p>}
              {visibleBoard < board.length && (
                <button
                  onClick={() => setVisibleBoard((n) => n + 10)}
                  className="w-full bg-surface border-1 border-ink text-ink font-bold py-3 mt-2 rounded-lg hover:bg-ground transition-all"
                >
                  SHOW MORE ↓
                </button>
              )}
            </div>
          )}
        </div>

      </div>

      {removing && (
        <div
          className="fixed inset-0 z-[100] bg-shadow-ink/40 flex items-center justify-center backdrop-blur-sm"
          onKeyDown={(e) => e.key === "Escape" && !removeBusy && setRemoving(null)}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="pack-remove"
            className="bg-ground border-1 border-ink shadow-[shadow:var(--shadow-2)] p-8 max-w-sm w-full rounded-xl"
          >
            <h2 id="pack-remove" className="text-xl font-black text-ink mb-2 [overflow-wrap:anywhere]">{PACK_COPY.removeTitle(removing.name)}</h2>
            <p className="text-sm font-bold text-ink-muted mb-6">{PACK_COPY.removeBody}</p>
            <div className="flex gap-3">
              <button
                autoFocus
                onClick={() => setRemoving(null)}
                disabled={removeBusy}
                className="flex-1 bg-surface border-1 border-ink text-ink py-3 rounded-lg font-black text-sm disabled:opacity-50"
              >
                {PACK_COPY.cancel}
              </button>
              <button
                onClick={() => void confirmRemove()}
                disabled={removeBusy}
                className="flex-1 bg-danger border-1 border-danger-shadow text-surface-inverse py-3 rounded-lg font-black text-sm disabled:opacity-50"
              >
                {PACK_COPY.remove}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
