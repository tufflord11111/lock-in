import { useEffect, useState } from "react";
import type { SessionRecord } from "../components/EnforcerDisarmPanel";
import { C14 } from "./copy14";
import { lockedMinutesOf, type PhoneState } from "./devices";

/**
 * The finish screen's facts (1.4 redesign). Rust's end record reaches the
 * webview through useFocusSession's flush, which hands each one here once
 * (flag on only); the finish screen shows the latest. Records that waited
 * longer than RECENT_MS (an app closed, a PC asleep) get no finish screen:
 * that moment has passed, and their minutes are in Progress anyway.
 */
export const RECENT_MS = 10 * 60_000;

type Listener = (r: SessionRecord) => void;
const listeners = new Set<Listener>();
const announced = new Set<number>();

/** From the flush: this record ended a session here. Shown once, and only if recent. */
export function announceFinish(record: SessionRecord, now = Date.now()): boolean {
  if (announced.has(record.ended_at) || now - record.ended_at > RECENT_MS) return false;
  announced.add(record.ended_at);
  listeners.forEach((l) => l(record));
  return true;
}

/** The record to show a finish screen for, and a way to close it. */
export function useFinish(): [SessionRecord | null, () => void] {
  const [record, setRecord] = useState<SessionRecord | null>(null);
  useEffect(() => {
    const l: Listener = (r) => setRecord(r);
    listeners.add(l);
    return () => {
      listeners.delete(l);
    };
  }, []);
  return [record, () => setRecord(null)];
}

export type Outcome = "completed" | "stopped" | "break";
export const outcomeOf = (status: string): Outcome =>
  status === "bailed-out" ? "break" : status === "completed" ? "completed" : "stopped";

/**
 * The devices card. Locked in on N devices when another device has a row for
 * this session with minutes above 0 (Android's HonestMinutes.devices);
 * otherwise "This PC only", saying why without blame, and offering Connect
 * your phone only when no phone was ever connected.
 */
export function finishCard(
  rows: unknown,
  thisDevice: string,
  pcMinutes: number,
  phone: PhoneState
): { title: string; detail: string | null; connect: boolean } {
  const others = Object.entries(rows && typeof rows === "object" ? (rows as Record<string, unknown>) : {})
    .filter(([id]) => id !== thisDevice)
    .map(([, v]) => lockedMinutesOf(v) ?? 0)
    .filter((n) => n > 0);
  if (others.length > 0) {
    const n = others.length + 1;
    const same = others.every((m) => m === pcMinutes);
    const detail =
      others.length === 1
        ? same
          ? C14.bothEach(pcMinutes)
          : C14.bothSplit(pcMinutes, others[0])
        : same
          ? C14.manyEach(others.length, pcMinutes)
          : C14.manySplit(pcMinutes, others.length);
    return { title: C14.onDevices(n), detail, connect: false };
  }
  if (phone === "not-connected") return { title: C14.pcOnly, detail: null, connect: true };
  return { title: C14.pcOnly, detail: phone === "offline" ? C14.phoneWasOffline : C14.phoneNotLocked, connect: false };
}
