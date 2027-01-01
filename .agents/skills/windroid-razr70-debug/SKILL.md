---
name: windroid-razr70-debug
description: >-
  Deployment, CI APK failure triage, log-guided touch-freeze diagnosis, and
  performance benchmarking runbook for the Motorola Razr 70 5G (ZY22MTHMT6,
  Android 16) running WinDroid-rocha. Use when installing APKs via ADB,
  debugging failed APK workflows or `work\logs\` entries, diagnosing UI/click
  freezes while video keeps animating, or comparing GPU vs WARP metrics.
---

# Motorola Razr 70 (Android 16) Debug & Profiling

## Device Baseline (`ZY22MTHMT6`)

- **Model:** `motorola_razr_70` (`product:volcano_g_sys`, `device:volcano`)
- **OS / SDK:** Android 16 (SDK 36)
- **Memory page size:** `4096` (4 KB — compatible with WinDroid; verify via `adb shell getconf PAGE_SIZE`)
- **Child process limit:** default Android restriction kills processes past 32 (`PhantomProcessList`). Enable *Disable child process restrictions* in Developer Options.
- **ADB path fallback:** `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`

## CI APK Workflow Failure Runbook (`apk.yml`)

Inspect the failed job and step first:
```powershell
gh run view <run-id> -R RAGton/WinDroid-rocha --json status,conclusion,jobs
gh run view <run-id> -R RAGton/WinDroid-rocha --log-failed | Select-Object -Last 120
```

| Failed step | Typical root cause | Fix / check |
| --- | --- | --- |
| **`Kernel`** | C++/CMake/NDK `28.2.13676358` build error | Check compiler error in `--log-failed`; reproduce on Linux/macOS with `kernel/scripts/build.sh` |
| **`App`** | Kotlin compile error, missing resource key in `values/` or `values-zh-rCN/`, Rust `aarch64-linux-android` Cargo failure, or accidental `.w10p` bundled into CI APK | Run `app\gradlew.bat --no-daemon testDebugUnitTest` locally; check `git grep` for missing string keys and confirm `apk.yml` passes `-Pw10m.pack=` |
| **`Sign and prepare update manifest`** | Upstream `scripts/signing-lineage.bin` conflict with fork `ANDROID_KEYSTORE` (verified: run `#53107047044` failed here) or missing/invalid `ANDROID_KEYSTORE` / `ANDROID_KEYSTORE_PASSWORD` secret | Confirm `scripts/signing-lineage.bin` is absent and both secrets are valid base64/password (reference green run: `#53107076085`, `build` passed in `6m41s`) |

## Safe APK Installation & Reading `work\logs\`

Always install via [scripts/install_razr.ps1](../../../scripts/install_razr.ps1):

```powershell
.\scripts\install_razr.ps1 -ApkPath "<path-to-apk>" -Serial ZY22MTHMT6
```

- Verifies `adb devices -l` and checks model equals `motorola_razr_70`.
- Runs `adb install -r` first to preserve the unpacked ~3 GB Windows drive and user files.
- On `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, **stops safely without uninstalling** and saves diagnostics to `work\logs\razr-install-<yyyyMMdd-HHmmss>.log`.
- **Never pass `-Force` without explicit user backup confirmation:** `-Force` still requires typing `APAGAR` interactively.
- Confirm installed version after install:
  ```powershell
  adb -s ZY22MTHMT6 shell "dumpsys package run.w10m.app | grep -E 'versionName|versionCode|lastUpdateTime' | head -n 6"
  ```

### Reading `work\logs\razr-install-*.log`
Each failure log contains:
1. Header (`Timestamp`, `Device`, `Reason`)
2. Full `adb install -r` output
3. Full `adb logcat -d` dump

Filter the latest log quickly:
```powershell
$log = Get-ChildItem work\logs\razr-install-*.log | Sort-Object LastWriteTime -Descending | Select-Object -First 1
Select-String -Path $log.FullName -Pattern "INSTALL_FAILED|PackageManager|signatures|AndroidRuntime|FATAL|W10M" | Select-Object -Last 60
```

## Log-Guided Touch-Freeze Diagnosis & `TouchPolicy.kt` Criteria

Rendering (`Screen.kt` `HandlerThread("screen")`, `THREAD_PRIORITY_DISPLAY`) is decoupled from touch input (`Screen.onTouchEvent` → `MainActivity` → `Link.touch` → abstract Unix socket → `win32k/rim.cpp`). That is why animations can stay smooth while clicks freeze.

All `W10M.touch` logs are gated behind `Log.isLoggable("W10M.touch", Log.DEBUG)` (zero overhead when off). Capture on `ZY22MTHMT6`:

```powershell
adb -s ZY22MTHMT6 shell setprop log.tag.W10M.touch DEBUG
adb -s ZY22MTHMT6 logcat -c
adb -s ZY22MTHMT6 logcat -s W10M.touch
```

**Keep all `TouchPolicy` flags `false` by default** until reproducible `ZY22MTHMT6` logs satisfy the objective threshold below:

| Objective log evidence (`W10M.touch`) | Threshold to act | Flag / action |
| --- | --- | --- |
| `gear_down shown=false` with zero matching `screen_dispatch` | Repeated taps lost on hidden gear hit-box | Enable/wire `TouchPolicy.passHiddenGearToScreen` |
| `drop ... reason=no_frame` or `reason=zero_size` | Repeated drops during transition/resize | Enable/wire `TouchPolicy.deferUntilFrameReady` |
| `link_ack` shows high queue wait behind bursty `MOVE` events | Repeated **`queue_ms > 50 ms`** while `write_ms` stays low | Enable `TouchPolicy.coalesceConsecutiveMoves` (uses order-preserving `TouchOrderQueue`; never reorders `d`/`u`/`c`) |
| `link_drop no_socket` / `rejected` | Socket died or executor shut down | Inspect `Session` lifecycle and `kernel.log` (do not toggle coalescing) |
| `screen_dispatch` → `link_ack ok=true` in **`< 20 ms`** while UI stays frozen | Android input path is healthy | Keep all `TouchPolicy` flags **`false`**; escalate to `kernel.log` / `win32k/rim.cpp` / `dwm` (separate C++ PR) |

Reset debug tag when done:

```powershell
adb -s ZY22MTHMT6 shell setprop log.tag.W10M.touch INFO
```

## Performance Measurement (GPU ON vs OFF)

Run two passes in *Settings → System* with **"Draw apps and DWM with the GPU"** OFF (WARP) and ON (Vulkan `pntgpu`):

```powershell
adb -s ZY22MTHMT6 shell setprop log.tag.W10M.frames DEBUG
adb -s ZY22MTHMT6 logcat -s W10M.frames W10M.touch
adb -s ZY22MTHMT6 shell dumpsys meminfo run.w10m.app
adb -s ZY22MTHMT6 shell dumpsys gfxinfo run.w10m.app
```

Acceptance target: zero taps missing `link_ack`, `<100 ms` from `screen_dispatch` to `link_ack`, and no regression in FPS or total PSS RAM vs `0.8.1`.
