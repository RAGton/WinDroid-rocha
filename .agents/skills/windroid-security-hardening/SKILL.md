---
name: windroid-security-hardening
description: >-
  Security boundary, hardening invariants, and upstream-merge regression
  checklist for WinDroid-rocha. Use when auditing or modifying `WebPortal.kt`,
  update/download logic (`GitHubMirrors.kt`, `UpdateClient.kt`, `AppUpdater.kt`),
  permissions, `NotificationBridgeService`, blur/overlay UI, or merging/syncing
  upstream commits from WindySha/WinDroid.
---

# WinDroid Security & Hardening

## Real Trust Boundary (`SECURITY.md`)

- **Android's app sandbox is the only hard security boundary.** Windows 10 Mobile 15254 has no security updates (including EdgeHTML 15), shares session memory with the user-mode kernel, leaves registry ACLs unchecked, enables Developer Mode, and shares one machine identity / boot key across installations.
- Never advise using WinDroid for sensitive accounts, passwords, or untrusted pages.
- High-value vulnerabilities to guard against: escaping the Android sandbox, exposing files/APIs to other apps or the LAN without user consent, and path traversal in `WebPortal.kt` or `crates/w10m-pack`.

## Update & Download Hardening Invariants

- **Fork-only source:** `BuildConfig.IMAGE_REPO` and `BuildConfig.UPDATE_REPO` default to `RAGton/WinDroid-rocha` (`app/build.gradle.kts`), and `scripts/release_notes.sh` defaults to `RAGton/WinDroid-rocha`.
- **No third-party proxies:** `GitHubMirrors.proxies` must remain `emptyList()` (direct HTTPS to `github.com` only; `GITHUB_PROXIES` removed). Keep `open()` enforcing HTTPS-only redirects.
- **No upstream rotation lineage:** `scripts/signing-lineage.bin` stays removed in this fork so `AppUpdater` and `scripts/sign_apk.sh` trust only this fork's signing certificate.

## `WebPortal.kt` Hardening Invariants

1. **Localhost by default:** `allowLan` defaults to `false`, binding only to `127.0.0.1`.
2. **Token-gated LAN mode:** When `allowLan = true`, bind `0.0.0.0`, generate a 48-hex-char `SecureRandom` token, and verify all `/api/*` routes in constant time (`MessageDigest.isEqual`) via `X-WinDroid-Token`, `Authorization: Bearer`, or `?token=`. Only `/` and `/index.html` load without a token so the embedded JS can read `?token=` and call `apiFetch(...)` (no bare `fetch(...)` calls).
3. **Bounded resources:** Use bounded `ThreadPoolExecutor` (core 4, max 8, queue 16) returning `503 Service Unavailable` on saturation — never `Executors.newCachedThreadPool()`.
4. **Path-traversal defense:** Validate directory/file paths via `resolveSafeChild(root, rel)` (rejects `..`, null bytes, absolute paths, drive prefixes, and checks canonical containment) and sanitize names via `sanitizeFileName` (rejects empty, null bytes, `.`, and `..` while allowing multi-dot names like `app..v2.zip`).
5. **Regression tests:** Keep `app/src/test/kotlin/run/w10m/app/WebPortalSecurityTest.kt` green via `app\gradlew.bat --no-daemon testDebugUnitTest`.

## Upstream Merge / Cherry-Pick Regression Checklist

Run **every time** after merging or cherry-picking from `WindySha/WinDroid`:

```powershell
# 1. No upstream repo fallback reintroduced
git grep -n "WindySha/WinDroid" app/ scripts/ .github/   # expect 0 matches

# 2. No public third-party GitHub proxies reintroduced
git grep -n "GITHUB_PROXIES" app/                         # expect 0 matches

# 3. Upstream signing lineage stays removed
Test-Path "scripts/signing-lineage.bin"                   # expect False

# 4. WebPortal stays hardened (127.0.0.1 default, token auth, no bare fetch, bounded pool)
git grep -n "newCachedThreadPool\|await fetch(" app/src/main/kotlin/run/w10m/app/WebPortal.kt  # expect 0 matches
Push-Location app; .\gradlew.bat --no-daemon testDebugUnitTest; Pop-Location

# 5. Repository hygiene (no Microsoft binaries, keys, packs, or oversized files)
python scripts/check_tree.py                              # expect exit 0
```

Also verify manually on the merge diff:
- **Localization parity (`en` / `zh-CN` / `pt-BR`):** every new or changed user-visible string key exists in `app/src/main/res/values/strings.xml` **and** `values-zh-rCN/strings.xml` (plus `values-pt-rBR/strings.xml` when present).
- **Paired docs (`AGENTS.md`):** any change to `README.md`, `docs/DESIGN.md`, `SECURITY.md`, or `docs/research/NN-*.md` updates its matching `*.zh-CN.md` file in the same PR.

## Android 16 Launcher Integration Rules

- **Blur / Acrylic:** `View.setRenderEffect` blurs a view's *own* content, not the content behind it. For real behind-window blur on Android 12–16, use `Window.setBackgroundBlurRadius` / `FLAG_BLUR_BEHIND` with a translucent fallback when `WindowManager.isCrossWindowBlurEnabled()` is `false`.
- **Notifications (`NotificationBridgeService`):** Keep notification access strictly opt-in (off by default), local-only (nothing leaves the device), gracefully handled when disabled, and document the change in both `SECURITY.md` and `SECURITY.zh-CN.md` before merging.
