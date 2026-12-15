import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { withMirrors, archivePattern, archiveRules, archiveFilters, translateHost } from "./mirrors.js";
import {
  buildRules, SESSION_ARCHIVE_RULE_ID, SESSION_RULE_ID, PERMANENT_ARCHIVE_RULE_ID, PERMANENT_RULE_ID, sameRules,
  ARCHIVE_RULES_MAX, SIGN_IN_ALLOW_RULE_ID, isSignInHop, signInHopAllowed,
} from "./dnrRules.js";

const MIRRORS = JSON.parse(readFileSync(new URL("./mirrors.json", import.meta.url), "utf8"));

test("the mirror list is data, with what the 1.3.1 brief names", () => {
  assert.equal(MIRRORS.version, 1);
  assert.ok(MIRRORS.bySite["youtube.com"].includes("youtube-nocookie.com"));
  assert.ok(MIRRORS.bySite["youtube.com"].includes("yewtu.be"), "Invidious");
  assert.equal(MIRRORS.translateGoog, true);
  assert.deepEqual(MIRRORS.archives, ["web.archive.org"]);
  const src = readFileSync(new URL("./mirrors.js", import.meta.url), "utf8");
  assert.ok(!src.includes("nocookie") && !src.includes("yewtu"), "no domains in the code");
});

test("blocking YouTube blocks youtube-nocookie and Invidious too", () => {
  const sites = withMirrors(["youtube.com"], MIRRORS);
  for (const d of ["youtube.com", "youtube-nocookie.com", "yewtu.be", "inv.nadeko.net"]) assert.ok(sites.includes(d), d);
  // m.youtube.com finds YouTube's mirrors through its parent.
  assert.ok(withMirrors(["m.youtube.com"], MIRRORS).includes("youtube-nocookie.com"));
  // Other sites don't bring YouTube's mirrors.
  assert.ok(!withMirrors(["reddit.com"], MIRRORS).includes("yewtu.be"));
});

test("any blocked site is blocked through translate.goog as well", () => {
  assert.equal(translateHost("youtube.com"), "youtube-com.translate.goog");
  assert.equal(translateHost("my-site.co.uk"), "my--site-co-uk.translate.goog");
  const sites = withMirrors(["reddit.com"], MIRRORS);
  for (const d of ["reddit-com.translate.goog", "www-reddit-com.translate.goog", "m-reddit-com.translate.goog"]) assert.ok(sites.includes(d), d);
  // translate.goog itself (other sites' translations) stays open.
  assert.ok(!sites.includes("translate.goog"));
});

test("a blocked site's pages in web.archive.org are blocked, others aren't", () => {
  const re = new RegExp(archivePattern(["youtube.com", "x.com"], MIRRORS), "i");
  for (const url of [
    "https://web.archive.org/web/20240101000000/https://www.youtube.com/watch?v=1",
    "https://web.archive.org/web/2024/youtube.com/",
    "http://web.archive.org/web/*/https://x.com",
    "https://web.archive.org/web/20240101000000/https%3A%2F%2Fm.youtube.com%2F",
  ]) assert.ok(re.test(url), url);
  for (const url of [
    "https://web.archive.org/web/2024/https://example.com/youtube.com",
    "https://web.archive.org/web/2024/https://notyoutube.com/",
    "https://web.archive.org/",
    "https://www.youtube.com.evil.example/",
  ]) assert.ok(!re.test(url), url);
  assert.equal(archivePattern([], MIRRORS), null);
});

test("the rules carry the mirrors and the archive pattern only while locked", () => {
  const sessionSites = withMirrors(["youtube.com"], MIRRORS);
  const sessionArchive = archivePattern(["youtube.com"], MIRRORS);
  const locked = buildRules({ locked: true, sessionSites, permanentSites: [], sessionArchive });
  // 1.3.3: blocking youtube.com also brings the sign-in allow rule.
  assert.deepEqual(locked.map((r) => r.id), [SESSION_RULE_ID, SESSION_ARCHIVE_RULE_ID, SIGN_IN_ALLOW_RULE_ID]);
  assert.ok(locked[0].condition.requestDomains.includes("youtube-nocookie.com"));
  assert.equal(locked[1].condition.regexFilter, sessionArchive);
  assert.deepEqual(buildRules({ locked: false, sessionSites, permanentSites: [], sessionArchive }), []);
  // A changed pattern is a change.
  const other = buildRules({ locked: true, sessionSites, permanentSites: [], sessionArchive: archivePattern(["x.com"], MIRRORS) });
  assert.ok(!sameRules(locked, other));
});

// Chrome's isRegexSupported stand-in: RE2 with Chrome's options (Latin-1,
// never_capture, case-insensitive, max_mem 2 KB) took every archive pattern up
// to 129 characters and refused every one from 139 (measured 2026-12-04 with
// google-re2). The worker asks Chrome itself.
const fitsInChrome = async (p) => p.length <= 129;
const BLOCKED_DOMAINS = [
  "tiktok.com", "youtube.com", "netflix.com", "instagram.com", "facebook.com", "twitter.com",
  "crazygames.com", "reddit.com", "twitch.tv", "x.com", "pinterest.com", "snapchat.com",
];
const LONG = "a-very-long-subdomain-name.example-website.co.uk";

/** Chrome's urlFilter as a RegExp: || host anchor, | start anchor, * anything, ^ separator or end. */
function urlFilterRe(f, caseSensitive = false) {
  let out = "";
  let rest = f;
  if (rest.startsWith("||")) { out = "^[a-z][a-z0-9+.-]*://([^/?#]*\\.)?"; rest = rest.slice(2); }
  else if (rest.startsWith("|")) { out = "^"; rest = rest.slice(1); }
  for (const c of rest) {
    out += c === "*" ? ".*" : c === "^" ? "([^a-z0-9_.%-]|$)" : c.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  }
  return new RegExp(out, caseSensitive ? "" : "i");
}
function blockedByRules(rules, url) {
  return rules.filter((r) => r.condition.regexFilter || r.condition.urlFilter).some((r) =>
    r.condition.regexFilter ? new RegExp(r.condition.regexFilter, "i").test(url) : urlFilterRe(r.condition.urlFilter).test(url));
}
const archived = (d) => [
  `https://web.archive.org/web/20240101000000/https://www.${d}/watch?v=1`,
  `https://web.archive.org/web/2024/${d}/`,
  `http://web.archive.org/web/*/https://${d}`,
  `https://web.archive.org/web/20240101000000/https%3A%2F%2Fm.${d}%2F`,
  `https://web.archive.org/web/2id_/http://sub.${d}:443/x`,
];

test("every blocked site's archived pages are blocked by the rules, however long the list (1.3.2 T9)", async () => {
  const sites = [...BLOCKED_DOMAINS, LONG, "discord.com", "roblox.com"];
  const archive = await archiveRules(sites, MIRRORS, fitsInChrome);
  // The old single pattern was refused from four sites: nothing was covered.
  assert.equal(await fitsInChrome(archivePattern(sites, MIRRORS)), false);
  for (const p of archive.patterns) assert.ok(await fitsInChrome(p), `pattern Chrome takes: ${p.length}`);
  assert.ok(archive.patterns.length >= 5);
  const rules = buildRules({ locked: true, sessionSites: withMirrors(sites, MIRRORS), permanentSites: [], sessionArchive: archive });
  for (const d of sites) for (const url of archived(d)) assert.ok(blockedByRules(rules, url), url);
  for (const url of [
    "https://web.archive.org/web/2024/https://notyoutube.com/",
    "https://web.archive.org/web/2024/https://youtube.com.evil.example/",
    `https://web.archive.org/web/2024/https://not${LONG}/`,
    `https://web.archive.org/web/2024/https://${LONG}.evil.example/`,
    "https://web.archive.org/",
    "https://web.archive.org/web/2024/https://example.com/",
  ]) assert.ok(!blockedByRules(rules, url), url);
});

test("a site too long for any pattern Chrome takes is blocked by urlFilter rules", async () => {
  const archive = await archiveRules([LONG], MIRRORS, fitsInChrome);
  assert.deepEqual(archive.patterns, []);
  assert.deepEqual(archive.filters, archiveFilters(LONG, MIRRORS));
  assert.ok(archive.filters.every((f) => f.startsWith("||web.archive.org/web/*")));
});

test("archive rules get their own ids, session from 2, permanent from 1001, and only while locked for the session", async () => {
  const sessionArchive = await archiveRules(BLOCKED_DOMAINS, MIRRORS, fitsInChrome);
  const permanentArchive = await archiveRules([LONG], MIRRORS, fitsInChrome);
  const args = { sessionSites: ["youtube.com"], permanentSites: [LONG], sessionArchive, permanentArchive };
  const locked = buildRules({ locked: true, ...args });
  const ids = locked.map((r) => r.id);
  assert.equal(new Set(ids).size, ids.length);
  const n = sessionArchive.patterns.length;
  assert.deepEqual(ids.slice(0, n + 1), [SESSION_RULE_ID, ...Array.from({ length: n }, (_, i) => SESSION_ARCHIVE_RULE_ID + i)]);
  assert.ok(ids.includes(PERMANENT_ARCHIVE_RULE_ID));
  // Every blocking rule stays below 2000; the one rule at 2000 is the sign-in allow rule.
  assert.ok(locked.filter((r) => r.action.type !== "allow").every((r) => r.id < 2000));
  assert.deepEqual(locked.filter((r) => r.id >= 2000).map((r) => [r.id, r.action.type]), [[SIGN_IN_ALLOW_RULE_ID, "allow"]]);
  const idle = buildRules({ locked: false, ...args });
  assert.ok(idle.every((r) => r.id >= 1000), "no session rules while idle");
  assert.ok(!sameRules(locked, idle));
  assert.equal(await archiveRules([], MIRRORS, fitsInChrome), null);
});
// ── 1.3.3: Google sign-in through accounts.youtube.com (docs/1.3.3/PLAN.md) ──

/**
 * What Chrome does with a main-frame request: the highest-priority matching
 * rule wins, and at equal priority allow beats redirect. "allow", "block"
 * (a redirect to the block page) or null (no rule matched).
 */
function chromeDecides(rules, url, type = "main_frame") {
  const host = new URL(url).hostname;
  const hits = rules.filter((r) => {
    const c = r.condition;
    if (!c.resourceTypes.includes(type)) return false;
    if (c.requestDomains) return c.requestDomains.some((d) => host === d || host.endsWith(`.${d}`));
    if (c.regexFilter) return new RegExp(c.regexFilter, "i").test(url);
    return urlFilterRe(c.urlFilter, c.isUrlFilterCaseSensitive === true).test(url);
  });
  if (hits.length === 0) return null;
  const top = Math.max(...hits.map((r) => r.priority));
  return hits.some((r) => r.priority === top && r.action.type === "allow") ? "allow" : "block";
}

const SIGN_IN_HOPS = [
  "https://accounts.youtube.com/accounts/SetSID?ssdc=1&sidt=ALWU2c&pmpo=https%3A%2F%2Faccounts.google.com&continue=https%3A%2F%2Fpasswords.google.com%2F",
  "https://accounts.youtube.com/accounts/CheckConnection?pmpo=https%3A%2F%2Faccounts.google.com&v=-1234&timestamp=1",
];
const STILL_BLOCKED = [
  "https://www.youtube.com/watch?v=x",
  "https://m.youtube.com/",
  "https://youtube.com/",
  "https://accounts.youtube.com/watch?v=x",
  "https://accounts.youtube.com/",
  "https://accounts.youtube.com/ACCOUNTS/SetSID",
  "http://accounts.youtube.com/accounts/SetSID",
  "https://accounts.youtube.com:8443/accounts/SetSID",
  "https://x.accounts.youtube.com/accounts/SetSID",
  "https://www.youtube-nocookie.com/embed/x",
  "https://yewtu.be/watch?v=x",
  "https://www-youtube-com.translate.goog/watch?v=x",
  "https://web.archive.org/web/2024/https://www.youtube.com/watch?v=x",
  "https://web.archive.org/web/2024/https://accounts.youtube.com/accounts/SetSID",
];
const NEVER_MATCHED = [
  "https://accounts.google.com/v3/signin/challenge/pk",
  "https://passwords.google.com/",
  "https://myaccount.google.com/",
  "https://www.google.com/search?q=youtube",
  "https://github.com/",
];

async function youtubeSession() {
  const sites = ["tiktok.com", "youtube.com"];
  return buildRules({
    locked: true,
    sessionSites: withMirrors(sites, MIRRORS),
    permanentSites: [],
    sessionArchive: await archiveRules(sites, MIRRORS, fitsInChrome),
  });
}

test("1.3.3: Google's sign-in step on accounts.youtube.com/accounts/ is let through while YouTube is blocked", async () => {
  const rules = await youtubeSession();
  for (const url of SIGN_IN_HOPS) {
    assert.equal(chromeDecides(rules, url, "main_frame"), "allow", url);
    assert.equal(chromeDecides(rules, url, "sub_frame"), "allow", url);
    assert.ok(isSignInHop(url), url);
    assert.ok(signInHopAllowed(url, ["tiktok.com", "youtube.com"]), url);
  }
  for (const url of NEVER_MATCHED) assert.equal(chromeDecides(rules, url), null, url);
});

test("1.3.3: YouTube itself, its other paths and hosts, and its mirrors stay blocked", async () => {
  const rules = await youtubeSession();
  for (const url of STILL_BLOCKED) {
    assert.equal(chromeDecides(rules, url, "main_frame"), "block", url);
    assert.equal(chromeDecides(rules, url, "sub_frame"), "block", url);
    // guardNavigation falls through to its block check for every one of them.
    assert.ok(!signInHopAllowed(url, ["tiktok.com", "youtube.com"]), url);
  }
  // The sign-in step's continue= address is its own request, and blocked.
  assert.equal(chromeDecides(rules, "https://www.youtube.com/", "main_frame"), "block");
});

test("1.3.3: the allow rule is one exact prefix, allow (not allowAllRequests), above the redirects", async () => {
  const allow = (await youtubeSession()).find((r) => r.id === SIGN_IN_ALLOW_RULE_ID);
  assert.deepEqual(allow, {
    id: 2000,
    priority: 2,
    action: { type: "allow" },
    condition: {
      urlFilter: "|https://accounts.youtube.com/accounts/",
      isUrlFilterCaseSensitive: true,
      resourceTypes: ["main_frame", "sub_frame"],
    },
  });
  // Clear of the archive ranges, however many archive rules there are.
  assert.ok(PERMANENT_ARCHIVE_RULE_ID + ARCHIVE_RULES_MAX - 1 < SIGN_IN_ALLOW_RULE_ID);
  assert.ok(SESSION_ARCHIVE_RULE_ID + ARCHIVE_RULES_MAX - 1 < PERMANENT_RULE_ID);
});

test("1.3.3: no allow rule unless youtube.com is blocked, or when accounts.youtube.com is listed itself", async () => {
  const ids = (args) => buildRules({ permanentSites: [], ...args }).map((r) => r.id);
  // YouTube not blocked.
  assert.ok(!ids({ locked: true, sessionSites: withMirrors(["tiktok.com"], MIRRORS) }).includes(SIGN_IN_ALLOW_RULE_ID));
  assert.deepEqual(ids({ locked: false, sessionSites: withMirrors(["youtube.com"], MIRRORS) }), []);
  // A mirror alone doesn't cover accounts.youtube.com.
  assert.ok(!ids({ locked: true, sessionSites: ["youtube-nocookie.com"] }).includes(SIGN_IN_ALLOW_RULE_ID));
  // Listed itself, in either list: no exception anywhere, and the hop is blocked.
  for (const listed of [
    { locked: true, sessionSites: withMirrors(["youtube.com", "accounts.youtube.com"], MIRRORS) },
    { locked: true, sessionSites: withMirrors(["youtube.com"], MIRRORS), permanentSites: ["https://accounts.youtube.com/"] },
  ]) {
    const rules = buildRules({ permanentSites: [], ...listed });
    assert.ok(!rules.some((r) => r.id === SIGN_IN_ALLOW_RULE_ID));
    for (const url of SIGN_IN_HOPS) assert.equal(chromeDecides(rules, url), "block", url);
  }
  assert.ok(!signInHopAllowed(SIGN_IN_HOPS[0], ["youtube.com", "accounts.youtube.com"]));
  // A permanent YouTube block brings it too, locked or not.
  assert.ok(ids({ locked: false, sessionSites: [], permanentSites: ["youtube.com"] }).includes(SIGN_IN_ALLOW_RULE_ID));
  // The allow rule's coming and going is a change to the rules.
  const a = buildRules({ locked: true, sessionSites: ["youtube.com"], permanentSites: [] });
  const b = buildRules({ locked: true, sessionSites: ["youtube.com", "accounts.youtube.com"], permanentSites: [] });
  assert.ok(!sameRules(a, b));
});

test("1.3.3: guardNavigation checks the sign-in step first, over every list enforced now", () => {
  const src = readFileSync(new URL("./background.js", import.meta.url), "utf8").replace(/\r\n/g, "\n");
  const body = src.slice(src.indexOf("function guardNavigation("), src.indexOf("\n}\n", src.indexOf("function guardNavigation(")));
  const hop = body.indexOf("signInHopAllowed(url, [...lists.permanent, ...(locked ? lists.sites : [])])");
  assert.ok(hop > 0, "guardNavigation calls signInHopAllowed with the enforced lists");
  assert.ok(hop < body.indexOf("isBlockedWithMirrors("), "before any block check");
});
