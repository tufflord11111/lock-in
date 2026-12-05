import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";

/** Every console.*(...) call in `src`, argument list included (parens balanced, strings skipped). */
export function consoleCalls(src) {
  const calls = [];
  const re = /console\.\w+\s*\(/g;
  let m;
  while ((m = re.exec(src))) {
    let depth = 1;
    let i = re.lastIndex;
    let quote = null;
    for (; i < src.length && depth > 0; i++) {
      const c = src[i];
      if (quote) {
        if (c === "\\") i++;
        else if (c === quote) quote = null;
      } else if (c === '"' || c === "'" || c === "`") quote = c;
      else if (c === "(") depth++;
      else if (c === ")") depth--;
    }
    calls.push(src.slice(m.index, i));
  }
  return calls;
}

// An identifier that carries the account: activeUid, uid, user.uid, email...
const ACCOUNT = /\b(\w*uid\w*|\w*Uid\w*|email|displayName)\b/;

/**
 * The call with the text of its string literals dropped (a message saying
 * "uid" prints no uid), keeping what a template literal interpolates.
 */
export function printedValues(call) {
  return call
    .replace(/`(?:\\.|[^`\\])*`/gs, (t) => (t.match(/\$\{[^}]*\}/g) ?? []).join(" "))
    .replace(/(["'])(?:\\.|(?!\1).)*\1/g, '""');
}

test("the helpers find multi-line calls and look past string text, not into ${}", () => {
  const calls = consoleCalls('a(); console.log("x (", \n  activeUid);\nconsole.warn(f(1), ")");');
  assert.equal(calls.length, 2);
  assert.match(calls[0], /activeUid\)$/);
  assert.equal(calls[1], 'console.warn(f(1), ")")');
  assert.doesNotMatch(printedValues('console.log("no uid yet")'), ACCOUNT);
  assert.match(printedValues("console.log(`ping ${activeUid}`)"), ACCOUNT);
  assert.match(printedValues('console.log("ping", user.uid)'), ACCOUNT);
  assert.match(printedValues("console.log('ping for:', activeUid)"), ACCOUNT);
});

test("no console line in Web Guard prints the account's uid (1.3.2: Keep-alive ping for: <uid>)", () => {
  const dir = new URL("./", import.meta.url);
  const sources = readdirSync(dir).filter((f) => f.endsWith(".js") && !f.endsWith(".config.js"));
  assert.ok(sources.includes("background.js"));
  const leaks = [];
  for (const f of sources) {
    for (const call of consoleCalls(readFileSync(new URL(f, dir), "utf8"))) {
      if (ACCOUNT.test(printedValues(call))) leaks.push(`${f}: ${call}`);
    }
  }
  assert.deepEqual(leaks, []);
  assert.match(readFileSync(new URL("background.js", dir), "utf8"), /console\.log\("\[Lock-In\] Keep-alive ping"\)/);
});
