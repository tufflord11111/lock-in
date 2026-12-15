import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { C14 } from "./copy14";

/** Every string the redesign can show: the plain lines, and the functions filled in with a sample. */
function lines(): string[] {
  return Object.values(C14).map((v) => (typeof v === "function" ? (v as (n: number) => string)(3) : v));
}

/** The redesign's source, minus tests: what ends up on screen. */
const sources = () =>
  readdirSync(__dirname)
    .filter((f) => /\.tsx?$/.test(f) && !f.includes(".test."))
    .map((f) => readFileSync(join(__dirname, f), "utf8"))
    .join("\n");

describe("the redesign's copy keeps the honesty rules", () => {
  const all = () => [...lines(), sources()].join("\n");

  it("never says it can't be turned off, or offers no way out", () => {
    expect(all()).not.toMatch(/can'?t (turn|switch) (it )?off|no override|no way out/i);
  });

  it("names no iPhone, iPad or Mac", () => {
    expect(all()).not.toMatch(/\biPhone|\biPad|\bmacOS\b|\bMac\b/);
  });

  it("never says bail out (it's a break)", () => {
    expect(lines().join("\n")).not.toMatch(/bail(ing|ed)?[ -]?out/i);
  });

  it("no offline blocking claim: other devices lock only when they're online", () => {
    expect(all()).not.toMatch(/block(s|ing)? (sites |apps )?(even )?(while |when )?offline/i);
  });

  it("no urgency or invented numbers", () => {
    expect(all()).not.toMatch(/\b(hurry|only \d+ left|limited time|act now|\d+% of (users|people))\b/i);
  });

  it("L.White is named only where the spec puts it (finish, streak, block page)", () => {
    const named = lines().filter((l) => l.includes("L.White"));
    for (const l of named) expect(l).toMatch(/kept watch|noticed|study's waiting/);
  });
});
