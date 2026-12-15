"""Draws every Onboarding V2 screen (Robolectric, made-up answers, 360 dp, text 1.0 and 1.3) into a folder, with an
index.html beside the pictures:

    python docs/screens/build_onboarding_v2.py "C:/Users/me/Documents/LockIn-Screens/onboarding-v2"

Phase 2's screens (Home, Plan, You) the same way, with "phase2" as a second argument; Phase 3's (the Pack) with "phase3".

The screens are listed in apps/android/app/src/test/java/com/lockin/android/qa/OnboardingV2Shots.kt, Phase2Shots.kt and Phase3Shots.kt. Only this script's
own files in the folder are replaced (*.png, shots.tsv, problems.txt, index.html).
"""
import html
import subprocess
import sys
from pathlib import Path

ANDROID = Path(__file__).resolve().parent.parent.parent / "apps" / "android"


def main() -> None:
    out = Path(sys.argv[1]).resolve()
    which = sys.argv[2] if len(sys.argv) > 2 else "onboarding-v2"
    title = {"onboarding-v2": "Onboarding V2", "phase2": "Phase 2", "phase3": "Phase 3"}[which]
    out.mkdir(parents=True, exist_ok=True)
    for f in [*out.glob("[0-9][0-9]-*--*.png"), *(out / n for n in ("shots.tsv", "problems.txt", "index.html"))]:
        f.unlink(missing_ok=True)
    marker = ANDROID / "app" / "build" / f"{which}-screens"
    marker.parent.mkdir(parents=True, exist_ok=True)
    marker.write_text(out.as_posix())
    try:
        subprocess.run(
            [str(ANDROID / ("gradlew.bat" if sys.platform == "win32" else "gradlew")), "testDebugUnitTest",
             "--tests", "com.lockin.android.qa.OnboardingV2GalleryTest", "--console=plain", "-q", "--rerun"],
            cwd=ANDROID, check=True,
        )
    finally:
        marker.unlink(missing_ok=True)
    rows = sorted(line.split("\t") for line in (out / "shots.tsv").read_text(encoding="utf-8").splitlines())
    cards = "".join(
        f'<figure><a href="{name}"><img loading="lazy" src="{name}" alt="{html.escape(title)}"></a>'
        f"<figcaption><b>{html.escape(title)}</b> · text {scale}<br>{html.escape(note)}</figcaption></figure>"
        for name, title, scale, note in rows
    )
    (out / "index.html").write_text(
        f'<!DOCTYPE html><html lang="en"><meta charset="utf-8"><title>Lock-In · {title}</title>'
        "<style>body{font:14px/1.45 system-ui;margin:24px;background:#f6f7fb;color:#1f2a44}"
        "main{display:grid;grid-template-columns:repeat(auto-fill,minmax(240px,1fr));gap:20px}"
        "figure{margin:0;background:#fff;border:1px solid #e3e6ee;border-radius:12px;overflow:hidden}"
        "img{width:100%;display:block}figcaption{padding:10px 12px}</style>"
        f"<h1>Lock-In Android · {title}</h1><p>{len(rows)} pictures, 360 dp, made-up data.</p><main>{cards}</main></html>",
        encoding="utf-8",
    )
    problems = out / "problems.txt"
    print(f"{len(rows)} pictures in {out}; cut-off lines: {len(problems.read_text(encoding='utf-8').splitlines()) if problems.exists() else 0}")


if __name__ == "__main__":
    main()
