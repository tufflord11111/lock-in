// Mirrors of a blocked site: other domains that serve the same thing. The list
// itself is data (mirrors.json); this only applies it. No chrome.* here, so it
// can be tested.

import { sanitizeDomain } from "./dnrRules.js";

/** Google Translate's proxy host for a site: youtube.com -> youtube-com.translate.goog. */
export function translateHost(domain) {
  return `${domain.replace(/-/g, "--").replace(/\./g, "-")}.translate.goog`;
}

/**
 * The blocked sites plus their mirrors, as domains. A blocked subdomain
 * (m.youtube.com) brings its parent's mirrors too only if the parent is listed;
 * mirrors are looked up by the exact blocked domain and by every parent of it.
 */
export function withMirrors(sites, mirrors) {
  const out = new Set();
  for (const raw of sites ?? []) {
    const d = sanitizeDomain(raw);
    if (!d) continue;
    out.add(d);
    const parts = d.split(".");
    for (let i = 0; i < parts.length - 1; i++) {
      const parent = parts.slice(i).join(".");
      for (const m of mirrors?.bySite?.[parent] ?? []) {
        const md = sanitizeDomain(m);
        if (md) out.add(md);
      }
    }
    if (mirrors?.translateGoog) {
      const t = translateHost(d);
      out.add(t);
      out.add(`www-${t}`);
      out.add(`m-${t}`);
    }
  }
  return [...out].sort();
}

function escapeRe(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function archiveHosts(mirrors) {
  return (mirrors?.archives ?? []).map(sanitizeDomain).filter(Boolean);
}

function cleanDomains(sites) {
  return [...new Set((sites ?? []).map(sanitizeDomain).filter(Boolean))].sort();
}

/**
 * One RE2 pattern matching a blocked site's pages inside an archive
 * (https://web.archive.org/web/20240101000000/https://www.youtube.com/...),
 * or null when there are no sites or no archives. Used whole by the navigation
 * check (a JS RegExp has no size limit); the rules use archiveRules below.
 */
export function archivePattern(sites, mirrors) {
  const archives = archiveHosts(mirrors);
  const domains = cleanDomains(sites);
  if (archives.length === 0 || domains.length === 0) return null;
  return (
    `^https?://(${archives.map(escapeRe).join("|")})/web/[^/]*/` +
    `(https?(://|%3A%2F%2F))?([a-z0-9-]+\\.)*(${domains.map(escapeRe).join("|")})([/:?#%]|$)`
  );
}

/**
 * urlFilter forms of a site's archived pages, for a domain too long for any
 * pattern Chrome accepts. No size limit, but cruder than the pattern: `*` can
 * run past the archived page's host, so an archived page of another site with
 * "/youtube.com" in its path is blocked too. The safe way to be wrong.
 * `^` is Chrome's separator (not a letter, digit, _ - . %) or the URL's end.
 */
export function archiveFilters(domain, mirrors) {
  const d = sanitizeDomain(domain);
  if (!d) return [];
  const out = [];
  for (const host of archiveHosts(mirrors)) {
    for (const before of ["/", ".", "%2F"]) {
      for (const after of ["^", "%"]) out.push(`||${host}/web/*${before}${d}${after}`);
    }
  }
  return out;
}

/**
 * The blocking rules' share of the archive: Chrome compiles each regexFilter
 * within 2 KB, which the single pattern outgrew at four sites (1.3.2 T9: "archive
 * pattern too large", and 1.3.1 as shipped). Sites are packed, in order, into as
 * many patterns as it takes, each one accepted by `fits` (Chrome's
 * isRegexSupported in the worker); a site whose own pattern doesn't fit gets
 * archiveFilters instead. Returns { patterns, filters }, or null with nothing
 * to block.
 */
export async function archiveRules(sites, mirrors, fits) {
  const domains = cleanDomains(sites);
  if (archiveHosts(mirrors).length === 0 || domains.length === 0) return null;
  const patterns = [];
  const filters = [];
  let chunk = [];
  const flush = () => {
    if (chunk.length) patterns.push(archivePattern(chunk, mirrors));
    chunk = [];
  };
  for (const d of domains) {
    if (chunk.length && (await fits(archivePattern([...chunk, d], mirrors)))) {
      chunk.push(d);
      continue;
    }
    flush();
    if (await fits(archivePattern([d], mirrors))) chunk = [d];
    else filters.push(...archiveFilters(d, mirrors));
  }
  flush();
  return { patterns, filters };
}
