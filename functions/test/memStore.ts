/** An in-memory Store with RTDB semantics that matter here: nulls delete, empty parents vanish, values are copies. */
import type { Store } from "../src/billing/store";

type Tree = Record<string, unknown>;
const clone = <T>(v: T): T => (v === undefined ? v : JSON.parse(JSON.stringify(v)));
const parts = (p: string) => p.split("/").filter(Boolean);

function prune(v: unknown): unknown {
  if (v === null || typeof v !== "object" || Array.isArray(v)) return v;
  const out: Tree = {};
  for (const [k, x] of Object.entries(v as Tree)) {
    const y = prune(x);
    if (y !== null && y !== undefined) out[k] = y;
  }
  return Object.keys(out).length ? out : null;
}

export class MemStore implements Store {
  root: Tree = {};
  writes = 0;

  constructor(seed: Tree = {}) { this.root = clone(seed); }

  read(path: string): unknown {
    let cur: unknown = this.root;
    for (const k of parts(path)) {
      if (cur === null || typeof cur !== "object") return null;
      cur = (cur as Tree)[k];
    }
    return cur === undefined ? null : clone(cur);
  }

  private set(path: string, value: unknown) {
    const ks = parts(path);
    let cur = this.root;
    for (const k of ks.slice(0, -1)) {
      if (cur[k] === null || typeof cur[k] !== "object") cur[k] = {};
      cur = cur[k] as Tree;
    }
    cur[ks[ks.length - 1]] = clone(value);
    this.root = (prune(this.root) as Tree) ?? {};
  }

  async get(path: string) { return this.read(path); }

  async update(values: Record<string, unknown>) {
    this.writes++;
    for (const [p, v] of Object.entries(values)) this.set(p, v);
  }

  /** RTDB key order: 32-bit integer keys first, numerically; then the rest, lexicographically. */
  static keyOrder(a: string, b: string) {
    const int = (k: string) => (/^-?[0-9]+$/.test(k) && Math.abs(Number(k)) <= 2147483647 ? Number(k) : null);
    const x = int(a), y = int(b);
    if (x !== null && y !== null) return x - y;
    if (x !== null) return -1;
    if (y !== null) return 1;
    return a < b ? -1 : a > b ? 1 : 0;
  }

  async page(path: string, startAfter: string | null, limit: number) {
    const node = this.read(path);
    if (node === null || typeof node !== "object") return [];
    const keys = Object.keys(node as Tree).sort(MemStore.keyOrder)
      .filter((k) => startAfter === null || MemStore.keyOrder(k, startAfter) > 0);
    return keys.slice(0, limit).map((k) => [k, (node as Tree)[k]] as [string, unknown]);
  }

  async transaction(path: string, fn: (cur: unknown) => unknown) {
    const next = fn(this.read(path));
    if (next === undefined) return { committed: false, value: this.read(path) };
    this.set(path, next);
    return { committed: true, value: this.read(path) };
  }
}
