// Desktop 1.4 redesign mockups. Renders each screen at the app window's default
// size (1280 x 800, tauri.conf.json) and at its minimum (960 x 640) in the notebook
// (light, blue-paper) theme, with the app's own font and L.White's sprites, to
//   <out>/<name>.png, <out>/<name>-960.png  and  <out>/index.html
// Usage: node docs/redesign/mockups/build.mjs [outDir]
// Needs Chrome or Edge (headless). Fake data only; no Firebase, no app code.
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const repo = resolve(here, "../../..");
const pub = pathToFileURL(join(repo, "apps/web/public")).href;
const out = resolve(process.argv[2] ?? join(process.env.USERPROFILE ?? ".", "Documents/LockIn-Screens/desktop"));
// The minimum window shows the same layout at 80%: laid out at 1200 x 800 and
// zoomed to 960 x 640. The build follows the same rule below 1280 wide.
const SIZES = [
  { suffix: "", w: 1280, h: 800, zoom: 1 },
  { suffix: "-960", w: 960, h: 640, zoom: 0.8 },
];

const browser = [
  "C:/Program Files/Google/Chrome/Application/chrome.exe",
  "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
].find(existsSync);
if (!browser) throw new Error("No Chrome or Edge found");

// The notebook theme's tokens (apps/web/src/theme/tokens.css, [data-theme="notebook"]).
const css = `
@font-face { font-family: 'Patrick Hand'; src: url('${pub}/fonts/patrickhand-400.woff2') format('woff2'); }
@font-face { font-family: 'Nunito'; src: url('${pub}/fonts/nunito-var.woff2') format('woff2'); font-weight: 200 1000; }
:root { --ground:#FBF7EA; --ink:#2F4A6D; --muted:#4D719E; --accent:#6A9BD8; --accent-ink:#1F3149;
  --faint:#B9CBE3; --surface:#FFFFFF; --alt:#EEF4FC; --hi:#F5C64A; }
* { box-sizing: border-box; margin: 0; }
html { zoom:__ZOOM__; }
html, body { width:__LW__px; height:__LH__px; overflow:hidden; }
body { font-family: 'Patrick Hand', 'Comic Sans MS', cursive; color: var(--ink); background: var(--ground);
  background-image: linear-gradient(rgb(106 155 216 / .22) 1.5px, transparent 1.5px),
    linear-gradient(90deg, rgb(106 155 216 / .22) 1.5px, transparent 1.5px);
  background-size: 28px 28px; position: relative; }
.top { position:absolute; left:56px; right:56px; top:36px; display:flex; justify-content:space-between; align-items:center; font-size:26px; color:var(--muted); }
.gear { width:34px; height:34px; }
.col { position:absolute; left:50%; transform:translateX(-50%); display:flex; flex-direction:column; align-items:center; text-align:center; }
.h1 { font-size:52px; line-height:1.1; }
.h2 { font-size:34px; line-height:1.2; }
.body { font-size:26px; line-height:1.35; color:var(--ink); }
.small { font-size:21px; color:var(--muted); }
.btn { display:inline-flex; align-items:center; justify-content:center; min-width:420px; height:72px; padding:0 40px;
  background:var(--accent); color:var(--accent-ink); border:3px solid var(--ink); font-size:32px;
  border-radius: 38px 40px 37px 41px / 40px 37px 41px 38px; }
.link { font-size:23px; color:var(--muted); }
.pills { display:flex; gap:14px; justify-content:center; }
.pill { display:inline-flex; align-items:center; gap:10px; height:50px; padding:0 22px; font-size:24px; background:var(--surface);
  border:3px solid var(--ink); border-radius: 26px 28px 25px 29px / 28px 25px 29px 26px; color:var(--ink); white-space:nowrap; }
.pill .dot { width:13px; height:13px; border-radius:50%; background:var(--accent); }
.pill.off { border-color:var(--faint); color:var(--muted); }
.pill.off .dot { background:var(--faint); }
.pill.hollow .dot { background:transparent; border:2.5px solid var(--muted); }
.card { background:var(--surface); border:2.5px solid var(--ink); border-radius:14px 16px 13px 17px / 16px 13px 17px 14px; }
.bird { background-repeat:no-repeat; }
.chip { font-family:'Nunito', sans-serif; font-size:13px; font-weight:800; letter-spacing:.04em; }
`;

/** One frame of an L.White sprite row (2x sheets: 336 x 304 cells), shown at `w` px wide. */
function bird(row, { w = 252, frame = 0, frames = 4, flip = false, style = "" } = {}) {
  const h = Math.round((w * 304) / 336);
  return `<div class="bird" style="width:${w}px;height:${h}px;background-image:url('${pub}/parrot/parrot-2x/${row}.png');
    background-size:${w * frames}px ${h}px;background-position:-${frame * w}px 0;${flip ? "transform:scaleX(-1);" : ""}${style}"></div>`;
}
const FRAMES = { idle: 4, sleep: 4, happy: 8, perch: 4, droopy_idle: 6, talk: 6 };
const b = (row, o = {}) => bird(row, { frames: FRAMES[row] ?? 4, ...o });
const branch = (w = 380, style = "") =>
  `<img src="${pub}/parrot/props/branch-2x.png" style="width:${w}px;display:block;${style}">`;

const gear = `<svg class="gear" viewBox="0 0 24 24" fill="#2F4A6D"><path d="M19.4 13a7.7 7.7 0 0 0 0-2l2.1-1.6-2-3.5-2.5 1a7.6 7.6 0 0 0-1.7-1L15 3.3h-4l-.4 2.6a7.6 7.6 0 0 0-1.7 1l-2.5-1-2 3.5L6.6 11a7.7 7.7 0 0 0 0 2l-2.1 1.6 2 3.5 2.5-1a7.6 7.6 0 0 0 1.7 1l.4 2.6h4l.4-2.6a7.6 7.6 0 0 0 1.7-1l2.5 1 2-3.5zM13 15.5A3.5 3.5 0 1 1 13 8.5a3.5 3.5 0 0 1 0 7z" transform="translate(-1 0)"/></svg>`;

/** The device row. state: pc = this PC; phone = "not-connected" | "online" | "offline"; locked: in a session. */
function devices(phone, { locked = false } = {}) {
  const pc = `<span class="pill"><span class="dot"></span>This PC${locked ? " · locked" : ""}</span>`;
  const ph =
    phone === "online"
      ? `<span class="pill"><span class="dot"></span>Phone · ${locked ? "locked" : "online"}</span>`
      : phone === "offline"
        ? `<span class="pill off hollow"><span class="dot"></span>Phone · offline</span>`
        : `<span class="pill off"><span class="dot"></span>Phone · not connected</span>`;
  return `<div class="pills">${pc}${ph}</div>`;
}

const page = (inner) => `<!DOCTYPE html><html><head><meta charset="utf-8"><style>${css}</style></head><body>${inner}</body></html>`;

// ── Screens ────────────────────────────────────────────────────────────────
const connect = (phone) => {
  const online = phone === "online";
  return page(`
  <div style="position:absolute;left:120px;top:130px;width:560px;">
    <div class="h1">Connect your phone</div>
    <p class="body" style="margin-top:22px;">Install Lock-In on your Android phone and sign in with the same account.
      Then they lock together when they're online.</p>
    <p class="small" style="margin-top:22px;">Signed in here as you@example.com</p>
    <div style="margin-top:34px;display:flex;">${devices(phone)}</div>
    <p class="small" style="margin-top:14px;">${online ? "Connected. Your phone was seen just now." : "This changes by itself once your phone signs in."}</p>
  </div>
  <div class="card" style="position:absolute;left:780px;top:150px;width:360px;padding:28px;display:flex;flex-direction:column;align-items:center;gap:14px;">
    <div style="width:220px;height:220px;border:3px dashed var(--faint);border-radius:12px;display:flex;align-items:center;justify-content:center;flex-direction:column;gap:6px;background:var(--alt);">
      <span style="font-size:30px;">Android</span><span style="font-size:30px;">coming soon</span>
    </div>
    <p class="small" style="text-align:center;">The Google Play QR code and link go here once the listing is live.</p>
  </div>
  <div class="col" style="bottom:70px;gap:18px;">
    <div class="btn">Next</div>
    <span class="link">Skip for now</span>
  </div>`);
};

const home = (phone, { companionOut = false } = {}) =>
  page(`
  <div class="top"><span>Good morning</span>${gear}</div>
  <div class="col" style="top:96px;">
    <div style="position:relative;width:420px;height:330px;">
      ${branch(400, "position:absolute;left:10px;top:164px;")}
      ${companionOut ? "" : b("idle", { w: 260, style: "position:absolute;left:60px;top:0;" })}
    </div>
    <div class="h2" style="margin-top:20px;">Ready when you are.</div>
  </div>
  <div class="col" style="bottom:56px;gap:14px;">
    <div class="btn" style="min-width:520px;">Lock in · 25 min</div>
    <span class="small">click the time to change it</span>
    <div style="margin-top:22px;">${devices(phone)}</div>
  </div>`);

const ring = (frac) => {
  const r = 170;
  const c = 2 * Math.PI * r;
  return `<svg width="400" height="400" viewBox="0 0 400 400">
    <circle cx="200" cy="200" r="${r}" fill="none" stroke="#B9CBE3" stroke-width="30"/>
    <circle cx="200" cy="200" r="${r}" fill="none" stroke="#6A9BD8" stroke-width="30" stroke-linecap="round"
      stroke-dasharray="${c * frac} ${c}" transform="rotate(-90 200 200)"/>
    <circle cx="200" cy="200" r="${r + 16}" fill="none" stroke="#2F4A6D" stroke-width="3"/>
    <circle cx="200" cy="200" r="${r - 16}" fill="none" stroke="#2F4A6D" stroke-width="3"/>
  </svg>`;
};
const session = (phone, { rideOut = false } = {}) =>
  page(`
  <div class="top"><span></span><span></span></div>
  <div class="col" style="top:70px;">
    <div style="position:relative;width:400px;height:470px;">
      <div style="position:absolute;left:0;top:70px;">${ring(rideOut ? 0.17 : 0.75)}</div>
      ${b("sleep", { w: 170, style: "position:absolute;left:128px;top:-6px;" })}
      <div style="position:absolute;left:0;right:0;top:215px;text-align:center;">
        <div style="font-size:96px;line-height:1;">${rideOut ? "4:12" : "18:42"}</div>
        <div class="small" style="margin-top:10px;font-size:26px;">until 10:12 am</div>
      </div>
    </div>
    <div class="body" style="margin-top:8px;">for study</div>
  </div>
  <div class="col" style="bottom:56px;gap:26px;">
    ${devices(phone, { locked: true })}
    <span class="link">${rideOut ? "Ends in 5 min, ride it out" : "need a break?"}</span>
  </div>`);

const finish = (two) =>
  page(`
  <div class="col" style="top:70px;">
    ${b("happy", { w: 230, frame: 2 })}
    <div class="h1" style="margin-top:14px;">Locked in.</div>
    <div class="h2" style="margin-top:10px;">25 minutes for study</div>
    <div class="card" style="margin-top:30px;padding:18px 34px;min-width:460px;">
      ${
        two
          ? `<div class="body">Locked in on 2 devices</div><div class="small" style="margin-top:4px;">This PC and your phone, 25 min each</div>`
          : `<div class="body">This PC only</div><div class="link" style="margin-top:6px;text-decoration:underline;">Connect your phone</div>`
      }
    </div>
    <div class="small" style="margin-top:22px;font-size:24px;">3-day streak ✓ · L.White kept watch.</div>
  </div>
  <div class="col" style="bottom:70px;">
    <div class="btn">Done</div>
  </div>`);

const progress = () => {
  // Fake week, consistent: honest 75 + this PC only 25 = 100 min.
  const days = [["M", 25], ["T", 0], ["W", 25], ["T", 25], ["F", 25], ["S", 0], ["S", 0]];
  const max = 50;
  const bars = days
    .map(
      ([d, m], i) => `<div style="display:flex;flex-direction:column;align-items:center;gap:8px;width:60px;">
      <div style="height:180px;display:flex;align-items:flex-end;"><div style="width:38px;height:${Math.max(4, (m / max) * 180)}px;
        background:${i === 4 ? "#2F4A6D" : "rgb(47 74 109 / .35)"};border-radius:8px 9px 3px 3px;"></div></div>
      <span class="small">${d}</span></div>`
    )
    .join("");
  return page(`
  <div class="top"><span>home · plan · <u>progress</u> · blocks · friends</span>${gear}</div>
  <div style="position:absolute;left:120px;top:130px;width:520px;">
    <div class="h1">Honest minutes: 75</div>
    <p class="body" style="margin-top:12px;">Minutes when every connected device was locked.</p>
    <div class="h2" style="margin-top:34px;">This PC only: 25 min</div>
    <p class="body" style="margin-top:8px;">Your phone wasn't locked for these.</p>
    <p class="small" style="margin-top:34px;">3-day streak · 1 break left today</p>
  </div>
  <div class="card" style="position:absolute;left:720px;top:150px;width:440px;padding:26px 24px;">
    <div class="body" style="margin-bottom:12px;">This week · 100 min</div>
    <div style="display:flex;justify-content:space-between;">${bars}</div>
  </div>`);
};

const SCREENS = [
  ["connect-phone", "First run · Connect your phone (not connected)", connect("not-connected")],
  ["connect-phone-online", "First run · Connect your phone (phone online)", connect("online")],
  ["home-new", "Home · new user, phone not connected", home("not-connected")],
  ["home-online", "Home · phone online", home("online")],
  ["home-offline", "Home · phone offline", home("offline")],
  ["home-companion-out", "Home · desktop L.White is out, so the branch is empty", home("online", { companionOut: true })],
  ["session", "Session · both locked", session("online")],
  ["session-phone-offline", "Session · phone offline (no claim it's locked)", session("offline")],
  ["session-ride-out", "Session · last 5 minutes: ride it out (no break)", session("online", { rideOut: true })],
  ["finish-two", "Finish · locked in on 2 devices", finish(true)],
  ["finish-pc-only", "Finish · this PC only", finish(false)],
  ["progress", "Progress · honest minutes", progress()],
];

mkdirSync(out, { recursive: true });
const tmp = mkdtempSync(join(tmpdir(), "lockin-mock-"));
for (const { suffix, w, h, zoom } of SIZES) {
  for (const [name, , html] of SCREENS) {
    const file = join(tmp, `${name}${suffix}.html`);
    const sized = html
      .replace("__ZOOM__", String(zoom))
      .replace("__LW__", String(w / zoom))
      .replace("__LH__", String(h / zoom));
    writeFileSync(file, sized);
    execFileSync(browser, [
      "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files",
      "--force-device-scale-factor=1", `--window-size=${w},${h}`, "--virtual-time-budget=3000",
      `--screenshot=${join(out, `${name}${suffix}.png`)}`, pathToFileURL(file).href,
    ], { stdio: "ignore" });
    console.log("rendered", name + suffix);
  }
}

const figure = (name, title) =>
  `<figure><a href="${name}.png"><img src="${name}.png" alt="${title}"></a><figcaption>${title}<code>${name}.png</code></figcaption></figure>`;
const sections = SIZES.map(
  ({ suffix, w, h }) =>
    `<h2>${w} × ${h}${suffix ? " (minimum window)" : " (default window)"}</h2>\n<main>\n` +
    SCREENS.map(([name, title]) => figure(name + suffix, title)).join("\n") +
    "\n</main>"
).join("\n");
writeFileSync(
  join(out, "index.html"),
  `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Lock-In desktop 1.4 · redesign mockups</title>
<style>
 body{margin:0;font:15px/1.45 system-ui,"Segoe UI",sans-serif;color:#1f2a44;background:#f6f7fb}
 header{background:#fff;border-bottom:1px solid #e3e6ee;padding:16px 28px}
 h1{margin:0;font-size:19px} header p{margin:4px 0 0;color:#5b6478}
 h2{margin:24px 28px 0;font-size:16px;color:#5b6478}
 .badge{margin-left:8px;font-size:12px;background:#f5c64a;border-radius:999px;padding:3px 10px;vertical-align:middle}
 main{display:grid;grid-template-columns:repeat(auto-fill,minmax(380px,1fr));gap:22px;padding:16px 28px 30px}
 figure{margin:0;background:#fff;border:2px dashed #f0923b;border-radius:14px;overflow:hidden}
 img{display:block;width:100%;aspect-ratio:16/10;border-bottom:1px solid #e3e6ee}
 figcaption{padding:10px 14px 14px;font-weight:600} code{display:block;font:12px ui-monospace,Consolas,monospace;color:#2f5bd3;font-weight:400}
</style></head><body>
<header><h1>Lock-In desktop 1.4 · redesign<span class="badge">mockups · not built</span></h1>
<p>1280 × 800 (the app window's default) and 960 × 640 (its minimum: the same layout at 80%), notebook (light) theme, fake data. Spec: docs/redesign/1.4-DESKTOP-REDESIGN.md in the desktop repo. Rebuild: node docs/redesign/mockups/build.mjs</p></header>
${sections}
</body></html>`
);
console.log("wrote", join(out, "index.html"));
