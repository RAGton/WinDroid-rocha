---
name: windroid-fork-release
description: >-
  Build, signing, GitHub Actions, Release publishing, and stacked-PR control
  runbook for the RAGton/WinDroid-rocha fork. Use when compiling APKs,
  configuring the external release keystore or GitHub secrets, publishing
  `update.json` / `windows.w10p` Releases, managing `app/overlay/`, inspecting
  upstream commits before syncing, or checking fork isolation.
---

# WinDroid Fork Build & Release (`RAGton/WinDroid-rocha`)

This fork is locked to `RAGton/WinDroid-rocha` with public third-party GitHub proxies disabled (`GitHubMirrors.proxies = emptyList()`).

## GitHub Control & Stacked PR Workflow

### Sequential Merge Order (Stacked PRs)
1. Merge the base PR first into `main`:
   ```powershell
   gh pr merge 1 -R RAGton/WinDroid-rocha --merge
   ```
2. Retarget each next PR to `main` before merging so GitHub updates the diff cleanly:
   ```powershell
   gh pr edit <n> -R RAGton/WinDroid-rocha --base main
   gh pr merge <n> -R RAGton/WinDroid-rocha --merge
   ```
3. Avoid force-pushing except `--force-with-lease` when restacking dependent branches after updating a lower PR. Never push directly to `main`.

### Inspecting Upstream (`WindySha/WinDroid`) Before Cherry-Pick / Merge
Always inspect upstream changes before syncing into `RAGton/WinDroid-rocha`:
```powershell
gh pr list -R WindySha/WinDroid --state merged --limit 15 --json number,title,mergedAt
gh release list -R WindySha/WinDroid --limit 6
git log --oneline -n 15 origin/main
```
Check explicitly whether incoming commits touch any fork-sensitive file:
- `app/build.gradle.kts` (`imageRepo` / `updateRepo` / external `signingConfigs`)
- `app/src/main/kotlin/run/w10m/app/GitHubMirrors.kt` (`proxies = emptyList()`)
- `app/src/main/kotlin/run/w10m/app/WebPortal.kt` (`127.0.0.1` default, token, bounded pool, traversal checks)
- `scripts/signing-lineage.bin` (must remain **deleted** in this fork)
- `scripts/release_notes.sh`, `.github/ISSUE_TEMPLATE/*.yml`, and `app/overlay/`

## Gradle Wrapper & Build Outputs

- **Windows wrapper:** `app\gradlew.bat` (there is **no** `gradlew.bat` at the repository root).
- **Linux/macOS wrapper:** `app/gradlew`.
- **Unit tests (no NDK needed):**
  ```powershell
  Push-Location app
  .\gradlew.bat --no-daemon testDebugUnitTest --rerun-tasks
  Pop-Location
  ```
- **Release APK output:** `app\build\outputs\apk\release\WinDroid-release.apk` (`rootProject.name = "WinDroid"`).
- **Full local APK build requirements:** JDK 21, Android SDK `platforms;android-36`, `build-tools;36.0.0`, **NDK `28.2.13676358`**, Rust with `aarch64-linux-android`, CMake 3.20+, Ninja. Because `kernel/scripts/build.sh` targets Linux/macOS, on Windows rely on GitHub Actions (`apk.yml`) for full APK builds.

## External Keystore Setup (Never Commit Keys)

Local signing lives in `%USERPROFILE%\.gradle\gradle.properties` (outside git):

```properties
w10m.keystore=%USERPROFILE%/.windroid/release.jks
w10m.keystorePasswordFile=<path-with-forward-slashes>/password.txt
w10m.keyAlias=windroid
```

- `app/build.gradle.kts` expands `~/` and `%USERPROFILE%`, creates `signingConfigs["release"]` (v2 + v3 signing), and fails immediately if `w10m.keystore` is set but the file or password is missing.
- When unset, Gradle logs an explicit warning and falls back to `debug` signing (CI re-signs via `scripts/sign_apk.sh`).
- Verify keystore and APK certificates match:
  ```powershell
  $keytool = (Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-21*" | Sort-Object Name -Descending | Select-Object -First 1).FullName + "\bin\keytool.exe"
  & $keytool -list -v -keystore "$env:USERPROFILE\.windroid\release.jks" -alias windroid -storepass:file "<password-file>"
  & "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\apksigner.bat" verify --min-sdk-version 31 --print-certs "<apk-path>"
  ```

## GitHub Actions & Secrets

- Required repository secrets on `RAGton/WinDroid-rocha`:
  - `ANDROID_KEYSTORE`: base64 contents of `release.jks` (`[Convert]::ToBase64String([IO.File]::ReadAllBytes(...)) | Set-Clipboard`).
  - `ANDROID_KEYSTORE_PASSWORD`: exact keystore password text.
- **Never reintroduce `scripts/signing-lineage.bin`:** it was upstream's (`WindySha`) rotation proof and breaks `apksigner` when signing with this fork's own keystore (seen in run `#53107047044`, fixed in run `#53107076085`).
- Active workflows: `APK` (`apk.yml`), `Tests` (`test.yml`), `PR Review`.

## Immutable Base Image vs Incremental `app/overlay/` Deltas

`windows.w10p` is **never committed to git** (blocked by `.gitignore` and `scripts/check_tree.py`). Keep these two update channels strictly separated:

| Channel | Contents | When rebuilt | Where shipped |
| --- | --- | --- | --- |
| **Immutable base image (`windows.w10p`)** | Unpacked ARM64 15254 OS drive & registry hives (~500–670 MB) | Only when `crates/w10m-image`, `crates/w10m-pack`, or `scripts/build_image.sh` change past `IMAGE_CHECKED_AT` in `scripts/detect_image_update.sh` | GitHub Release asset `<imageTag>` (`windows.w10p` + `windows.w10p.sha256`) |
| **Incremental deltas (`app/overlay/`)** | Small project-built drivers (`pntd3d`, `pntspeaker`, `pntmic`, `pntaac`, `pntcamera`, `pntvideo`, `pntwifi`, `AgHostSvcs.dll`, ARM32 forwarders), `setup.exe`, companion apps, and small patch DLLs (≤5 MB each, total target ≤15 MB) | Whenever drivers/apps change via `scripts/sync_overlay.sh` | Bundled inside every APK (`assets/overlay/` + `overlay-manifest.tsv`), synced on boot and stamped in `filesDir/windows/.w10m-overlay` |

## Publishing Releases with `gh release` on `RAGton/WinDroid-rocha`

1. **Version release `v<version>`** (automated by `apk.yml` on tag push when secrets are set; manual fallback shown):
   ```powershell
   gh release create v0.8.1 WinDroid-0.8.1.apk WinDroid-0.8.1.apk.sha256 update.json `
     -R RAGton/WinDroid-rocha --title "WinDroid 0.8.1" --notes-file release-notes.md --verify-tag
   ```
2. **Rolling manifest release `app-latest`** (must **not** be marked Latest; polled by `AppUpdater` at `releases/download/app-latest/update.json`):
   ```powershell
   gh release upload app-latest update.json -R RAGton/WinDroid-rocha --clobber
   # First-time creation:
   gh release create app-latest update.json -R RAGton/WinDroid-rocha --title "WinDroid app update" --latest=false
   ```
3. **Image release `<imageTag>`** (preferred: `scripts/publish_image.sh <imageTag> work/pack/core.w10p` on Linux/macOS; or direct upload):
   ```powershell
   gh release upload v0.8.1 windows.w10p windows.w10p.sha256 -R RAGton/WinDroid-rocha --clobber
   ```
   *(If you do not host `windows.w10p` yet on a release, you can still test locally via `adb push` and **Import local image file** inside the app.)*

### Rebuilding `windows.w10p` (Optional, Local Only)
Requires 347 unpacked ARM64 15254 `.cab`s in `work/cabs/<name>/`, `DeviceImaging/*FM.xml` in `work/features/`, Rust, Python 3, **Zig 0.17.1**, and **LLVM/lld 22**, plus a one-time `crates/w10m-image/accounts.tsv` generated via `crates/w10m-image/guest/provision.sh`. Run `scripts/build_image.sh` → `work/pack/core.w10p`.

## Pre-PR Verification Checklist

```powershell
git grep -n "WindySha/WinDroid" app/ scripts/ .github/   # expect 0 matches
Push-Location app; .\gradlew.bat --no-daemon testDebugUnitTest; Pop-Location
python scripts/check_tree.py                              # expect exit 0
```
