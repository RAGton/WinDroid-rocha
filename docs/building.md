# Building

The Android app and the kernel build on macOS and Linux from this repository alone. The programs that run inside Windows and the pack
of the Windows files need the packages of Windows 10 Mobile as well: [The Windows image](windows-image.md).

## What is needed

| | |
| --- | --- |
| Android SDK | platform 36, build-tools 36, NDK 28.2.13676358 |
| JDK | 21 |
| CMake, Ninja | CMake 3.20 or later |
| Rust | 1.85 or later, with `rustup target add aarch64-linux-android` |

```
sdkmanager "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358"
export ANDROID_HOME=…                                  # the SDK
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/28.2.13676358
```

## The app

```
kernel/scripts/build.sh                 # the kernel, into work/build/kernel; a few minutes the first time
cd app
./gradlew assembleRelease               # app/build/outputs/apk/release/WinDroid-release.apk
adb install -r build/outputs/apk/release/WinDroid-release.apk
```

Gradle builds the Rust parts by itself. Without a pack at `work/pack/core.w10p` the APK has no Windows in it, and says so while it is
being built; the app then asks for a pack on the phone. With one, the pack becomes part of the APK. Such an APK contains Microsoft's
files: it is for your own phone and must not be passed on.

| Property (`-P…`) | Meaning |
| --- | --- |
| `w10m.pack=FILE` | the pack to put in; empty for none |
| `w10m.kernel=DIR` | the folder with `pocketnt` and `pntgpu`, default `work/build/kernel` |
| `w10m.suffix=.dev` | another application id, to have two installed side by side |
| `w10m.build=DIR` | another folder for the output |
| `w10m.keystore=FILE` | external PKCS #12 / JKS keystore outside the repo (e.g. `~/.windroid/release.jks` or `%USERPROFILE%\.windroid\release.jks`) |
| `w10m.keystorePasswordFile=FILE` | file outside the repo holding the keystore password (or `w10m.keystorePassword`) |
| `w10m.keyAlias=NAME` | key alias inside `w10m.keystore`, default `windroid` |

## Tests

```
for c in crates/*/; do cargo test --locked --manifest-path "$c/Cargo.toml"; done     # no device
kernel/tests/run.sh                                                                  # an Android device and a drive of Windows
```

`kernel/tests/run.sh` runs small Windows programs on the kernel and compares what they print with `kernel/tests/expected`. Its head and
that of `kernel/scripts/vm.sh` say how the device is prepared.

## Signing

Android takes an update only if it is signed with the key of the version before, so there is one key for the project.

- Gradle signs with the debug key of your computer. That is fine for your own phone, but such a build cannot replace a released one,
  or the other way round, without uninstalling, which deletes Windows with all its files.
- `scripts/sign_apk.sh IN.apk OUT.apk` signs with the project's key. The keystore and its password are not in the repository; the
  script says where it looks for them.
- Upstream's `scripts/signing-lineage.bin` was removed for this fork so `scripts/sign_apk.sh` and CI sign cleanly with
  `RAGton/WinDroid-rocha`'s own `ANDROID_KEYSTORE` without upstream key rotation lineage.
- If you publish a changed version, use another application id, name and icon.

## GitHub Actions

| Workflow | When | What |
| --- | --- | --- |
| [`apk.yml`](../.github/workflows/apk.yml) | push to `main`, tags `v*`, pull requests, by hand | builds kernel and app **without Windows files**, checks that there are none in the APK, signs it, and keeps it with its SHA-256 as the run's artifact; a tag also makes a release |
| [`test.yml`](../.github/workflows/test.yml) | every push and pull request | unit tests of the crates, syntax of the scripts, and that neither Microsoft's files nor keys are in the tree |

Two repository secrets hold the key. Without them, as in a fork, a key made for that run signs the APK, and a tag makes no release.

```
base64 < windroid.jks | gh secret set ANDROID_KEYSTORE
gh secret set ANDROID_KEYSTORE_PASSWORD < password
```

To release a version: raise `versionCode` and `versionName` in `app/build.gradle.kts`, write it into [CHANGELOG.md](../CHANGELOG.md),
then `git tag v0.7.3 && git push origin v0.7.3`. Begin each entry with a few words in bold and a colon: the app's update dialog shows
only those, of the first five entries (`scripts/release_notes.sh v0.7.3 --plain`). If `crates/w10m-image` has changed but the published
image is still right, say so in `IMAGE_CHECKED_AT` of `scripts/detect_image_update.sh`, or the app will look for an image that is not there.

## Fork signing, Windows PowerShell & Releases (`RAGton/WinDroid-rocha`)

### 1. Gradle wrapper & local external keystore (never committed)

The Gradle wrapper lives under `app/` (`app\gradlew.bat` on Windows, `app/gradlew` on macOS/Linux) — there is no wrapper at the repository root.

Generate a stable PKCS #12 keystore **outside** the repository and configure it in your user-level `%USERPROFILE%\.gradle\gradle.properties` (`~/.gradle/gradle.properties`):

```powershell
New-Item -ItemType Directory -Force "$env:USERPROFILE\.windroid" | Out-Null
keytool -genkeypair -keystore "$env:USERPROFILE\.windroid\release.jks" -storetype PKCS12 `
  -alias windroid -keyalg RSA -keysize 2048 -validity 9125 -dname "CN=WinDroid Rocha"
```

In `%USERPROFILE%\.gradle\gradle.properties`:

```properties
w10m.keystore=%USERPROFILE%/.windroid/release.jks
w10m.keystorePasswordFile=%USERPROFILE%/.windroid/password.txt
w10m.keyAlias=windroid
```

If `w10m.keystore` is unset, `assembleRelease` explicitly logs a warning and falls back to `debug` signing (CI re-signs via `scripts/sign_apk.sh`).

### 2. Safe install on Motorola Razr 70

```powershell
# Build from app\
Push-Location app
.\gradlew.bat assembleRelease
Pop-Location

# Safe in-place install (stops without uninstalling on signature mismatch; dumps logcat to work\logs\ on failure)
.\scripts\install_razr.ps1
```

### 3. Assets required on `RAGton/WinDroid-rocha` GitHub Releases

For in-app self-updates (`AppUpdater`) and automatic first-boot image download (`Windows.kt`) to work solely from `RAGton/WinDroid-rocha`:

1. **Version release `v<version>`** (e.g. `v0.8.1`, published automatically by `.github/workflows/apk.yml` on tag push when `ANDROID_KEYSTORE` and `ANDROID_KEYSTORE_PASSWORD` secrets match your `.windroid/release.jks`):
   - `WinDroid-<version>.apk` (signed with your release key)
   - `WinDroid-<version>.apk.sha256`
   - `update.json` (`schemaVersion: 1`, `versionName`, `versionCode`, `tag`, `apk`, `size`, `sha256`, `imageTag`, `notes`)
2. **Rolling release `app-latest`** (marked pre-release / `--latest=false`):
   - `update.json` (fetched at `releases/download/app-latest/update.json`)
3. **Image release `<imageTag>`** (the tag named by `BuildConfig.IMAGE_TAG` / `update.json`'s `imageTag`, e.g. `v0.8.1`):
   - `windows.w10p`
   - `windows.w10p.sha256`
