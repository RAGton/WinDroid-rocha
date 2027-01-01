# Security

## What to expect

Windows' programs run with the rights of the Android app that hosts them, and nothing more: Android's sandbox is the boundary.
The app asks for the camera and for the location (Android ties the names of Wi-Fi networks to it) only when they are used. It has
no access to your photos and files; the folders of Windows are offered to Android's Files app, not the other way round.

If you explicitly grant Android **Notification access** to the optional `NotificationBridgeService` (off by default), WinDroid reads
active notification titles, text, and package names **only in memory on this device** to display them in the launcher UI and calculate
per-app unread counts. Only the hashed app ID (`A` + 12 hex digits of SHA-256) and the clamped unread count (`0–999`) are sent over
the local abstract socket (`U <appId> <count>`) when Android apps are enabled in Windows. No notification content leaves the device.

Inside, the boundaries of Windows are only partly there:

- Apps cannot change `C:\Windows` and `C:\Programs`, and protected processes, tokens and capabilities are kept and checked. But the
  processes share memory with the kernel's state, so a program that means harm and avoids the kernel's system calls gets past all of
  it. An app container is no protection against such a program.
- Rights on registry keys are not checked yet.
- Windows' developer mode is on, so packages install without a signature that anybody vouches for.
- All installations have the same machine identity and the same boot key.
- Windows 10 Mobile has had no security updates for years, its browser engine included.

So do not sign in to accounts, type passwords, open pages or install packages that you do not trust.

## Reporting

Please report privately, with *Report a vulnerability* on the repository's Security page, not in a public issue. Of interest are
above all:

- ways for a Windows program to get more than the app has;
- ways for another Android app to reach the programs or files in WinDroid without the user;
- ways to make the unpacker (`crates/w10m-pack`) write outside of its folder.

That WinDroid does not enforce a boundary listed above is known. Only the latest version gets fixes.
