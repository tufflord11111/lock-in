# Lock-In 1.3.2: test results

Release steps from [RELEASE_STEPS.md](RELEASE_STEPS.md). Builds are in `C:\dev\parrot-builds\1.3.2\`.

## Builds under test

The desktop was built from `ffe946b`. Later commits on `release-1.3.2` change only `docs/`.

| Build | File | Bytes | SHA256 |
|---|---|---|---|
| NSIS release | `Lock-In_1.3.2_x64-setup.exe` | 12,742,029 | `f432924b34e8578e75f12b4384b09b4086af5f351fb68845365f377b92d2c4b6` |
| Updater signature | `Lock-In_1.3.2_x64-setup.exe.sig` | 416 | `e3b37da1bd584237d8174fa96b115cb74fce186ec48472c2640e386b5c60e943` |
| Updater manifest | `latest.json` (final notes) | 1,300 | `f6fee982795cd1bd9633be619f5da92f788c56f3fe39ef85a9860964aafa5dd2` |
| Release exe | `app.exe` (ProductVersion 1.3.2) | 23,604,224 | `b59180210cd4d9302f9bb4dc2d25dc28277a21becb9387df76e8f7068a12c0ef` |
| Web Guard | `lock-in-extension-v1.3.2.zip` (16 entries, `/` paths) | 85,278 | `4bdff1abd157843b3bea250cfc85750d9e41b05e275ac12095cacbb2ca77198b` |

## Release steps

| Step | What | Result |
|---|---|---|
| 0.2 | Suites and typecheck | PASS: Rust 258 passed (1 ignored), Web Guard 72, web 471, `pnpm typecheck` clean. |
| 0.3 | Audits and rules tests | PASS. `cargo audit`: only quick-xml 0.38.4 (RUSTSEC-2026-0194/0195) and rkyv 0.7.46 (RUSTSEC-2026-0235), none built for Windows (`cargo tree --target x86_64-pc-windows-msvc`: nothing to print). `pnpm audit --prod`: 1 critical, 6 high, 1 low, all in Firebase's Node-only dependencies (`websocket-driver`, `@grpc/grpc-js`), absent from `apps/extension/dist`. Emulator rules suites: structure 17/17, rules 105/105, B2 116/116, Phase B 67/67, research 35/35, caps 17/17. |
| 0.4 | Live rules = lock-in-android `rules-2026-12-03` | PASS (2026-12-05). The live readback equals the tag's `database.rules.json` plus the trailing newline the CLI writes. Saved as `C:\dev\lockin-rules-backups\live-20261205-014204-check-1.3.2.rules.json`. Nothing deployed. |
| 1.1–1.2 | Web Guard build and zip | PASS. manifest 1.3.2, same 16 files as 1.3.1's zip, permissions unchanged. Secrets grep on `dist` empty. |
| 1.3–1.4 | Chrome Web Store | Web Guard 1.3.2 live. |
| 2.1 | NSIS build and sign | Built (the founder), 2026-12-05 11:17. `check-release-exe` ok on `app.exe`. |
| 2.2–2.3 | latest.json and signature | PASS. Verifier: key id 0DB322BC512E782C, signature and trusted comment verify, latest.json matches. Version 1.3.2, URL `…/releases/download/v1.3.2/Lock-In_1.3.2_x64-setup.exe`, pub_date 2026-12-05T03:17:58Z. Secrets grep (`TAURI_SIGNING`, `KEY_PASSWORD`) empty on the installer and `app.exe`. |
| 2.4 | Install over 1.3.1 on the test laptop | PASS (the founder, 2026-12-05). 1.3.2 installed over the 1.3.1 direct install. `ui-events.log` 2026-12-05T06:06:51Z: `lockdown-start` with `gap=none`. |

## Notes

- **Google sign-in with YouTube blocked:** with Web Guard 1.3.2 on the test account and a session blocking tiktok.com and youtube.com, a Google sign-in showed the block page.
  - The cause is the sign-in step through `accounts.youtube.com/accounts/`. Web Guard 1.3.1 builds the same rules and blocks it too.
  - Planned for 1.3.3: [../1.3.3/PLAN.md](../1.3.3/PLAN.md).
