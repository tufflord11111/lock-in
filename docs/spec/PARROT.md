# The parrot: choreography and sprite data

Source of truth in code: `apps/android/app/src/main/java/com/lockin/android/parrot/Choreo.kt` (what plays when),
`apps/android/app/src/main/java/com/lockin/android/parrot/ParrotHosts.kt` (how it is drawn, still frames),
`apps/android/app/src/main/java/com/lockin/android/parrot/ParrotAssets.kt` (loading) and the sheet manifest
`apps/android/app/src/main/assets/parrot/parrot@2x.json`. `SpecSyncTest` fails if either table below drifts from
the manifest or from `Choreo`.

## Assets

- `parrot@2x.png`: the bird, 4032 × 5472 px, 102 frames; cell 336 × 304 px at 2x, baseline 243.2
  (the feet line, px from the cell top).
- `parrot@2x.json`: frame rects (`frames[]`), rows (`meta.frameTags`), and per-row helper data: `eyes`, `head`,
  `feetBottom`, `contact`, `walkSpeed`, `loops` (`pet` loops frames 2–3 while held).
- `parrot-grip@2x.png`: same layout; the branch's front face under the toes, drawn **over** the bird when perched.
- `branch@2x.png` (324 × 164 px) and `branch-shadow@2x.png`: the perch, rounded at both ends.
- Only the 2x set ships; it is drawn scaled to the screen.

## Rows (from `meta.frameTags`)

| Row | Frames | Count | fps | Plays |
|---|---|---|---|---|
| `idle` | 0–3 | 4 | 6 | loop |
| `idle_blink` | 4–6 | 3 | 12 | once |
| `idle_preen` | 7–14 | 8 | 8 | once |
| `walk` | 15–22 | 8 | 10 | loop |
| `takeoff` | 23–27 | 5 | 12 | once |
| `fly` | 28–33 | 6 | 12 | loop |
| `land` | 34–38 | 5 | 12 | once |
| `perch` | 39–42 | 4 | 4 | loop |
| `sleep` | 43–46 | 4 | 2 | loop |
| `talk` | 47–52 | 6 | 8 | loop |
| `drag` | 53–56 | 4 | 8 | loop |
| `wake` | 57–61 | 5 | 10 | once |
| `peck` | 62–67 | 6 | 10 | once |
| `happy` | 68–75 | 8 | 10 | once |
| `sad` | 76–81 | 6 | 6 | loop |
| `yawn` | 82–89 | 8 | 8 | once |
| `droopy_idle` | 90–95 | 6 | 4 | loop |
| `pet` | 96–101 | 6 | 6 | once |

"once" rows play through and stop on their last frame (or hand over to the next row); "loop" rows repeat.

## Choreography (`Choreo.act`)

Each moment plays its intro rows once, in order, then its base row (a looping row loops; a one-shot repeats after
a rest). With "reduce motion" on, frame 0 of the still row is shown and nothing plays.

| Moment | Intro (once, in order) | Then | Still (reduce motion) |
|---|---|---|---|
| `SessionStart` | `wake` → `takeoff` → `fly` → `land` → `yawn` | `sleep` | `sleep` |
| `Session` | — | `sleep` | `sleep` |
| `CameBack` | `happy` | `sleep` | `happy` |
| `Block` | — | `talk` | `talk` |
| `BailSheet` | — | `sad` | `sad` |
| `Fuse` | — | `droopy_idle` | `droopy_idle` |
| `Finish` | `wake` → `happy` → `takeoff` → `fly` → `land` | `idle` | `happy` |
| `Agreed` | `happy` | `idle` | `happy` |
| `RingStart` | `takeoff` → `fly` → `land` | `sleep` | `sleep` |
| `AfterBreak` | — | `droopy_idle` | `droopy_idle` |

Where each moment is used:
- `SessionStart`: the session screen within 8 s (`Choreo.JUST_MS`) of "Lock in": wakes, flies over, lands, yawns,
  sleeps. `Session`: the session screen any other time: asleep, no blinks (a blink looks like waking).
- `CameBack`: the session screen within 8 s of "Keep going" on a break: one happy hop, then asleep.
- `Block`: the block screen over a blocked app: it talks.
- `BailSheet`: the "Take a 5-minute break?" sheet: sad. `Fuse`: the break screen (orange ring): droopy.
- `Finish`: a completed session's finish screen: wakes, hops, flies a lap, lands, then sits awake.
- `Agreed`: "Make it official" once "Hold to commit" is held: one happy hop.
- `RingStart` (0.6): the session screen within 8 s of "Lock in": takes off, flies in, lands on top of the timer ring,
  sleeps. With reduce motion: no flight, the sleeping bird fades in where it lands. `AfterBreak` (0.6): the finish
  screen after a break: droopy, and no guilt line.
- Front-facing rows (`droopy_idle`, `sad`, `yawn`) hang the red tail straight down in front of the feet. On the
  branch the bird is drawn only down to the branch's top (`meta.baseline`), so the tail sits behind the branch, not
  over it like a bib; off the branch the whole cell is drawn (`FRONT_FACING_ROWS`, `ParrotCoreTest`).
- Home: he stands in the middle of a longer branch (`HomeParrot`): `idle` with fidgets (`idle_blink`, `idle_preen`, `peck`) every few seconds; it can be petted
  (`pet`, held: loops frames 2–3).

## Drawing on the branch (`meta.branch`)

The branch stands free: both ends are rounded, so it looks whole wherever it is placed, centred or running off
the right edge (no straight cut ever shows; `GoalParrotFitTest`). The perched bird faces left, into the screen,
so its cell is drawn **mirrored**. Every x below is in the mirrored cell.

- Cell left = branch left + perchX (151) − birdFeetX (154).
- Cell top = branch top + round(perchY (49) − baseline) + rowDy[row] (0 for rows not listed).
- rowDy: `idle` 0, `idle_preen` -3, `takeoff` -2, `land` -2, `perch` 0, `sleep` 5, `talk` -2, `wake` 4, `happy` -1, `pet` -2.
- Draw order: branch; shadow at (85, 30) in branch px; the bird (mirrored); the grip
  cell for the same frame, placed exactly like the bird cell.
- On the ground (no branch), leave the grip out.

## L.White's moves (0.6)

The parrot is called L.White (`ParrotName.NAME`), the same for everyone. Host: `parrot/LWhite06.kt`; player:
`ParrotPlayer.once`, `hold`, `release`.

| Gesture | What it plays | Reduce motion |
|---|---|---|
| Tap | the short pet (`pet`, its loop stretch twice) and one heart | one heart fades in and out; no frames |
| Press, hold and rub | after the long-press time: he hops up (at most 72 dp) so his face sits just above the finger, the finger on his back; `pet` runs into its loop stretch (eyes shut, leaning in) and loops it while the finger stays down (`ParrotPlayer.petHold`); hearts rise above his head as he is rubbed, one at a time; the finger up, he comes straight down on the branch (180 ms), stands enjoying it 0.8 s, and the rest of `pet` plays (`petRelease`) | he lifts at once; hearts only fade |
| Drag | `drag` looping while held; the bird leaves the branch (no grip, the branch stays) and follows the finger every frame (an offset read only in `graphicsLayer`), kept inside `LocalParrotArea`: on Home between the header and the Lock in button, elsewhere below the status bar and 96 dp above the navigation bar | the still frame moves with the finger |
| Let go, anywhere | `fly` looping while he flies back to his own place on that screen (250–700 ms by distance), then `land` once, then the base row | he is back in place at once |

However he was touched or sent walking, he ends on the branch in the picture he rests in: a new touch cancels what
the last one left unfinished (`HomeParrotTest`).

Off the branch he always stands on a real surface, his feet placed with `lwhiteStand()` (`LWhiteStand`): the session
screen's timer ring (sleeping on its outer edge), Sunday's bar on the paywall's week in both Without (sad) and With
(happy), the laptop's lid on Connect your laptop. No surface, no bird. Front-facing rows keep the tail behind the
surface there too.

### He says one line (Home)

Each time the app opens (`AppOpens`: cold start, or back after 5 minutes or more), once, never during a session and never
with "Show the parrot" off. Host `parrot/HomeParrot.kt`, timing `SpeechWalk`, words `ParrotLines` (SCREENS.md, Home). Signed in, he
waits up to 3.5 s for the Pack's answer first; without one he says the next line that fits.

1. 0.6 s at rest, then `walk` to the left at the art's own speed (`meta.walkSpeed`), facing left, until his tail is at
   the screen's edge. The branch's plain stretch is drawn 60 px longer so there is bark under him.
2. He turns to face right and the bubble shows on the right for 5 s, its tail at his beak: `talk` for 2.4 s, then `idle`.
3. `walk` back to the middle, facing right; there he turns left again and is the usual L.White.

From 1 to 3 he can't be dragged or petted. Away from the middle the grip layer is left out (it holds a piece of this
branch's bark) and his feet stand 7 px higher, on top of the bark. Reduce motion: no walk and no turn; the bubble shows
above him for the same 5 s. The bubble is a polite live region. Tests: `HomeParrotTest`.

Nothing is remembered: he never stays where he was dropped and never gets a second branch. At rest on the branch the
branch, shadow, bird and grip draw in one canvas, one scale. Session start: `RingStart`. Session end: `Finish` (wake, happy, fly back).
After a break: `AfterBreak`.

