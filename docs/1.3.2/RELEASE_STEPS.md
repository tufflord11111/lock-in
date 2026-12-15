# Lock-In 1.3.2: release steps

The exact order for shipping 1.3.2. Each step is marked:

- **[CLAUDE CODE]**: Claude Code runs it. Anything that leaves this PC (push, tag, GitHub release) runs only after the founder says go **for that step**.
- **[FOUNDER]**: the founder does it by hand: signing, store dashboards, anything with a password or account.

**Secrets:**
- The updater signing password is typed only at a `Read-Host -AsSecureString` prompt in the founder's own PowerShell window. It never goes on a command line, in chat, in a file or in a log.
- The key is read from its file into an environment variable, and both are removed right after the build.
- Nobody pastes a secret into Claude Code.

This file reuses how 1.3.1 was shipped (25 Nov 2026, release commit 6c4ae0e):
- **Desktop for GitHub:** the NSIS installer, its `.sig` and `latest.json` go on the GitHub release, which is where the updater looks (`releases/latest/download/latest.json`).
- **Desktop for the Microsoft Store:** the `.msixupload` goes to Partner Center.
- **Web Guard:** the zip goes to the Chrome Web Store.
- **Helper scripts:** in `C:\dev\parrot-builds\tools\`, outside the repo.

## Order, and why

1. **Web Guard 1.3.2 to the Chrome Web Store first, or together with the desktop.**
   - Desktop 1.3.2 works with Web Guard 1.3.1, so the desktop never has to wait for Web Guard.
   - Web Guard review can take days, so submit it first.
   - The desktop can follow once Web Guard is live, or while it is still in review.
2. **Desktop on GitHub** (NSIS plus the updater). Every direct-download install updates itself from here.
3. **Desktop to the Microsoft Store** (Partner Center).
4. **Website download link.** It names the installer's file, so it must be updated as soon as step 2 is public (see 2.6).

**Firebase rules:** 1.3.2 needs no rules deploy.
- Rules deploy **only** from `C:\dev\lock-in-android`, at the tag `rules-2026-12-03` or a later rules tag. See that repo's `docs/RULES_SOURCE_OF_TRUTH.md`.
- **Never deploy from lock-in-sec.** Its `database.rules.json` is behind what's live.
- Step 0.4 only checks that the live rules still match the tag.

---

## 0. Before building

**0.1 [CLAUDE CODE] The branch is final.**
- `release-1.3.2` is clean apart from the untracked files that are left alone: `agent-evidence/`, `docs/1.3.1/FIX_PROMPT_23NOV.md`, `portfolio-plan-zh.pptx`, `.claude/` and `.gitleaksignore`.
- Every TEST_PLAN.md step has passed on the DEV build of this commit.
- Note the commit hash: the build, the tag and the records all use it.

```powershell
Set-Location C:\dev\lock-in-sec
git status --short
git log --oneline -1
```

**0.2 [CLAUDE CODE] All suites pass, plus the typecheck.**

```powershell
Set-Location C:\dev\lock-in-sec\apps\desktop\src-tauri; cargo test --lib
Set-Location C:\dev\lock-in-sec; pnpm --filter @lock-in/extension test
pnpm --filter "./apps/web" test
pnpm typecheck
```

**0.3 [CLAUDE CODE] Security gates.** Run sections 1 and 3 of `RELEASE_CHECKLIST.md`: `cargo audit`, `pnpm audit --prod`, and `npm test` in `apps/firebase-rules-tests` (emulator only).
- lock-in-sec's rules tests check lock-in-sec's own, older rules file. The live rules' suites belong to lock-in-android at the tag (see 0.4), and they passed before the 3 Dec deploy.

**0.4 [CLAUDE CODE] Live rules = the rules tag. Read-only.**
- The rules come from `C:\dev\lock-in-android` at the tag `rules-2026-12-03` (its `docs/RULES_SOURCE_OF_TRUTH.md`). lock-in-sec's own `database.rules.json` is behind, so it isn't the reference.
- Nothing here deploys. Never run `firebase deploy` from lock-in-sec.

```powershell
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$live = "C:\dev\lockin-rules-backups\live-$stamp-check-1.3.2.rules.json"
firebase database:get /.settings/rules --project synchrofocus-ac0f2 -o $live
git -C C:\dev\lock-in-android show rules-2026-12-03:database.rules.json > "$env:TEMP\rules-2026-12-03.rules.json"
```

- Compare the two files byte for byte, and as JSON with comments and formatting ignored.
- On 3 Dec the live readback was byte-identical to the tag's file.
- Any difference stops the release until it's explained: someone changed the live rules by hand, or a later rules tag exists.

**0.5 [CLAUDE CODE] Store submission sheet.**
- Bring the `1.3.2` bullet in `apps/extension/STORE_SUBMISSION.md` up to date. Add the archive rules split, the icon being set only on a change, the check-in throttle, and no uid in the console.
- No new permission. Nothing new is sent.
- Commit it. The SHA256 is filled in at 1.2.

**0.6 [CLAUDE CODE] Build folder.** Make `C:\dev\parrot-builds\1.3.2\`, empty. If it already exists, move its files into `superseded-<oldhash>\`; never delete them.

```powershell
$B = 'C:\dev\parrot-builds\1.3.2'
New-Item -ItemType Directory -Force $B | Out-Null
Get-ChildItem $B -File
```

---

## 1. Web Guard 1.3.2 → Chrome Web Store

**1.1 [CLAUDE CODE] Build** from the release commit.

```powershell
Set-Location C:\dev\lock-in-sec
pnpm --filter @lock-in/extension build
(Get-Content apps\extension\dist\manifest.json -Raw | ConvertFrom-Json).version   # must print 1.3.2
```

**1.2 [CLAUDE CODE] Zip it** with `/` separators and `manifest.json` at the root. Don't use `Compress-Archive`: it writes `\`.

```powershell
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$src = (Resolve-Path apps\extension\dist).Path
$zip = "$B\lock-in-extension-v1.3.2.zip"
if (Test-Path $zip) { throw "zip exists: move it to superseded first" }
$z = [IO.Compression.ZipFile]::Open($zip, 'Create')
Get-ChildItem $src -Recurse -File | Sort-Object FullName | ForEach-Object {
  $name = $_.FullName.Substring($src.Length + 1).Replace('\', '/')
  [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $_.FullName, $name, 'Optimal')
}
$z.Dispose()
$z = [IO.Compression.ZipFile]::OpenRead($zip)
if ($z.Entries.FullName -match '\\') { throw 'backslash in an entry name' }
if (-not ($z.Entries.FullName -contains 'manifest.json')) { throw 'manifest.json is not at the root' }
$z.Entries.Count; $z.Dispose()
(Get-FileHash $zip -Algorithm SHA256).Hash.ToLower(); (Get-Item $zip).Length
```

- Put the SHA256 and size in `STORE_SUBMISSION.md` and commit.
- Then run `RELEASE_CHECKLIST.md` section 2's secrets grep on `apps\extension\dist`. It must print nothing.

**1.3 [FOUNDER] Upload** in the Chrome Web Store developer dashboard: Lock-In Web Guard, `pcmcaccnegefcjhdabjjfhaakjfeocea`.
- Upload `lock-in-extension-v1.3.2.zip` from `C:\dev\parrot-builds\1.3.2\`.
- Paste the "what's new" text and check the privacy fields from `STORE_SUBMISSION.md`. Data usage: only **Authentication information**.
- Submit for review. Choose to publish by hand after review if the dashboard offers it, so the publish time is yours.

**1.4 [FOUNDER] After review, publish.**

**Smoke test, once it's live [FOUNDER], with [CLAUDE CODE] reading the logs:**
1. In a clean Chrome profile with the test account (never the real one), install Web Guard from the Store. `chrome://extensions` shows **1.3.2** and id `pcmcaccnegefcjhdabjjfhaakjfeocea`.
2. Sign in to the test account. Start a 25-minute session that blocks sites from the installed desktop (1.3.1 until step 2 ships).
   - `youtube.com` goes to the block page.
   - `https://web.archive.org/web/2024/https://www.youtube.com/` is blocked too.
   - No "Lock-In is closing a browser" warning, and Chrome stays open for 60 s.
   - **This checks the new Web Guard with the old desktop.**
3. The service worker console (`chrome://extensions` → Web Guard → service worker) shows `[Lock-In] Keep-alive ping`, with no account id after it.
4. End the session: blocking stops and the toolbar icon goes back to idle.

**Rollback (Web Guard):**
- The Store has no way back to an older version number. Users only move up.
- If the dashboard offers a rollback to the previously published package, use it.
- Otherwise ship the 1.3.1 code as **1.3.3**:
  - **[CLAUDE CODE]:** `git checkout v1.3.1 -- apps/extension`, set the version to 1.3.3 in `manifest.json` and `package.json`, build and zip as in 1.1–1.2. Commit it on a branch.
  - **[FOUNDER]:** upload it and ask for an expedited review if offered.
- Desktop 1.3.1 and 1.3.2 both work with Web Guard 1.3.1, so this never forces a desktop change.

---

## 2. Desktop 1.3.2 → GitHub (NSIS + updater)

**2.1 [FOUNDER] Build and sign the NSIS installer** in your own PowerShell window. Type the password at the prompt; nothing else sees it.

```powershell
$B = 'C:\dev\parrot-builds\1.3.2'
Set-Location 'C:\dev\lock-in-sec\apps\desktop'
$env:TAURI_SIGNING_PRIVATE_KEY = Get-Content -Raw "$HOME\.tauri\lockin.key"
$sec = Read-Host -AsSecureString 'Updater signing key password'
$env:TAURI_SIGNING_PRIVATE_KEY_PASSWORD = [System.Net.NetworkCredential]::new('', $sec).Password
pnpm build
$buildExit = $LASTEXITCODE
Remove-Item Env:TAURI_SIGNING_PRIVATE_KEY_PASSWORD
Remove-Item Env:TAURI_SIGNING_PRIVATE_KEY
Remove-Variable sec
if ($buildExit -ne 0) { throw 'NSIS build failed' }
$N = '.\src-tauri\target\release\bundle\nsis'
Copy-Item "$N\Lock-In_1.3.2_x64-setup.exe" "$B\"
Copy-Item "$N\Lock-In_1.3.2_x64-setup.exe.sig" "$B\"
Copy-Item '.\src-tauri\target\release\app.exe' "$B\app.exe"
```

- `pnpm build` already runs `check-release-exe.mjs`, which checks for no `DEV_MODE`, no `DEV_EXTENSION_ID` and no `C:\Users\` path.
- An "incorrect updater private key password" error means the password was mistyped. Run the block again.

**2.2 [CLAUDE CODE] Write latest.json.**
- `make-latest-json.mjs` keeps the old file's version, notes and url, so the 1.3.1 file is first turned into a 1.3.2 template.
- The notes are the CHANGELOG's `[1.3.2]` section, after a grep for claims the app doesn't make ("no override", "can't be bypassed" and the like).

```powershell
$notes = "<the [1.3.2] CHANGELOG text, as plain text>"
node -e "const fs=require('fs');const j=JSON.parse(fs.readFileSync(process.argv[1],'utf8').replace(/^\uFEFF/,''));j.version='1.3.2';j.notes=process.argv[3];j.platforms['windows-x86_64'].url='https://github.com/tufflord11111/lock-in/releases/download/v1.3.2/Lock-In_1.3.2_x64-setup.exe';fs.writeFileSync(process.argv[2],JSON.stringify(j,null,2)+'\n')" 'C:\dev\parrot-builds\1.3.1\latest.json' "$B\latest.template.json" $notes
node 'C:\dev\parrot-builds\tools\make-latest-json.mjs' "$B\latest.template.json" "$B\Lock-In_1.3.2_x64-setup.exe.sig" "$B\latest.json"
Remove-Item "$B\latest.template.json"
```

**2.3 [CLAUDE CODE] Verify the signature** before anything is uploaded.

```powershell
node 'C:\dev\parrot-builds\tools\verify-updater-sig.mjs' "$B\Lock-In_1.3.2_x64-setup.exe" "$B\Lock-In_1.3.2_x64-setup.exe.sig" 'C:\dev\lock-in-sec\apps\desktop\src-tauri\tauri.conf.json' "$B\latest.json" 0DB322BC512E782C
if ($LASTEXITCODE -ne 0) { throw 'signature check FAILED - do not publish' }
$j = Get-Content "$B\latest.json" -Raw | ConvertFrom-Json
if ($j.version -ne '1.3.2' -or $j.platforms.'windows-x86_64'.url -notmatch '/v1\.3\.2/Lock-In_1\.3\.2_x64-setup\.exe$') { throw 'latest.json names the wrong version' }
```

- Also run `RELEASE_CHECKLIST.md` section 2 on the installer and `app.exe`: `Select-String … 'TAURI_SIGNING','KEY_PASSWORD'` must print nothing.

**2.4 [FOUNDER] Final install test.**
- Install `Lock-In_1.3.2_x64-setup.exe` over the 1.3.1 direct install on the test laptop, using the test account.
- The uninstall entry and `app.exe` show 1.3.2.
- Then run TEST_PLAN's release-build steps.
- **[CLAUDE CODE]** writes the results to `docs/1.3.2/TEST_RESULTS.md`, with the SHA256s from 3.3.

**2.4b [CLAUDE CODE] Pre-publish review of `origin/master..release-1.3.2`.** This is the same review as on 3 Dec. It is read-only except for the fixes listed at the end.
1. **Identity.** `git log origin/master..release-1.3.2 --format='%h %an <%ae> | %cn <%ce>'`. Every author and committer is exactly `tuff0805-boop <262779699+tuff0805-boop@users.noreply.github.com>`.
2. **Personal data.** Search the added lines of `git diff origin/master..release-1.3.2`, case-insensitive, for:
   - the owner's first name, Gmail address and handle;
   - `gmail.com`, `@`, `C:\Users\`, phone numbers, real names;
   - the test-account names.

   List file:line for each hit, with any email partly masked.
3. **Secrets.**
   - Run `gitleaks git --log-opts "origin/master..release-1.3.2" --redact` and `gitleaks dir . --redact` (untracked and ignored files too). The 3 known public Firebase web-key hits in `.gitleaksignore` are expected.
   - Also grep for `AIza`, `sk_live`, `sk_test`, `rk_`, `whsec_`, `BEGIN … PRIVATE KEY` and `TAURI_SIGNING`. Hits that are only pattern names in the checklists are fine.
4. **Unfixed weaknesses.**
   - Check every file under `docs/` and every `*.md` added or changed in these commits, plus code comments that point at them.
   - For each, say in one line whether it describes a weakness that is **not fixed yet**. Quote the heading only.
   - `KNOWN_LIMITS.md` must not be pushed. Its text moves to the founder's private project docs, and `docs/1.3.2/KNOWN_LIMITS.md` keeps only "kept privately". Do the same for anything else flagged.
   - A file that was ever in these commits is in their history too. Deleting it at the tip doesn't keep it out of a push. **Stop** and let the founder decide how history is rewritten (it's unpushed) before 2.5.
5. **Report and stop.** Nothing goes to 2.5 until the founder has read the report.

**2.5 [CLAUDE CODE, on the founder's go] Push, tag, draft.** These are the first steps that leave this PC.

```powershell
Set-Location C:\dev\lock-in-sec
git push origin release-1.3.2
git -c user.name=tuff0805-boop -c user.email=262779699+tuff0805-boop@users.noreply.github.com tag -a v1.3.2 <release commit> -m "Lock-In 1.3.2"
git push origin v1.3.2
gh release create v1.3.2 -R tufflord11111/lock-in --draft --verify-tag --title "Lock-In 1.3.2" --notes-file <scratchpad>\notes-1.3.2.md "$B\Lock-In_1.3.2_x64-setup.exe" "$B\Lock-In_1.3.2_x64-setup.exe.sig" "$B\latest.json"
gh release view v1.3.2 -R tufflord11111/lock-in --json isDraft,tagName,assets
```

- The tag goes on the commit the installer was built from (0.1), not on a later commit that only changes docs.
- Check every asset's GitHub digest and size against the local file.

**2.6 [CLAUDE CODE, on the founder's go] Publish.** Do this once Web Guard 1.3.2 is live, or submitted, if you've decided not to wait.

```powershell
gh release edit v1.3.2 -R tufflord11111/lock-in --draft=false --latest
```

- **[FOUNDER], at once:** point the website's "Download the installer (.exe)" link at `…/releases/latest/download/Lock-In_1.3.2_x64-setup.exe`, and update the version and size shown.
- The 1.3.1 link 404s as soon as 1.3.2 is Latest, because `latest/download/` takes the file name.

**Smoke test, once published [CLAUDE CODE]:**

```powershell
$t = "$env:TEMP\lockin-smoke-1.3.2"; New-Item -ItemType Directory -Force $t | Out-Null
curl.exe -sSLo "$t\setup.exe" -w "%{http_code}`n" https://github.com/tufflord11111/lock-in/releases/download/v1.3.2/Lock-In_1.3.2_x64-setup.exe
curl.exe -sSLo "$t\latest.json" -w "%{http_code}`n" https://github.com/tufflord11111/lock-in/releases/latest/download/latest.json
(Get-FileHash "$t\setup.exe").Hash -eq (Get-FileHash "$B\Lock-In_1.3.2_x64-setup.exe").Hash
(Get-FileHash "$t\latest.json").Hash -eq (Get-FileHash "$B\latest.json").Hash
gh release list -R tufflord11111/lock-in --limit 3
```

- Both downloads return 200, both hashes match, and 1.3.2 is Latest.
- **[FOUNDER]:** on a PC still on 1.3.1 (direct install), open Lock-In. It offers the update, installs it, and restarts as 1.3.2, still signed in.
- `ui-events.log` shows no errors. A session that blocks sites starts, and Chrome with Web Guard stays open.

**Rollback (GitHub/updater):**
- The updater never moves an install to a lower version, so a 1.3.2 install stays on 1.3.2 until something newer ships.
- To stop more PCs updating: `gh release edit v1.3.2 -R tufflord11111/lock-in --draft=true`, then `gh release edit v1.3.1 -R tufflord11111/lock-in --latest`.
  - This takes `latest.json` back to 1.3.1. The draft keeps its assets.
  - **[FOUNDER]** points the website link back to `Lock-In_1.3.1_x64-setup.exe`.
- Then fix forward as **1.3.3**, or ship the 1.3.1 code as 1.3.3 to move people back.
- Never delete the tag or the assets of a release that was public.

---

## 3. Desktop 1.3.2 → Microsoft Store

**3.1 [FOUNDER] Build the Store package** in your own window.
- `devcert.pfx` signs only the local test copy. The Store re-signs what you upload.
- Run it after 2.1, from the same commit, so both exes match.

```powershell
$B = 'C:\dev\parrot-builds\1.3.2'
Set-Location 'C:\dev\lock-in-sec\apps\desktop'
pnpm pack:msix
if ($LASTEXITCODE -ne 0) { throw 'pack:msix failed' }
Copy-Item '.\src-tauri\dist\Lock-In.exe' "$B\Lock-In_store.exe"
Copy-Item '.\Lock-In.Lock-In_1.3.2.0_x64.msix' "$B\Lock-In_1.3.2.0_x64_devsigned.msix"
winapp pack '.\src-tauri\dist' --manifest '.\src-tauri\Package.appxmanifest' --no-sign --output "$B\Lock-In_1.3.2.0_x64.msix"
Compress-Archive -Path "$B\Lock-In_1.3.2.0_x64.msix" -DestinationPath "$B\Lock-In_1.3.2.0_x64.zip" -CompressionLevel NoCompression
Move-Item "$B\Lock-In_1.3.2.0_x64.zip" "$B\Lock-In_1.3.2.0_x64.msixupload"
Copy-Item 'C:\dev\parrot-builds\1.3.1\devcert.cer' "$B\"
```

**3.2 [CLAUDE CODE] Check it.**
- `node scripts/check-release-exe.mjs C:\dev\parrot-builds\1.3.2\Lock-In_store.exe` passes.
- The secrets grep finds nothing in it.
- The msix's `AppxManifest.xml` shows `Version="1.3.2.0"`.
- The `.msixupload` holds exactly one entry, the msix, stored uncompressed.

**3.3 [CLAUDE CODE] Hashes.** Write the SHA256s of every file in `$B` to `SHA256SUMS.txt` (`hash *name`, LF, no BOM) and to `TEST_RESULTS.md`.

```powershell
$lines = Get-ChildItem $B -File | Where-Object Name -ne 'SHA256SUMS.txt' | Sort-Object Name | ForEach-Object { "$((Get-FileHash $_.FullName).Hash.ToLower()) *$($_.Name)" }
[IO.File]::WriteAllText("$B\SHA256SUMS.txt", ($lines -join "`n") + "`n")
```

**3.4 [FOUNDER] Test the Store build.**
- Install the devsigned msix: trust `devcert.cer` first if this PC doesn't already.
- Or wait for the Store's own package flight.
- Lock-In starts as 1.3.2 and a session works.

**3.5 [FOUNDER] Partner Center.** Lock-In, Store ID 9NLTDHKLPJ97: new submission, then Packages.
- Upload `Lock-In_1.3.2.0_x64.msixupload` and remove the 1.3.1 package from this submission.
- Turn on **gradual package rollout** (for example 10%) so it can be halted.
- "What's new": the CHANGELOG's `[1.3.2]` text, put the way STORE_LISTING has been.
- Submit, and choose to publish by hand after certification.

**3.6 [FOUNDER] Publish** ("Publish now") once certified.

**Smoke test [FOUNDER]:**
- On a Store install: Microsoft Store → Library → Get updates. Lock-In updates and shows 1.3.2.
- It opens signed in, and a session starts.
- Only one Lock-In is in the Start menu, unless a direct install is also there; the app warns about that.
- Raise the rollout to 100% after a day with no new problems.

**Rollback (Microsoft Store):**
- While the rollout is partial: **Halt** it in Partner Center. Nobody new gets 1.3.2.
- After 100%, the Store won't hand out a lower version. Ship a fixed 1.3.3, or the 1.3.1 code as 1.3.3.

---

## 4. After release

**4.1 [CLAUDE CODE, on the founder's go]** Fast-forward `master` to the release commit, plus the docs commits after it, and push. This is the same as after 1.3.1.

**4.2 [CLAUDE CODE]** Record everything in `docs/1.3.2/TEST_RESULTS.md`, then commit:
- the publish times and hashes;
- the Chrome Web Store and Partner Center states;
- the smoke-test results.

**4.3 [FOUNDER]** Clean the test laptop:
- remove `DEV_MODE` and `DEV_EXTENSION_ID` (TEST_PLAN's clean-up step);
- remove the unpacked Web Guard and turn Developer mode off;
- put the Store Web Guard back.
