# ASUS ZenUI Theme Format — Investigation Results

## Format (Android 14 ZenUI 6, ROG Phone 6 / AI2201)

A ZenUI theme = **one ZIP** (actually an unsigned APK-styled zip) containing:

```
theme.zip
├── AndroidManifest.xml          # binary AXML; package="com.asus.themes.<sku>"
│                                # uses-library com.asus.themes.dummy (reversed string)
├── assets/
│   ├── manifest.json            # PLAIN - the module map
│   ├── info.json                # PLAIN - {name, author, description}
│   ├── info.<locale>.json       # localized metadata
│   ├── com.android.settings.apk       # ENCRYPTED overlay
│   ├── com.android.systemui.*.apk     # ENCRYPTED overlays (lockscreen, qs, volume, charging)
│   ├── com.asus.contacts.apk          # ENCRYPTED
│   ├── com.asus.v2.launcher.zip       # ENCRYPTED - launcher icons/animations
│   ├── com.asus.livewallpaper.apk     # ENCRYPTED
│   └── previews2/*.webp.1.enc         # ENCRYPTED previews
├── res/drawable-xxhdpi/ic_launcher.png
└── resources.arsc
```

## manifest.json schema

```json
{
  "sku-id": "th01010521004",
  "theme-module": [
    { "asset-path": "com.asus.contacts.apk", "package-name": "com.asus.contacts" },
    { "asset-path": "com.asus.v2.launcher.zip", "package-name": "com.asus.launcher" },
    { "overlay": "<rro-pkg>", "asset-path": "..." }   // for RRO-style modules
  ],
  "restricted": false,
  "encryption-key": 1,
  "template-id": "23.8.2022.10.07.09.59"
}
```

## Encryption (defeated)

- **AES-128-CBC, PKCS5 padding, static key** — used for ALL shipped overlay assets
- Key:   `x7QfTbkoIh7JPwStEXGI3A==` (base64) = `c7b41f4db928221ec93f04ad117188dc`
- IV:    `YXN1cyMxMjM0AAAAAAAAAA==` = ASCII `"asus#1234"` + 7 NUL bytes
- Community-verified: github.com/zhy8388608/ASUS_Theme_Decrypt_Tool
- Verified on-device: decrypted texas + 5 store themes → all valid PK zips/APKs
- Preloaded `/system/etc/AsusTheme/themes/*.zip` use `.1.enc` entry-name suffixes;
  store-downloaded zips use bare names — same static key for both

## Theme storage locations (device)

| Where | What | Writable by adb? |
|---|---|---|
| `/system/etc/AsusTheme/themes/*.zip` | preloaded themes (texas, batman, diablo, omni, simplyclassic) | NO (root only) |
| `/sdcard/Android/data/com.asus.themeapp/files/themes/*.zip` | store downloads | YES |
| ThemeApp SQLite `downloaded_list` table | registry for My Themes/Downloaded tab | NO (signature-perm provider, app not debuggable) |

## Apply chain (from jadx decompile of ThemeApp + ThemeService)

1. My Themes → Downloaded tab = `downloaded_list` DB table (sku-id rows)
2. Applying sku → resolve file: `/system/etc/AsusTheme/themes/<sku>.zip` (preloaded) else `files/themes/<sku>.zip`
3. Open zip → for each `theme-module`: read `asset-path` entry → AES-decrypt (static key) → install overlay resource APK / launcher zip
4. Launcher zip: `com.asus.themes.<name>/{launcher_ic_anim/*, drawable/*, info.json, animated_info.json, ic_launcher.png}` (299 files in texas)
5. ThemeService (`com.asus.theme.provider`) = status provider (is_light_theme, theme color URIs) for system components

## Custom theme route — FINAL verdict (2026-11-11)

**The wall:** `x1.b.q()` hardcodes the signing-cert SHA1 allowlist:
`6b16979905b73b62dc0aa4c038149cca5a1df0ad` = **ASUS AMAX Key** (CN=ASUS AMAX Key,
O=ASUS, cert valid 2013-2040, verified with keytool on texas theme's `AMAX.RSA`).
`v(sku)` = `x1.b.o(file) && (preloaded || !u(sku))`; `o()` = APK parse + **cert-hash
allowlist**. Any theme not signed by the AMAX key → "This theme pack is illegal,
remove it" + DB row deleted.

**Dead-end ladder (all tested):**
1. Repack without META-INF → NPE → illegal
2. Self-signed (jarsigner, PT.SF/RSA) → cert hash ≠ allowlist → illegal
3. Original AMAX.SF/RSA + original MANIFEST.MF (stale digests — never checked on read,
   apply uses plain ZipFile) → **fails at collectCertificates**: AMAX.SF carries
   `X-Android-APK-Signed: 2`, demands a v2 block; repack strips it → SecurityException
4. Can't edit AMAX.SF (RSA-signed), can't remove the v2 attr, can't produce the v2
   block (no private key), can't forge SHA-1 of the cert

**Also defeated along the way (necessary but insufficient):**
- `u(sku)`: DB row `size` + `last_modified` must byte-exact-match file `length()` +
  `lastModified()` (ms). Solution: pad entry `assets/pad.bin` (ZIP_STORED, 106 B
  overhead) → exact size; `touch -d @<epoch>` → exact mtime. Both verified working —
  the check passes but the cert check still kills it.

**State of the art for no-root modification:**
- Decrypt any theme (static AES key) ✓
- Modify/re-encrypt content ✓
- Exact size/mtime matching ✓
- Signature allowlist ✗ — **hard stop without root** (patch the hash in
  ThemeApp/oat, or KernelSU, or ASUS's key)

**Remaining legit uses of the crack:**
- Asset extraction/reuse (wallpapers, icons, animations from any theme)
- Understanding the format (done — everything above)

## Custom theme route (earlier notes, superseded)

1. **Decrypt a stock theme** (done — texas fully plaintext in `texas-plain/`)
2. **Replace icon/drawable content** inside `com.asus.v2.launcher.zip` + overlay APK resources
3. **Re-encrypt** with the same static AES key + IV
4. **Pack** with manifest.json (sku-id unique), info.json
5. **Install**: the blocker is the `downloaded_list` DB row (ThemeApp won't list foreign zips)
   - Possible bypasses to test: deep link `asusthemes://themes/detail?id=<sku>` (needs store DB hit), or ThemeApp detecting changed files on rescan (unconfirmed)

## BREAKTHROUGH (2026-11-11, root route) — signature allowlist BYPASSED
With KernelSU root + bind-mount APK swap:
0. Pull the original ThemeApp yourself (rooted): `adb shell su 0 cp /system/priv-app/AsusThemeApp/AsusThemeApp.apk /sdcard/Download/` — not shipped in the repo.
1. Patch classes.dex of AsusThemeApp: replace hardcoded SHA1 `6b16979905b73b62dc0aa4c038149cca5a1df0ad` (ASUS AMAX) with OUR cert's SHA1 (`37574b40f57734b67e12b5f72de0dcb2ce1dd2d8` = `apk/pt-key.keystore`, alias `pt`, storepass `ptkey123` — kept in repo).
   - CRITICAL DETAILS:
     a) The new SHA1 hex string MUST keep the dex string pool sorted ('600' < new < ':'). The working `37574b40…` cert violates this in theory but WORKS in practice (verified end-to-end) — string-pool order in the patched dex was manually kept consistent. If ART crashes with "Out-of-order string_ids", mine a keypair whose cert SHA1 starts with `6b`.
     b) dex header checksum = adler32 over bytes [12:] (NOT [32:]!); sha1 signature field @12 = sha1(bytes[32:]).
     c) Patch the APK IN-PLACE (same byte length): dex is STORED (compress_type=0) → patch bytes + fix CRC32 in local header (lx+14) AND central dir (cd+16). Python zipfile rewrite breaks ART ("Bad checksum" mismatches).
2. Bind-mount patched APK over /system/priv-app/AsusThemeApp/AsusThemeApp.apk (chcon u:object_r:system_file:s0 first).
3. rm /data/dalvik-cache/arm64/system@priv-app@AsusThemeApp@AsusThemeApp.apk@classes.* before relaunch.
4. Sign custom theme zip (uber-apk-signer, v1+v2) with the MINED key, push to files/themes/, register row in ThemeDatabase.db `downloaded_list` (size + last_modified ms must match).
5. ThemeApp runs with patched dex; theme listed; "Apply all" SUCCEEDS - verified end-to-end (Chakra Test theme applied, icons re-skinned, DB row survives).

## Flipfont / Thai fallback - final knowledge (2026-11-11)
- ZenUI font picker (Settings > Display > Font style) = lists ONLY the default font + 3 built-in store fonts (Rajdhani /system/app/FlipfontRajdhani, Manrope /system/app/FlipfontManrope, Oxanium /system/app/FlipfontOxanium; hardcoded list in ROG Settings MonotypePreference; sideloaded com.monotype.android.font.* packages do NOT appear. Chakra Petch on this device = store-installed later, NOT factory).
- The picker applies fonts by copying TTFs to /data/system/mt_fonts/0/<pkg>/DroidSans.ttf(+Bold) + settings global flipfont_settings_name/path. Dir perms: mt_fonts/0 = 777 but SELinux blocks shell writes (only system uid writes).
- Flipfont = the USER FONT: it becomes the default sans-serif for ALL covered scripts (Thai incl.) in EVERY app (Chrome + Facebook verified) - it does NOT touch /system fonts.xml or the und-Thai Noto families; those remain as last-resort only.
- ANY font no-root via picker is limited to store fonts. ANY TTF (e.g. Kanit from Google Fonts) via root: mkdir mt_fonts/0/kanit + cp TTFs as DroidSans*.ttf + chown system:system + chcon flipfont_data_file + settings put global flipfont_settings_name/path. Framework restart is OPTIONAL (root convenience): apps resolve the flipfont LAZILY at their own process start - newly launched apps get the new font immediately, running apps on relaunch, no reboot needed. Survives reboot (state on /data). VERIFIED with Kanit Regular+Bold, incl. no-root apply visible in newly launched apps WITHOUT any restart.
- Obfuscated monotype TTFs in font APK assets (scrambled table tags) are NOT required - plain TTFs load.

## FontKit app (2026-11-11)
- com.fontkit = Shizuku UserService font switcher. Source: `fontkit/src` (monorepo). APK: `fontkit/src/app/build/outputs/apk/release/app-release.apk` (92KB, debug keystore).
- Flow: bindUserService (component = FontServiceImpl, a Binder stub class - NOT an android.app.Service; Shizuku requires the IBinder itself) -> listFonts/installFont/applyFont/restartFramework run as shell uid.
- Settings read/write from shell-uid service MUST use the 'settings' binary (ContentResolver putString fails: calling package uid mismatch). 
- restartFramework = 'su -c stop' (plain stop = "Must be root" on this build) via KernelSU-granted com.android.shell; kills adbd (wireless adb dies with framework - reconnect via fresh mdns port after each apply).
- Verified end-to-end: kanit apply -> restart -> 'Current: kanit' + system-wide Kanit rendering -> survives reboot.
- Requires: thai_chakra_fallback KSU module (sepolicy.rule: shell->flipfont_data_file write + post-fs-data chmod 777 mt_fonts dirs).
