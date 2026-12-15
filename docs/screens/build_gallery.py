"""Builds docs/screens/GALLERY.html: every screen of the Android app, grouped by flow, as a wireframe board.

    python docs/screens/build_gallery.py            # capture (Robolectric, fake data) and build
    python docs/screens/build_gallery.py --no-run   # rebuild the page from the images already in docs/screens/img
    python docs/screens/build_gallery.py --copy-to "C:/Users/me/Documents/LockIn-Screens"
    python docs/screens/build_gallery.py --release --copy-to "C:/Users/me/Documents/LockIn-Screens/release"

--release draws only what a release build shows (0.6 on, billing off, device status off, no developer rows; the lists
are in qa/GalleryRelease.kt) into docs/screens/release/.

The captures come from apps/android/app/src/test/java/com/lockin/android/qa/GalleryScreensTest.kt, which only runs when
apps/android/app/build/gallery-screens names an output folder. Each capture adds a line to shots.tsv there:
order, flow, id, config, title, source, note, files. Cut-off text goes to problems.txt.
"""
import argparse
import html
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
ANDROID = REPO / "apps" / "android"
IMG = HERE / "img"
RELEASE_FLOW_NOTES = {
    "Built": "The release build's 0.6 screens: billing off (no paywall), device status off (no laptop rows).",
    "Session": "Screens a release build still shares with 0.6: breaks, block screens, limits, the Plan and Progress tabs, the recap.",
    "Account": "Sign in, create an account, password reset and account deletion (billing off wording).",
    "Settings": "Settings with billing off (no Pro or Subscription row) and the licences.",
}
FLOWS = ["Built", "Redesign", "Session", "Paywall", "Account", "Settings"]
TESTS = ["com.lockin.android.qa.GalleryScreensTest", "com.lockin.android.qa.RedesignMockupsTest", "com.lockin.android.qa.Built06ScreensTest"]
# --redesign-only / --built-only: the test and the id prefix each redraws.
PARTS = {"redesign": ("com.lockin.android.qa.RedesignMockupsTest", "rd-"), "built": ("com.lockin.android.qa.Built06ScreensTest", "b6-")}
FLOW_NOTES = {
    "Built": "The 0.6 screens (the release UI): first run, Home, the session, the finish and the paywall, with fake data.",
    "Redesign": "0.6 redesign, phase 1: static mockups of docs/redesign/0.6-REDESIGN.md, not built. Everything below is the app as it is today.",
    "Session": "Plan and Progress, the break, the block screens and the weekly goal (Home, the session and the finish are under Built).",
    "Paywall": "Trial started, the trial reminder card and the can't-check screen (the paywall itself is under Built).",
    "Account": "Sign in, create an account (email or Google), password reset and account deletion.",
    "Settings": "Settings and the subscription screen.",
}


def run_captures(part: str | None = None, release: bool = False) -> None:
    if part:
        # Keep everything else; drop this part's images and lines and draw them again.
        prefix = PARTS[part][1]
        for f in IMG.glob(prefix + "*.png"):
            f.unlink()
        for name in ("shots.tsv", "problems.txt", "scrolls.txt"):
            p = IMG / name
            if p.exists():
                lines = p.read_text(encoding="utf-8").splitlines()
                keep = [l for l in lines if not (l.split("\t")[2] if name == "shots.tsv" else l).startswith(prefix)]
                p.write_text("".join(l + "\n" for l in keep), encoding="utf-8")
    else:
        if IMG.exists():
            shutil.rmtree(IMG)
        IMG.mkdir(parents=True)
    marker = ANDROID / "app" / "build" / "gallery-screens"
    marker.parent.mkdir(parents=True, exist_ok=True)
    marker.write_text(str(IMG).replace("\\", "/"))
    release_marker = ANDROID / "app" / "build" / "gallery-release"
    if release:
        release_marker.write_text("release")
    else:
        release_marker.unlink(missing_ok=True)
    gradlew = ANDROID / ("gradlew.bat" if sys.platform == "win32" else "gradlew")
    try:
        subprocess.run(
            [str(gradlew), "testDebugUnitTest", *[a for t in ([PARTS[part][0]] if part else TESTS) for a in ("--tests", t)],
             "--console=plain", "-q", "--rerun"],
            cwd=ANDROID, check=True,
        )
    finally:
        marker.unlink(missing_ok=True)
        release_marker.unlink(missing_ok=True)


def read_shots():
    shots = {}
    for line in (IMG / "shots.tsv").read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        order, flow, sid, config, title, source, note, files = line.split("\t")
        s = shots.setdefault(sid, {"order": int(order), "flow": flow, "id": sid, "title": title, "source": source,
                                   "note": note, "files": {}})
        s["files"][config] = files.split(",")
    return sorted(shots.values(), key=lambda s: s["order"])


def read_problems():
    p = IMG / "problems.txt"
    out = {}
    if p.exists():
        for line in p.read_text(encoding="utf-8").splitlines():
            # The pickers' "✓" glyph reports a height overflow in its fixed 1-character box but draws whole: not shown.
            if line.strip() and '"✓"' not in line:
                name = line.split(":", 1)[0]
                out.setdefault(name.split("--")[0], []).append(line)
    return out


def esc(s: str) -> str:
    return html.escape(s, quote=True)


def build(shots, problems) -> str:
    total = len(shots)
    images = sum(len(f) for s in shots for f in s["files"].values())
    nav = " ".join(f'<a href="#{f}">{f} <span>{sum(1 for s in shots if s["flow"] == f)}</span></a>' for f in FLOWS)
    sections = []
    for flow in FLOWS:
        cards = []
        for s in (x for x in shots if x["flow"] == flow):
            n = s["order"] + 1
            main = s["files"].get("360-1.0", [])
            if not main:
                continue
            extra = []
            if len(main) > 1:
                extra.append(("scrolled to end", main[1]))
            for f in s["files"].get("360-1.3", []):
                extra.append(("text 1.3" + (" · end" if f.endswith("--end.png") else ""), f))
            # Real phone densities, full size: "411 dp · 2.625x", "360 dp · 3.0x".
            for config, files in s["files"].items():
                if config in ("360-1.0", "360-1.3"):
                    continue
                dp, d = config.split("-")
                for f in files:
                    extra.append((f"{dp} dp · {d}x", f))
            chips = "".join(
                f'<button class="chip" data-src="img/{esc(f)}" data-cap="{esc(s["title"])} — {esc(label)}">{esc(label)}</button>'
                for label, f in extra
            )
            warn = ""
            if s["id"] in problems:
                tip = esc("\n".join(problems[s["id"]]))
                warn = f'<div class="warn" title="{tip}">⚠ text cut off ({len(problems[s["id"]])})</div>'
            cards.append(f"""
      <figure class="card" id="{esc(s["id"])}">
        <button class="thumb" data-src="img/{esc(main[0])}" data-cap="{esc(s["title"])}">
          <img loading="lazy" src="img/{esc(main[0])}" alt="{esc(s["title"])}">
        </button>
        <figcaption>
          <div class="num">{n:02d}</div>
          <h3>{esc(s["title"])}</h3>
          <code>{esc(s["source"])}</code>
          <p>{esc(s["note"])}</p>
          {warn}
          <div class="chips">{chips}</div>
        </figcaption>
      </figure>""")
        sections.append(f"""
  <section id="{flow}"{' class="mock"' if flow == "Redesign" else ""}>
    <h2>{flow}</h2>
    <p class="flow-note">{esc(FLOW_NOTES[flow])}</p>
    <div class="grid">{"".join(cards)}
    </div>
  </section>""")
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Lock-In Android · screen gallery</title>
<style>
  :root {{ --ink:#1f2a44; --muted:#5b6478; --line:#e3e6ee; --bg:#f6f7fb; --accent:#2f5bd3; --warn:#b4471b; }}
  * {{ box-sizing:border-box; }}
  body {{ margin:0; font:15px/1.45 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; color:var(--ink); background:var(--bg); }}
  header {{ position:sticky; top:0; z-index:5; background:#fff; border-bottom:1px solid var(--line); padding:14px 28px; display:flex; flex-wrap:wrap; gap:8px 24px; align-items:baseline; }}
  header h1 {{ font-size:18px; margin:0; }}
  header .meta {{ color:var(--muted); font-size:13px; }}
  header nav {{ display:flex; gap:6px; flex-wrap:wrap; margin-left:auto; }}
  header nav a {{ text-decoration:none; color:var(--ink); border:1px solid var(--line); border-radius:999px; padding:4px 12px; font-size:13px; }}
  header nav a span {{ color:var(--muted); font-variant-numeric:tabular-nums; }}
  header nav a:hover {{ border-color:var(--accent); color:var(--accent); }}
  main {{ padding:8px 28px 60px; }}
  section {{ scroll-margin-top:70px; }}
  h2 {{ margin:32px 0 2px; font-size:22px; }}
  .flow-note {{ margin:0 0 16px; color:var(--muted); }}
  .grid {{ display:grid; grid-template-columns:repeat(auto-fill, minmax(220px, 1fr)); gap:22px; }}
  section.mock h2::after {{ content:"mockups · not built"; margin-left:10px; font-size:12px; vertical-align:middle; background:#f5c64a; border-radius:999px; padding:3px 10px; }}
  section.mock .card {{ border:2px dashed #f0923b; }}
  .card {{ margin:0; background:#fff; border:1px solid var(--line); border-radius:14px; overflow:hidden; display:flex; flex-direction:column; }}
  .thumb {{ all:unset; cursor:zoom-in; display:block; background:#eef0f5; padding:14px 14px 0; }}
  .thumb img {{ display:block; width:100%; aspect-ratio:360/740; object-fit:cover; object-position:top; border-radius:10px 10px 0 0; box-shadow:0 0 0 1px rgba(0,0,0,.08); }}
  .thumb:focus-visible {{ outline:3px solid var(--accent); }}
  figcaption {{ padding:10px 14px 14px; position:relative; }}
  .num {{ position:absolute; right:14px; top:11px; color:var(--muted); font-size:12px; font-variant-numeric:tabular-nums; }}
  h3 {{ margin:0 28px 4px 0; font-size:15px; line-height:1.3; }}
  code {{ display:block; font:12px/1.4 ui-monospace, Consolas, monospace; color:var(--accent); word-break:break-word; }}
  figcaption p {{ margin:6px 0 0; font-size:13px; color:var(--muted); }}
  .warn {{ margin-top:8px; color:var(--warn); font-size:12px; font-weight:600; cursor:help; }}
  .chips {{ display:flex; flex-wrap:wrap; gap:6px; margin-top:8px; }}
  .chip {{ font:12px system-ui, sans-serif; border:1px solid var(--line); background:#fff; border-radius:999px; padding:3px 10px; cursor:zoom-in; color:var(--ink); }}
  .chip:hover {{ border-color:var(--accent); color:var(--accent); }}
  #lb {{ position:fixed; inset:0; background:rgba(15,20,35,.88); display:none; align-items:center; justify-content:center; z-index:10; flex-direction:column; gap:10px; }}
  #lb.open {{ display:flex; }}
  #lb img {{ max-height:calc(100vh - 80px); max-width:92vw; border-radius:12px; background:#fff; }}
  #lb .cap {{ color:#fff; font-size:14px; }}
  #lb button {{ position:absolute; top:50%; transform:translateY(-50%); background:rgba(255,255,255,.12); color:#fff; border:0; font-size:28px; width:48px; height:64px; border-radius:10px; cursor:pointer; }}
  #lb .prev {{ left:18px; }} #lb .next {{ right:18px; }}
  #lb .close {{ top:24px; right:18px; transform:none; height:48px; font-size:22px; }}
</style>
</head>
<body>
<header>
  <h1>Lock-In Android · screen gallery</h1>
  <span class="meta">{total} screens &amp; states · {images} images · 360 dp phone, text 1.0 (key screens also at 1.3) · light theme · fake data</span>
  <nav>{nav}</nav>
</header>
<main>{"".join(sections)}
</main>
<div id="lb" role="dialog" aria-modal="true" aria-label="Enlarged screen">
  <img alt="">
  <div class="cap"></div>
  <button class="prev" aria-label="Previous">‹</button>
  <button class="next" aria-label="Next">›</button>
  <button class="close" aria-label="Close">✕</button>
</div>
<script>
  const items = [...document.querySelectorAll('[data-src]')];
  const lb = document.getElementById('lb'), img = lb.querySelector('img'), cap = lb.querySelector('.cap');
  let at = 0;
  function show(i) {{
    at = (i + items.length) % items.length;
    img.src = items[at].dataset.src; img.alt = items[at].dataset.cap; cap.textContent = items[at].dataset.cap;
    lb.classList.add('open');
  }}
  items.forEach((el, i) => el.addEventListener('click', () => show(i)));
  lb.querySelector('.prev').onclick = e => {{ e.stopPropagation(); show(at - 1); }};
  lb.querySelector('.next').onclick = e => {{ e.stopPropagation(); show(at + 1); }};
  lb.querySelector('.close').onclick = () => lb.classList.remove('open');
  lb.addEventListener('click', e => {{ if (e.target === lb) lb.classList.remove('open'); }});
  document.addEventListener('keydown', e => {{
    if (!lb.classList.contains('open')) return;
    if (e.key === 'Escape') lb.classList.remove('open');
    if (e.key === 'ArrowRight') show(at + 1);
    if (e.key === 'ArrowLeft') show(at - 1);
  }});
</script>
</body>
</html>
"""


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--no-run", action="store_true", help="build from the images already captured")
    ap.add_argument("--redesign-only", action="store_true", help="draw only the redesign mockups again")
    ap.add_argument("--built-only", action="store_true", help="draw only the 0.6 built screens again")
    ap.add_argument("--release", action="store_true", help="the release build's screens only, into docs/screens/release")
    ap.add_argument("--copy-to", help="also copy GALLERY.html, flow.md and img/ to this folder")
    args = ap.parse_args()
    global IMG, HERE_OUT, TESTS
    HERE_OUT = HERE
    if args.release:
        HERE_OUT = HERE / "release"
        IMG = HERE_OUT / "img"
        TESTS = [t for t in TESTS if not t.endswith("RedesignMockupsTest")]
        FLOWS[:] = [f for f in FLOWS if f in RELEASE_FLOW_NOTES]
        FLOW_NOTES.clear()
        FLOW_NOTES.update(RELEASE_FLOW_NOTES)
    if not args.no_run:
        run_captures("redesign" if args.redesign_only else "built" if args.built_only else None, release=args.release)
    shots = read_shots()
    problems = read_problems()
    page = HERE_OUT / "GALLERY.html"
    page.write_text(build(shots, problems), encoding="utf-8")
    print(f"{len(shots)} screens, {sum(len(f) for s in shots for f in s['files'].values())} images -> {page}")
    print(f"cut-off text: {sum(len(v) for v in problems.values())} line(s) in {len(problems)} screen(s)")
    if args.copy_to:
        dest = Path(args.copy_to)
        dest.mkdir(parents=True, exist_ok=True)
        shutil.copy2(page, dest / "GALLERY.html")
        if not args.release and (HERE / "flow.md").exists():
            shutil.copy2(HERE / "flow.md", dest / "flow.md")
        if (dest / "img").exists():
            shutil.rmtree(dest / "img")
        shutil.copytree(IMG, dest / "img", ignore=shutil.ignore_patterns("*.tsv", "*.txt"))
        print(f"copied to {dest}")


if __name__ == "__main__":
    main()
