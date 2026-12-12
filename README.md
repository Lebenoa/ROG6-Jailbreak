# ROG6 — ASUS AI2201 Customization Monorepo

All jailbreak/customization work for the ASUS ROG Phone 6 (AI2201, `CN_AI2201`, WW 34.0210.0210.276, Android 14, kernel 5.10, KernelSU root).

## How to get root without unlocking the Bootloader

**Recommended — InfinityCore Timer route (CVE-2026-98260), verified on this device:**
1. Download and install a KernelSU-family root manager — **[KernelSU Next](https://github.com/KernelSU-Next/KernelSU-Next) recommended** (any KernelSU-family manager works: KernelSU, KernelSU Next, BakaSU/ReSukiSU, KowSU…). Leave it alone for now.
2. Install Shizuku and start it (e.g. over ADB) — the Timer engine runs as a shell tool over Shizuku.
3. Download and install [Sesame](https://github.com/Haoyu-UT/sesame-root) (formerly GhostLock) and open the app; grant it Shizuku access when Sesame asks (Shizuku app → allow).
4. Get the kernel offset profile:
   - **RECOMMENDED** Generate the profile yourself.
   - Only if you are sure your device is the exact same build as mine (WW `34.0210.0210.276-0` AI2201): use [offset-v3.conf](./offset-v3.conf) — the schema v3 profile regenerated in-app from this repo's `firmware/` images; it carries the complete `timer` block this route needs (the original [offset.conf](./offset.conf) is schema v2 and current Sesame refuses it — see the Schema note). Wrong profile may not work or even restart your device.
5. In Sesame pick the Timer route (listed as "… (via Shizuku)") and press Run. One attempt per boot: a failed plant parks the engine and only a reboot clears it — reboot and retry.
6. Open the manager: it should say `Working` with `Jailbreak mode`.

**Why it is recommended:** easier and faster on Run — its trigger is a fixed sequence (arm a per-thread CPU timer on a non-leader thread, fail `exec()`) whose stale timerqueue node is ordered by an atomic gate rendezvous, so the cred stores land on the first attempt and the handoff completes in about a second: no multi-threaded race, no retry loop, no anchor collateral windows (the GhostLock route races futex-PI requeue against the rt_mutex stamp). Sesame offers the route when the loaded profile carries a complete `timer` block; a failed plant parks the engine — a reboot is the only cleanup. The GhostLock native route (CVE-2026-43499) is verified here too.

### Deprecated method — GhostLock native route (CVE-2026-43499, verified but slower)

1. Download and install a KernelSU-family root manager — **[KernelSU Next](https://github.com/KernelSU-Next/KernelSU-Next) recommended** (any KernelSU-family manager works: KernelSU, KernelSU Next, BakaSU/ReSukiSU, KowSU…). Leave it alone for now.
2. Download and install [Sesame](https://github.com/Haoyu-UT/sesame-root) (formerly GhostLock) and open the app.
3. Get the kernel offset profile:
   - **RECOMMENDED** Generate the profile yourself.
   - Only if you are sure your device is the exact same build as mine (WW `34.0210.0210.276-0` AI2201): use [offset-v3.conf](./offset-v3.conf) — the schema v3 profile regenerated in-app from this repo's `firmware/` images. The original [offset.conf](./offset.conf) is schema v2 and current Sesame refuses it (see the Schema note). Wrong profile may not work or even restart your device.
4. Load the profile into the Sesame app, scroll to the bottom, click run, wait a while.
5. Open the manager: it should say `Working` with `Jailbreak mode`.

**Provenance:** nothing for this device is published upstream — the port is my own work. The [offset.conf](./offset.conf) profile and the GhostLock exploit port (CVE-2026-43499) for `5.10.205-android12-9-00034-g4f7845197313-ab11959366` were found and derived by me; upstream Sesame ships no ROG Phone 6 profile (its 5.10 coverage is other vendors' builds).

**Schema:** `offset.conf` is old **schema v2**. Current Sesame accepts schema v3 only and *refuses* v1/v2 documents rather than upgrading them, so the file will not load as-is. Convert it with upstream's retired-key mapping (sesame-root `docs/kernel_profiles/PROFILE_SCHEMA.md`, "Earlier formats (retired)"), or regenerate in-app from this repo's [firmware/boot.img](./firmware/boot.img) + [firmware/xbl_config.img](./firmware/xbl_config.img) (**Parse image** emits a v3 document). The repo now ships that regeneration as [offset-v3.conf](./offset-v3.conf): generated on-device from `firmware/boot.img` + `firmware/xbl_config.img`, reproducing the v2 geometry exactly (anchor `0x2a38598`, scratch `0x2a38600`, `waiter_shift = -2`, stride 960, collisions 8, every symbol offset), so same-build readers can load it directly; `offset.conf` stays as the historical v2 record.

**Note:** exploit-based root is not persistent — re-run the exploit (via Sesame, either route) after every reboot.

## What can you do with it?

Implemented in this repo; everything below is verified on the device except where marked otherwise:

- **Change the system font to anything** — [FontKit](./fontkit) (Shizuku-based font switcher) installs any TTF as the system font with two taps, no root prompt. Thai + Latin verified (Kanit). Full guide: **[`docs/FONT-CHANGE.md`](./docs/FONT-CHANGE.md)**
- **Install custom themes** — bypass the ThemeApp signature allowlist with the patched APK (`apk/ThemeApp-patched.apk`, see `docs/THEME-FORMAT.md`) and apply any theme zip. Full guide: **[`docs/CUSTOM-THEME.md`](./docs/CUSTOM-THEME.md)**
- **Run KernelSU modules systemlessly** — e.g. the included [`ksu-module/font-fallback-remap`](./ksu-module) remaps any script's font-fallback family (Thai example included) and patches SELinux policy so fonts can be managed without root.
- **Dump any partition for backup/RE** — `dd if=/dev/block/by-name/<part> of=...` as root (`firmware/` holds this device's `boot.img`, `uefi.img`, `xbl_config.img`).
- **Manage device config without root prompts** — Shizuku + the shell-uid service route (FontKit's approach) for settings writes, SELinux-labeled file management, framework restarts.

## What you can't do

Proven impossible on this device (see the verdict docs — these are walls, not gaps):

- **Unlock the bootloader.** ASUS's unlock servers allowlist devices at login (`docs/UNLOCK_ATTEMPT_FINAL.md`), and the unlock state itself is authoritative inside TrustZone on this security-fused device — patching the devinfo partition does nothing because ABL never reads it back (`docs/DEVINFO_UNLOCK_VERDICT.md`). The only remaining paths (ASUS official unlock — discontinued; a signed-token leak) are not actionable.
- **Flash a patched boot image / get persistent root that way.** Follows from the above: no unlock → `fastboot flash` is refused, and verified boot still checks signatures.
- **Sideload fonts into the ZenUI font picker.** The picker's list is store-provisioned, not a package scan — sideloaded `com.monotype.android.font.*` packages never appear (tested; `docs/THEME-FORMAT.md`). Fonts must go through FontKit or the root route.
- **Escape re-running the exploit.** Root dies at every reboot (see note above); there is no persistent root on a locked, fused device.

**Untested, no promises:** Play Integrity / root-hiding (ZygiskNext + Zygisk-Assistant are linked but untested here); SELinux-enforcing restore after the exploit (it runs with enforcing=0).

## What this repo contains

| Item | What it is |
|---|---|
| `offset.conf` | Kernel offset profile for `5.10.205-android12-9-00034-g4f7845197313-ab11959366` — the GhostLock root input (schema v2 — historical record; current Sesame refuses v1/v2, see the Schema note) |
| `offset-v3.conf` | The same profile regenerated as schema v3 by Sesame's on-device Parse image from `firmware/boot.img` + `firmware/xbl_config.img`; geometry cross-checked against `offset.conf` — the loadable input for current Sesame |
| `fontkit/` | Complete Android Studio project of **FontKit** (`com.fontkit`): Shizuku UserService font switcher (source + AIDL + manifest; APK builds with SDK + JDK 21) |
| `apk/ThemeApp-patched.apk` | ASUS ThemeApp with the signature-allowlist SHA1 patched (the custom-theme enabler) |
| `apk/pt-key.keystore`, `apk/ThemeDatabase.db` | The signing key (cert SHA1 `37574b40…`, alias `pt`, storepass `ptkey123` — matches the SHA1 patched into the dex) + theme registry DB used for the theme route |
| `docs/*.md` | 6 verdict/report documents: bootloader-unlock RE + attempts, ThemeApp/flipfont format + patching flow, ABL security analysis |
| `firmware/boot.img`, `firmware/uefi.img`, `firmware/xbl_config.img` | md5-verified slot-b dumps of this device: WW `34.0210.0210.276-0` release-keys (`UKQ1.230924.001.WW_Phone-34.0210.0210.276-0`), Android 14, kernel `5.10.205-android12-9-00034-g4f7845197313-ab11959366` (2024-06-12), OS build 2024-08-01, active slot `_b` |
| `fonts/kanit-*.ttf` | Kanit Regular + Bold — the font actually installed and verified on the device (Route 2 example in the guide) |
| `fonts/fontpack/` | Dissected Flipfont store-package templates (`chakrapetch/` unpacked, `manrope-template/`) + store TTFs (Chakra Petch, Manrope) — the format reference; nothing else uses this |
| `ksu-module/font-fallback-remap/` | Installable KernelSU module: remap the last-resort font-fallback family for **any script** (ships a Thai example) + `sepolicy.rule` enabling non-root font management via FontKit |

~930 files / 116 MB. Everything referenced by the guide ships in the repo; nothing else required.

Pull the original `ThemeApp.apk` yourself (rooted): `adb shell su 0 cp /system/priv-app/AsusThemeApp/AsusThemeApp.apk /sdcard/Download/`

## Key knowledge

- **Font changing (the how-to):** [docs](./docs/FONT-CHANGE.md)
- **Custom themes (the how-to):** [docs](./docs/CUSTOM-THEME.md)
- **Theme format + flipfont internals:** [docs](./docs/THEME-FORMAT.md)
- **Bootloader/unlock verdicts:** [docs/DEVINFO_UNLOCK_VERDICT.md](./docs/DEVINFO_UNLOCK_VERDICT.md)
- **Font install routes:** no-root picker = store fonts only; any TTF = FontKit app or manual root route (see [docs/THEME-FORMAT.md](./docs/THEME-FORMAT.md))

## Building FontKit

Requires Android SDK (platform-34 + build-tools 34.0.0) and Gradle 8.7 with JDK 21 (JDK 25 unsupported by Gradle 8.7). SDK/gradle were removed from the repo (re-downloadable) — see `docs/THEME-FORMAT.md` for the exact versions used.
