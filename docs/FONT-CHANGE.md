# Font Change Guide — ASUS ROG Phone 6 (AI2201)

Change the system-wide font on Android 14 (WW `34.0210.0210.276-0`) on a **locked bootloader** — no unlock, no boot patch. All routes verified end-to-end on this device.

## Background: how fonts work on this device

ASUS ships a Monotype "Flipfont" layer on top of AOSP fonts:

- The ZenUI font picker (**Settings → Display → Font style**) lists the **default font + 3 built-in store fonts**: the default system font, **Rajdhani** (`/system/app/FlipfontRajdhani`), **Manrope** (`/system/app/FlipfontManrope`), **Oxanium** (`/system/app/FlipfontOxanium`). It is not a package scan — sideloaded `com.monotype.android.font.*` packages never appear. Tested: a correctly-built Kanit Flipfont APK installed fine and the picker ignored it. (Chakra Petch shows on this device only because it was store-installed at some point — it is NOT factory.)
- The active font lives in two settings keys + one directory:
  - `settings global flipfont_settings_name` — display name
  - `settings global flipfont_settings_path` — e.g. `/data/system/mt_fonts/0/kanit`
  - that directory contains `DroidSans.ttf` (regular) and `DroidSans-Bold.ttf` (bold)
- The Flipfont font becomes the default `sans-serif` for **every script the TTF covers** in **every app** (Chrome, Facebook — verified with Thai + Latin). Stock `und-Thai` Noto families remain only as last-resort fallback.
- Plain TTFs work — the Monotype obfuscation in store fonts is **not** required.

## Route 1 — FontKit app (recommended, no root prompt)

**With root up, FontKit also shows a "FALLBACK FONTS" section** (below the list) — works for ANY script, not just Thai. The [`font-fallback-remap`](../ksu-module) module magic-mounts its `system/fonts/` over `/system/fonts` at boot and ships a full copy of the stock `fonts.xml`, so **any `/system/fonts/Noto*` file can be shadowed** with a replacement. Existing slots (Thai Noto set) show **Replace**; **+ Add / replace other script slot** picks any of the ~100 system font files (Arabic, Bengali, CJK, …) to shadow. Pick a TTF, reboot — script text not covered by your user font now renders with the replacement. Caveat: the font parser may ignore a TTF whose internal family name doesn't match the slot's expected name (the module's Thai TTFs are name-rewritten Chakra Petch for this reason).


[FontKit](../fontkit) is a Shizuku-based font switcher. Build it (see README "Building FontKit"), install the APK, then:

1. Start Shizuku (wireless debugging), open FontKit — it connects automatically.
2. **Add font from TTF file** → pick any `.ttf` from Downloads. It installs into `/data/system/mt_fonts/0/<name>/` with the right perms + SELinux label.
3. Tap **Apply** → sets the two settings keys. If root is up, FontKit asks: **Restart** the framework (switches **all** apps at once, ~20 s outage) or **Skip** it.
4. The font applies **per app, lazily**: every app reads `flipfont_settings_name/path` when its **process starts**. Most apps are killed when you leave them (cached-app memory reclaim), so simply **closing and reopening** shows the new font. Apps that stay resident in memory keep the old font until their process actually restarts — either reopen after Android evicts them, or force-stop them (Settings → Apps → Force stop, or `adb shell am force-stop <pkg>`). Survives reboot.

**Requirements:**
- Shizuku running (wireless debugging; Porter or the Shizuku app both work)
- The [`font-fallback-remap`](../ksu-module) KernelSU module installed — its `sepolicy.rule` grants the `shell` domain write access to `flipfont_data_file` (SELinux blocks it otherwise), and its `post-fs-data.sh` keeps the `mt_fonts` dirs world-writable
- First-time setup of that module = root (one time; see below). After that, FontKit never asks for root.

## Route 2 — manual, with root (the 5 commands)

Works without Shizuku or FontKit, straight from adb:

```bash
# 1. push your font
adb push Kanit-Regular.ttf /data/local/tmp/
adb push Kanit-Bold.ttf   /data/local/tmp/
# 2. install as system font (root)
adb shell su 0 sh -c 'mkdir -p /data/system/mt_fonts/0/kanit &&
  cp /data/local/tmp/Kanit-Regular.ttf /data/system/mt_fonts/0/kanit/DroidSans.ttf &&
  cp /data/local/tmp/Kanit-Bold.ttf    /data/system/mt_fonts/0/kanit/DroidSans-Bold.ttf &&
  chown system:system /data/system/mt_fonts/0/kanit /data/system/mt_fonts/0/kanit/* &&
  chmod 644 /data/system/mt_fonts/0/kanit/* &&
  chcon u:object_r:flipfont_data_file:s0 /data/system/mt_fonts/0/kanit/*'
# 3. point the settings at it
adb shell "settings put global flipfont_settings_name Kanit"
adb shell "settings put global flipfont_settings_path /data/system/mt_fonts/0/kanit"
# 4. (optional, root) framework restart to convert ALL running apps at once
#    - without it, apps launched FROM NOW ON get the new font; running apps need relaunch
adb shell "su -c 'stop; sleep 2; start'"
```
Without root, skip step 4: the settings change alone is enough for newly launched apps.

Notes:
- `stop`/`start` **require root** on this build (plain shell `stop` = `Must be root`).
- Bold variant is optional; without `DroidSans-Bold.ttf` bold text falls back to faux-bold.
- Font name/dirname: `[a-zA-Z0-9_]+`, lowercase by convention.

## Route 3 — the ZenUI picker (no root, store fonts only)

**Settings → Display → Font style** → pick the default / Rajdhani / Manrope / Oxanium. Nothing else is installable here — see the Background section. This route manages its own `mt_fonts` dirs; using it will switch you back to a store font.

## Building your own font pack (why you probably shouldn't)

`fonts/fontpack/` contains a dissected store font package (`chakrapetch/` unpacked, `manrope-template/`). A Flipfont package = APK with `assets/fonts/*.ttf` + `assets/xml/<name>.xml` descriptor, package name `com.monotype.android.font.<name>`, **no activities**, `enabled=0`.

They install fine but are **invisible to the picker** (hardcoded store list) — the packs only matter if you want to study the format. To actually change fonts: Route 1 or 2.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Applied font, screen unchanged in an app | that app's process started before the apply and is still resident | just close and reopen the app; if the font still doesn't change, force-stop it (Settings → Apps) and reopen |
| Text blank/invisible in one app | app cached fonts at start | relaunch the app |
| `settings put` works but reverts after reboot | font dir missing/invalid → framework falls back | check `ls /data/system/mt_fonts/0/<name>/` has `DroidSans.ttf` |
| FontKit "mkdir failed (sepolicy rule missing?)" | `font-fallback-remap` module not installed | install it (Route 1 requirements), reboot once |
| `avc denied { write } shell → flipfont_data_file` in `dmesg` | module's `sepolicy.rule` not applied | reboot with module enabled; verify `ksud sepolicy patch` |
| Wrong file written but rendered anyway | TTF auto-detected by extension only | any valid TTF works; obfuscated Monotype fonts also work |

## Verified facts (2026-11-11)

- Kanit Regular+Bold via Route 2 → framework restart → system-wide Kanit in Chrome + Facebook (Thai loopless glyphs distinct from Chakra/Noto) → **survived reboot**
- FontKit end-to-end: bind → list → install TTF → apply → restart → `Current: kanit` → survives reboot
- Sideloaded monotype package (5 XML descriptor variants, correct-cmap TTFs, same-length package patch) → picker ignored it → Route 1/2 are the only real routes
