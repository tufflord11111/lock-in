# Lock-In 1.3.2: release checklist (security gates)

Run from the repo root on the release commit. Every step must pass before tagging. Never paste secret values into
this file, a terminal you share, or a log: these checks only report whether something exists.

## 1. Dependency audits

- [ ] **Rust:** `cargo audit` in `apps/desktop/src-tauri` (it fetches the advisory DB first). Every vulnerability is
      either fixed, or checked as not compiled for Windows with
      `cargo tree -i <crate>@<version> --target x86_64-pc-windows-msvc` ("nothing to print"). Note each one left in
      the release notes for the team. At 1.3.2 start: `quick-xml 0.38.4` (RUSTSEC-2026-0194/0195) and `rkyv 0.7.46`
      (RUSTSEC-2026-0235) are in `Cargo.lock` but not built for Windows.
- [ ] **JavaScript:** `pnpm audit --prod`. Every high or critical is either fixed, or shown absent from what ships
      (grep the built `apps/web/dist` and `apps/extension/dist` for the package). At 1.3.2 start all of them were in
      Firebase's Node-only dependencies (`websocket-driver` via `faye-websocket`, `@grpc/grpc-js` via Firestore),
      which no bundle contains.

## 2. No secrets in what ships

After the release builds, from the repo root:

```powershell
Get-ChildItem apps\web\dist, apps\extension\dist -Recurse -File | Select-String -Pattern 'TAURI_SIGNING','PRIVATE_KEY','KEY_PASSWORD','secret key' -List | Select-Object Path
```

- [ ] No output. (`__TAURI_INTERNALS__`, `__TAURI_IPC__` and similar runtime globals are expected; they are not
      matched by these patterns.)
- [ ] `node scripts/check-release-exe.mjs` passes on the NSIS and the Store exe (no `DEV_MODE`, no
      `DEV_EXTENSION_ID`).
- [ ] The same patterns are absent from the exes: `Select-String -Path <exe> -Pattern 'TAURI_SIGNING','KEY_PASSWORD' -List` prints nothing.

## 3. Rules tests (emulator only)

- [ ] `npm test` in `apps/firebase-rules-tests`: structure, rules, B2, Phase B and research suites, every one
      "N/N … behaved as expected" (and "state ok" where printed). If the emulator says a port is taken, find what holds
      9000/4400 before rerunning; never treat that as a pass.
- [ ] `apps/web` unit tests (`pnpm --filter @lock-in/web test`), extension tests (`npm test` in `apps/extension`),
      `cargo test`, `pnpm typecheck`.

## 4. Before ANY rules deploy

- [ ] **Back up the live rules first.** Read-only: `firebase database:get /.settings/rules` (project
      `synchrofocus-ac0f2`) or the console's rules export, saved to `C:\dev\lockin-rules-backups\` with the date and
      time in the name.
- [ ] **Diff repo rules vs LIVE rules** (compare as JSON, ignoring formatting). Every difference must be one this
      release intends; anything else means someone changed the live rules by hand, so stop and find out why.
- [ ] The rules tests in step 3 ran on exactly the file being deployed.
- [ ] Deploy only `database` (`firebase deploy --only database`), only with the owner's OK for this release, and
      save the post-deploy rules as `…-after.rules.json` next to the backup.
