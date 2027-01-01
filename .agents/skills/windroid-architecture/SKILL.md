---
name: windroid-architecture
description: >-
  Architectural overview, subsystem boundaries, drive lifecycle, socket
  protocol compatibility, Rust scope limits, and non-negotiable invariants for
  WinDroid (RAGton/WinDroid-rocha). Use when working on the user-mode NT kernel
  (`kernel/`), DComp/WARP/Vulkan graphics, ARM32 dynarmic translation, Android
  app bridge (`app/`), image/pack crates (`crates/`), companion apps (`apps/`),
  or Android-apps-in-Windows integration.
---

# WinDroid Architecture

WinDroid runs unmodified **Windows 10 Mobile ARM64 (build 10.0.15254)** inside an ordinary non-root Android app (Android 12–16, **4 KB memory pages required**; 16 KB pages cannot run Windows). Every Windows process is a forked Linux process running ARM64 code directly on the CPU; `seccomp` traps `svc` instructions as `SIGSYS`, and the C++ user-mode NT kernel (`libpocketnt.so`, derived from PocketNT) handles them in-process over shared session memory.

For the full subsystem map, boot sequence, drive lifecycle markers, socket protocol table, and research-note index, read [references/subsystem-map.md](./references/subsystem-map.md).

## Non-Negotiable Invariants

1. **Repo hygiene (`AGENTS.md`, `CONTRIBUTING.md`):**
   - Never commit Microsoft files, anything from `work/` or `ref_program/`, keys, or `.w10p` packs.
   - Always run `python scripts/check_tree.py` before committing.
   - Sign off every commit with DCO (`git commit -s`).
2. **Microsoft files stay untouched on disk:**
   - Do not modify system files in the image. The only documented in-memory patch is in `wowarmhw.dll` (`msr tpidr_el0, x?` → `nop` `D503201F`, because the translation engine owns the 32-bit TEB pointer).
3. **Fail loudly on missing syscalls:**
   - An unimplemented NT/win32k syscall logs its name and arguments and returns a failure status. Never pretend success or replace waits with sleeps.
4. **Input stack boundary:**
   - Never set `EnableMitInputProcessing` in the registry/image; keeping it unset keeps window messages and CoreMessaging in user mode (`MinUser.dll`) so only ~10 `NtRIM*` calls are required.
5. **Pinned driver/app checksums:**
   - Changes inside `kernel/driver/{umd,speaker,camera,forwarders}` or `apps/` alter compiled binaries whose SHA-256 checksums are pinned in `crates/w10m-image/profiles`. Rebuild with the exact toolchain (**Zig 0.17.1** + **LLVM/lld 22**), test, and update the pinned checksums.
6. **One session per drive:**
   - Never run two Windows sessions against the same unpacked drive; a second session corrupts the registry journal.
7. **Stable internal identifiers:**
   - Keep `run.w10m.app`, `CN=W10M`, `W10MApps`, `C:\Programs\W10M`, `windows.w10p`, `.w10m-image`, `w10m.*`, and `W10M*` unchanged. Renaming `run.w10m.app` or package identities orphans >2 GB of installed Windows data.
8. **Docs and localization parity:**
   - Keep `docs/research/NN-*.md` numbering intact. Update both English and `*.zh-CN.md` docs together, and keep user-visible strings synced across `app/src/main/res/values/` and `values-zh-rCN/` (plus `values-pt-rBR/` in this fork).
9. **Process termination safety:**
   - Never send `SIGKILL` to a thread inside a kernel call; terminate only at syscall boundaries. If Android kills a process mid-call, recover locks and restart Windows cleanly.

## Language & Optional Rust Module Scope (`docs/DESIGN.md` §3.1, §3.10)

- **Keep `kernel/` in C++:** NT, `win32k`, DComp, and session hosting stay in C++ (derived from ~30k lines of PocketNT). **Do not rewrite the kernel core in Rust.**
- **Allowed Rust scope (`crates/`):** cleanly bounded libraries and tools only — `w10m-image` (drive builder), `w10m-pack` (block-indexed packer/unpacker), `w10m-{screen,sound,camera}` (Android media/display JNI bridges), and optionally a future ARM32 translator *only* if `dynarmic` proves insufficient.
- **Android host layer (`app/`):** Kotlin. Keep launcher/notification extensions on the Android side so the compositor and NT kernel remain isolated.

## Key Constraints to Remember

- **32-bit (ARM32) apps** run via Microsoft WOW64 + `dynarmic` translation (`kernel/src/wow/`). ARM64 processes never load the translator.
- **32-child-process limit** (`PhantomProcessList`): Android 12+ kills child processes past 32 unless *Disable child process restrictions* is enabled in Developer Options.
- **Screen resources:** the image contains shell resources for `1440x2560` only; native device resolutions rely on read-only fallback in `kernel/src/fs.cpp` (`resolve_nt_path`).
- **Socket protocol extensions:** the kernel ignores unknown line prefixes (`docs/DESIGN.md` §3.9). Note that `B` is already reserved for Battery — never reuse `z/T/k/B/N/Z/V/M/A/r/X` when adding future launcher/badge messages.
- **Reporting honesty:** distinguish what was measured on a device/VM, what was read from code, and what is inferred; report unrun tests as not run.
