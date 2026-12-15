# Lock-In design tokens (Notebook theme)

Platform-neutral. Source of truth in code: `apps/android/app/src/main/java/com/lockin/android/ui/theme/Notebook.kt`
(colours, type), `apps/android/app/src/main/java/com/lockin/android/ui/Components.kt` (shapes, sizes) and
`apps/android/app/src/main/java/com/lockin/android/ui/Motion.kt` (motion). The web/desktop theme it came from is
`apps/web/src/theme/tokens.css`. `SpecSyncTest` fails if a colour below drifts from `Ink`.

Units: **pt on iOS = dp on Android**; text sizes in sp map to iOS points scaled by Dynamic Type.

## Colours (`Ink`)

| Token | Hex | Used for |
|---|---|---|
| `paper` | #FBF7EA | screen background (with the grid) |
| `grid` | #386A9BD8 | the notebook grid lines over paper (primary at 22 % alpha) |
| `ink` | #2F4A6D | body text, headings, every outline (cards, buttons, rings) |
| `card` | #FFFFFF | cards, sheets, unselected tiles |
| `primary` | #6A9BD8 | primary button fill, the session ring, progress bars. Never text (2.7:1 on paper) |
| `onPrimary` | #1F3149 | text on a primary fill (4.6:1) |
| `accent` | #F5C64A | selected tiles/chips, today's bar, stickers |
| `secondary` | #5A6F8A | secondary text (4.8:1 on paper) |
| `label` | #4A6FA0 | small labels and text links (4.8:1 on paper) |
| `line` | #B9CBE3 | disabled button fill, dividers |
| `pink` | #F7A8B8 | alternate sticker fill |
| `red` | #E8503A | warnings as fills/icons only (never body text: 3.5:1) |
| `orange` | #F0923B | the break (fuse) ring. Fill only |

Contrast rules (checked by `A11yContrastTest`): body text ≥ 4.5:1 on its fill; text ≥ 24 pt may be 3:1. Every
pair the app uses as text passes 4.5:1 (lowest: `secondary`/`label` on `paper`, 4.8:1).

There is no dark theme in 0.6: the app draws the Notebook theme in both system modes. Only the home-screen widget
has a night palette (`apps/android/app/src/main/res/values-night/colors.xml`): card #1F2A3A, text #FBF7EA,
secondary #C9D6E8, label #9DBBE3, accent #F5C64A, primary #6A9BD8, on-primary #1F2A3A, outline #B9CBE3,
dot off #4A5A70.

## Type (`NotebookText`)

Fonts: **Patrick Hand** (Regular) for everything people read; **Nunito** variable (700/800) for small labels.

| Style | Font | Size / line height | Colour |
|---|---|---|---|
| `h1` | Patrick Hand | 34 / 38 | ink |
| `big` (countdowns) | Patrick Hand | 56 / 60 | ink |
| `body` | Patrick Hand | 21 / 27 | ink |
| `secondary` | Patrick Hand | 19 / 24 | secondary |
| `button` | Patrick Hand | 22 / 26 | (onPrimary on primary, ink otherwise) |
| `label` | Nunito ExtraBold | 12, letter-spacing 0.02 em, no uppercase | label |

Text scales with the system setting. Every 0.6 screen is checked at 1.3× on a 320 × 568 pt screen
(`A11yAuditUiTest`): nothing clipped, nothing past the edges.

## Shape and size

- Card: corners 14 / 16 / 13 / 17 (top-start, top-end, bottom-end, bottom-start: deliberately uneven), border 2.5 in
  `ink`, padding 20, children 6 apart.
- Primary and secondary buttons: pill (fully round), min height 56, padding 24 × 12, border 2.5.
- Text link: min height 48, 8 horizontal padding.
- Every tappable thing: at least 48 × 48.
- Ring (session / break): stroke 18, two 2.5 `ink` outlines (outer and inner edge).
- Screen (first-run and billing pages): padding 22 left/right, 16 top; content items 16 apart; the bottom button
  area 10 apart with 16 below (`apps/android/app/src/main/java/com/lockin/android/onboarding/FirstRun.kt` `Page`).
- Session and break screens on a short screen (height under 720) or with text at 1.3×+: a smaller ring (204), the
  parrot beside it only if it fits whole (`apps/android/app/src/main/java/com/lockin/android/main/SessionScreen.kt`).

## Motion (`Motion`, `MotionSpec`)

| Motion | Normal | "Reduce motion" on |
|---|---|---|
| Press | scale 0.96 over 120 ms | none |
| Arrive (screen parts) | fade + 8 rise over 220 ms, fast-out-slow-in; cards 40 ms apart | 120 ms fade, no rise, no stagger |
| Count up (numbers) | 0 → value over 900 ms, overshoot easing cubic-bezier(0.34, 1.56, 0.64, 1) | the value at once |
| Pop (rewards) | from 0.6 scale with the overshoot, 320 ms | 120 ms fade, no scale |
| Parrot | its sprite rows (PARROT.md) | one still frame, no sequence |

"Reduce motion" is the system setting (Android: animator duration scale 0; iOS: `UIAccessibility.isReduceMotionEnabled`).
The 120 ms fade runs even then (a fade is not motion).
