# Lock-In 1.4.1: release steps (Microsoft Store)

The order for shipping desktop 1.4.1 to the Microsoft Store. Each step is marked:

- **[CLAUDE CODE]**: Claude Code runs it. Anything that leaves this PC (push, tag push, upload) runs only after the founder says go **for that step**.
- **[FOUNDER]**: the founder does it by hand: signing, Partner Center, anything with a password or account.

The Store package needs no password. The copy for Partner Center is unsigned, and the Store signs it. The local test copy is signed with `devcert.pfx`, a throwaway test certificate. The GitHub installer (NSIS, updater signature, `latest.json`) is a separate release; it follows `docs/1.3.2/RELEASE_STEPS.md` section 2 and is not covered here.

- **Web Guard:** unchanged (1.3.3). Nothing goes to the Chrome Web Store.
- **Firebase rules:** live is `rules-2026-12-15` (`af644be`), which 1.4.1 needs. No deploy. See `docs/RULES_SOURCE_OF_TRUTH.md`.
- **Paywall:** stays off. Nobody writes `/config/paywall/enabled`.
- **Build folder:** `C:\dev\parrot-builds\1.4.1`.
- **1.4.0 was never released.** A 1.4.0.0 package was uploaded to Partner Center before the manifest's description was fixed, and Partner Center refuses a different package with the same name and version. 1.4.1 has the same content as the planned 1.4.0. The 1.4.0.0 builds are kept in `C:\dev\parrot-builds\1.4.0`, in its superseded folders.

---

## 1. Build

**1.1 [CLAUDE CODE] The branch is final.**
- `sync-v1` is clean. Note the commit hash; the build and the records use it.
- Versions are 1.4.1 in `tauri.conf.json`, `Cargo.toml` and `apps/desktop/package.json`, and 1.4.1.0 in `Package.appxmanifest`.

```powershell
Set-Location C:\dev\lock-in-desktop-14
git status --short
git log --oneline -1
```

**1.2 [CLAUDE CODE] Every suite passes.**

```powershell
Set-Location C:\dev\lock-in-desktop-14
pnpm typecheck
pnpm --filter "./apps/web" test
pnpm --filter @lock-in/extension test
Set-Location C:\dev\lock-in-desktop-14\apps\desktop\src-tauri
cargo test
Set-Location C:\dev\lock-in-desktop-14\apps\firebase-rules-tests
npm test
```

**1.3 [CLAUDE CODE] The test certificate.**
- `pack:msix` signs the local test copy with `apps\desktop\src-tauri\devcert.pfx`. The file is gitignored and never committed.
- If it is missing, copy it from `C:\dev\lock-in-1.3.3\apps\desktop\src-tauri\devcert.pfx`. Its SHA256 must be `96019732f3d701e03dffc0276d70e30bd51da2f27d6d8f3d881ffbc4aaa066bc`, the one 1.3.1 to 1.3.3 used.
- Check `git check-ignore -v apps/desktop/src-tauri/devcert.pfx` names a rule, and `git status --short` doesn't list it.

**1.4 [CLAUDE CODE or FOUNDER] Build the Store package.**

```powershell
$B = 'C:\dev\parrot-builds\1.4.1'
New-Item -ItemType Directory -Force $B
Set-Location C:\dev\lock-in-desktop-14\apps\desktop
pnpm pack:msix
if ($LASTEXITCODE -ne 0) { throw 'pack:msix failed' }
Copy-Item '.\src-tauri\dist\Lock-In.exe' "$B\Lock-In_store.exe"
Copy-Item '.\Lock-In.Lock-In_1.4.1.0_x64.msix' "$B\Lock-In_1.4.1.0_x64_devsigned.msix"
winapp pack '.\src-tauri\dist' --manifest '.\src-tauri\Package.appxmanifest' --no-sign --output "$B\Lock-In_1.4.1.0_x64.msix"
Compress-Archive -Path "$B\Lock-In_1.4.1.0_x64.msix" -DestinationPath "$B\Lock-In_1.4.1.0_x64.zip" -CompressionLevel NoCompression
Move-Item "$B\Lock-In_1.4.1.0_x64.zip" "$B\Lock-In_1.4.1.0_x64.msixupload"
Copy-Item 'C:\dev\parrot-builds\1.3.3\devcert.cer' "$B\"
```

---

## 2. Verify

**2.1 [CLAUDE CODE] The package.**
- `node scripts/check-release-exe.mjs C:\dev\parrot-builds\1.4.1\Lock-In_store.exe` passes.
- `Select-String -Path "$B\Lock-In_store.exe" -Pattern 'TAURI_SIGNING','KEY_PASSWORD' -List` prints nothing.
- The msix's `AppxManifest.xml` has `Version="1.4.1.0"`, `Name="Lock-In.Lock-In"` and `Publisher="CN=EC943FE9-9A95-4BE3-A697-7161B4850732"`, the same identity as 1.3.3.
- The `.msixupload` holds exactly one entry, `Lock-In_1.4.1.0_x64.msix`, stored uncompressed and the same size as the msix.

**2.2 [CLAUDE CODE] The listing text.** Scan `docs/1.4.1/STORE_LISTING.md` and the CHANGELOG's `[1.4.1]` for the words in STORE_LISTING's "Words that must not appear", and for iPhone, iOS, iPad, Mac, macOS, Apple and App Store. Only that section of STORE_LISTING may match.

**2.3 [CLAUDE CODE] Hashes.** Write the SHA256 of every file in `$B` to `SHA256SUMS.txt` (`hash *name`, LF, no BOM).

```powershell
$lines = Get-ChildItem $B -File | Where-Object Name -ne 'SHA256SUMS.txt' | Sort-Object Name | ForEach-Object { "$((Get-FileHash $_.FullName).Hash.ToLower()) *$($_.Name)" }
[IO.File]::WriteAllText("$B\SHA256SUMS.txt", ($lines -join "`n") + "`n")
```

**2.4 [FOUNDER] Test the Store build.**
- Trust `devcert.cer` if this PC doesn't already, and install `Lock-In_1.4.1.0_x64_devsigned.msix`. Don't do this while a session or schedule is running on account A.
- Lock-In starts as 1.4.1 and opens signed in.
- A session from this PC starts and ends.
- A session started on the phone locks this PC, and ends here when it ends there.
- "Continue with Google" comes back to Lock-In (the loopback sign-in, in the packaged app).
- No Pro screen and no Subscription section; the Pro card says "Lock-In Pro isn't available yet".
- Autostart is off until turned on in the Block Registry.

---

## 3. Partner Center

**[FOUNDER]** Lock-In, Store ID 9NLTDHKLPJ97.

1. **New submission.** Start an update of the current submission (1.3.3).
2. **Packages.** Upload `C:\dev\parrot-builds\1.4.1\Lock-In_1.4.1.0_x64.msixupload` and remove the 1.3.3 package, and any 1.4.0.0 package left from the earlier upload, from this submission. Turn on gradual package rollout (for example 10%) so it can be halted.
3. **Store listing.** Paste "What's new" from `docs/1.4.1/STORE_LISTING.md`. In the description, change the listing line's "Bail out" to "take a break" and call the parrot L.White; keep the disclosure line as it is.
4. **Privacy and properties.** Check the privacy policy link (lockinme.com/privacy) is live and covers Google sign-in, Stripe and payment records kept up to 7 years. No add-ons: nothing is sold in the Store, and the paywall is off. Age rating and category are unchanged.
5. **Submit**, choosing to publish by hand after certification. Once certified, **Publish now**.

**Smoke test [FOUNDER]:**
- On a Store install: Microsoft Store → Library → Get updates. Lock-In updates and shows 1.4.1.
- It opens signed in, a session starts, and a phone session locks it.
- Raise the rollout to 100% after a day with no new problems.

**Rollback (Microsoft Store):**
- While the rollout is partial: **Halt** it in Partner Center. Nobody new gets 1.4.1.
- After 100%, the Store won't hand out a lower version. Ship a fixed 1.4.1, or the 1.3.3 code as 1.4.1.
- The rules don't need rolling back for 1.3.3 users: `rules-2026-12-15` accepts their writes (v131-compat and sync-spec suites).

---

## 4. After release

- **[CLAUDE CODE, on the founder's go]** Push `sync-v1`, the tag `rules-2026-12-15` and a `v1.4.1` tag.
- **[CLAUDE CODE]** Record the hashes, the Partner Center state and the smoke test in `docs/1.4.1/TEST_RESULTS.md`, and commit.
