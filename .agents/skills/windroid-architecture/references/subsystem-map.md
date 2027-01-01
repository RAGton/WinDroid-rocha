# WinDroid Subsystem Map & Reference

## Folder Layout

| Path | Language | Role |
| --- | --- | --- |
| `kernel/src/nt/` | C++ | Memory, objects, NTFS-like files (`fs.cpp`), registry journal, ALPC, processes, tokens, PnP, `android.cpp` |
| `kernel/src/win32k/`, `dcomp/` | C++ | MinUser/CoreMessaging glue, `rim.cpp` HID touch, DirectComposition wrapping unmodified `win32kbase.sys` |
| `kernel/src/wow/`, `third_party/dynarmic/` | C++ | ARM32 translation entered at `wowarmhw.dll` `svc #0xffff` |
| `kernel/driver/` | C++, C | `umd`, `gpu` (`pntgpu` Vulkan), `speaker`, `microphone`, `camera`, `video`, `aac`, `wifi`, `phone8`, `forwarders` |
| `kernel/tests/` | C, shell | Small Windows test programs checked against `kernel/tests/expected` (needs drive + Android device) |
| `app/` | Kotlin | Android host app (`run.w10m.app`), `Session`, `Link`, `Screen`, `Device`, `WebPortal`, `AppUpdater`, `AndroidApps`, `TouchPolicy` |
| `app/overlay/` | Binaries | Small tracked Windows drivers/apps/patches (≤5 MB each) synced into APK and applied to drive on boot |
| `crates/w10m-image/` | Rust | Builds drive & registry hives from 347 ARM64 15254 `.cab` packages + profiles (`core`, `full`) |
| `crates/w10m-pack/` | Rust | Block-indexed packer/unpacker with per-block SHA-256 (`unpack`, `repair`, 3-way `update`) |
| `crates/w10m-{screen,sound,camera}/` | Rust | Native Android libraries (`libw10mscreen.so`, `libw10msound.so`, `libw10mcamera.so`) |
| `apps/` | C++ | Companion ARM64 apps (`calculator`, `photos`, `notes`, `clock`, `camera`, `browser`, `settings`) + `setup.exe` (`W10MApps`) |
| `scripts/` | Shell, PS1, Py | `build_image.sh`, `publish_image.sh`, `detect_image_update.sh`, `sync_overlay.sh`, `sign_apk.sh`, `check_tree.py`, `install_razr.ps1` |

## Drive Lifecycle (`filesDir/windows/c/` — `Windows.kt`)

### Staging & Atomic Unpack
- Download/import files under `filesDir/`: `windows.w10p` (complete pack), `windows.w10p.part` (in-flight import), `windows.w10p.dl` + `windows.w10p.dl.tag` (resumable HTTP download), `windows.w10p.tag`, `windows.w10p.sha256`.
- Unpacker writes into `filesDir/windows.part/` first and commits atomically into `filesDir/windows/`. If interrupted mid-commit, `filesDir/windows.part/.commit` remains and `Windows.ask()` returns `Ask.REPAIR`.

### Image & Overlay Markers (`filesDir/windows/`)
| Marker file | Purpose | Behavior if missing / mismatched |
| --- | --- | --- |
| `.w10m-image` | Written last by `w10m-pack` when unpack completes | `Windows.ask()` returns `Ask.INSTALL` (Windows cannot start) |
| `.w10m-tag` | Release tag of the unpacked `windows.w10p` | Treated as pre-tag-tracking image; eligible for update prompt |
| `.w10m-sha256` | SHA-256 of the unpacked release pack | Used by `hasImageUpdate()` to detect refreshed packs on the same tag |
| `.w10m-overlay` | Stamp of `overlay-manifest.tsv` bundled in the APK | Triggers incremental sync of `app/overlay/` into `filesDir/windows/c/` on boot |

### First-Start & Boot Markers (`filesDir/windows/c/Windows/System32/config/`)
| Marker file | `FirstStart` state | Meaning |
| --- | --- | --- |
| *(no `POCKETNT.JOURNAL`)* | `AHEAD` | Freshly unpacked drive; Windows has never booted yet |
| `POCKETNT.JOURNAL` present, no `POCKETNT.SETUP` | `BEGUN` | First boot started (`PhoneProvisioner` not finished); if interrupted, `Windows.ask()` returns `Ask.REPAIR` |
| `POCKETNT.SETUP` present | `DONE` | Initial OS provisioning complete (journal kept across image updates) |
| `POCKETNT.APPS` present | — | Built-in apps registered; unlocks audio endpoint announcement on next boot (`soundComesLater()`) |

## Boot Sequence

1. App checks 4 KB page size, child-process limit, and unpacks/repairs `windows.w10p` if needed.
2. App starts `libpocketnt.so` from `nativeLibraryDir` (Android only allows exec from `jniLibs`).
3. Kernel loads registry hives (read-only) + journal, performs `smss` work → `wininit` → `services` / `lsass` → `dwm.exe` (shell, status bar, nav bar) → `sihost` → `StartHost.exe`.
4. First boot runs Windows app registration alongside OOBE until `POCKETNT.SETUP` and `POCKETNT.APPS` exist.

## Graphics Pipeline

- **Default:** `dwmcore.dll` + unmodified `win32kbase.sys` composition, rendered by Microsoft **WARP** (CPU).
- **Optional GPU:** `driver/umd` (`pntd3d.dll`) forwards D3D11 to `pntgpu` (Vulkan process). Controlled by `POCKETNT_GPU` (`0`/`1`/app list). Falls back to WARP automatically if Vulkan features are missing or `pntgpu` dies.
- **Screen presentation:** `Screen.kt` renders on `HandlerThread("screen")` with `THREAD_PRIORITY_DISPLAY`, completely independent of the Android main/UI thread. `crates/w10m-screen` uses EGL/GLES 3.0 (`AHardwareBuffer` + `EGLImageKHR` on phones, banded upload + shader swizzle on VMs, NEON fallback).

## Input & Socket Protocol (`Link.kt` ↔ `host.cpp`)

Abstract Unix stream socket carrying newline-delimited text messages (plus FDs for screen, sound, camera):

| Prefix | Direction | Format / Meaning |
| --- | --- | --- |
| `z` | App → Kernel | `z <w> <h>` — view size (`0 0` when hidden) |
| `T` | App → Kernel | `T <ms> <count> [<id> <d\|u\|m\|c> <x> <y> ...]` — multi-touch snapshot (up to 10 fingers) → 64-slot ring → `win32k/rim.cpp` → `ISM.dll` → CoreMessaging |
| `k` | App → Kernel | `k <code> <0\|1>` — virtual key event |
| `B` | App → Kernel | `B <level> <plugged> <charging>` — **Battery** state from `Device.kt` (`-1` if no battery) |
| `N` | App → Kernel | `N <type> <metered> <validated> <ifnum>` — network state from `Device.kt` |
| `Z` | App → Kernel | `Z <tz>` — time zone from `Device.kt` |
| `V` | Kernel → App | `V <strength>` — vibration (`VibratorManager`) |
| `M` | App → Kernel | `M ...` — sensor samples (coalesced per sensor key in `Link.kt`) |
| `A` | Kernel → App | `A <id>` — open listed Android app (`STATUS_CANCELLED`, no Windows process) |
| `r` | App → Kernel | `r\t<program>` — launch program |
| `X` | App → Kernel | `X` — graceful Windows shutdown |

### Compatibility Rules for Future Extensions (Badges / Launcher)
- The kernel ignores unknown line prefixes (`docs/DESIGN.md` §3.9), so new prefixes are backward-compatible with older kernels.
- **Never collide with `z/T/k/B/N/Z/V/M/A/r/X`** (in particular, **do not use `B` for badges** because `B` is already Battery).
- Keep any new launcher/badge message lightweight and rate-limited (or on a separate non-blocking path) so high-frequency `T` touch events are never queued behind metadata updates.

## Android Apps in Windows (`docs/research/12-android-apps.md`)

- Written as loose `AppxManifest.xml` folders under `C:\Data\Programs\W10MAndroid`, registered via `setup.exe` (`mode=android`).
- Windows license policy caps **developer packages at 20 total** (4 Microsoft + 7 WinDroid apps → room for up to 8 Android-app packages, ~21 apps per package ≈ 165 apps before heavy packages).
- Single package updates fail with `80073cf6` / `80070057` above ~65.5 KB ESE tile transaction size; `setup.exe` falls back to remove + re-register (unpinning tiles).
- Launching hits `start_android_app()` in `kernel/src/nt/android.cpp`, sends `A <Id>` (first 12 hex chars of SHA-256 of package name), and returns `STATUS_CANCELLED`.

## Research Notes Index (`docs/research/NN-*.md`)

- `00-facts`: verified 15254 ARM64 environment and core decisions
- `01-image`: 347 `.cab`s, `update.mum`, PA30 manifests, `w10m-image`
- `02-kernel`: NT syscalls, 15254 diffs, audio (§26), vibration (§27), shared memory (§25)
- `03-shell`: `dwm.exe` shell, `sihost`, `UMgrLaunchShell`, `win32kbase.sys` DComp
- `04-arm32`: WOW64 + `dynarmic`
- `05-app-packaging`: `w10m-pack`, 3-way updates, `targetSdk`, `SharedFiles`
- `06-provisioning`: OOBE, `W10MApps`, code signing, app repair
- `07-graphics`: WARP, `pntd3d`, `pntgpu` Vulkan, resolution fallback
- `08-input`: MinUser, CoreMessaging, `EnableMitInputProcessing=0`, `NtRIM*`
- `09-camera`: Camera2, MediaCodec video/AAC, `pntcamera`/`pntvideo`
- `10-wifi`: Android Wi-Fi reflection
- `11-apps`: companion C++ XAML apps & `setup.exe`
- `12-android-apps`: multi-app Appx packages & `A <Id>` bridge
