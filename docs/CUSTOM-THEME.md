# Custom Theme Guide — ASUS ROG Phone 6 (AI2201)

Install **your own ZenUI theme** (any icons/colors/overlays you pack) on Android 14 (WW `34.0210.0210.276-0`) with a **locked bootloader**. Verified end-to-end on this device: a custom "Chakra Test" theme applied via ThemeApp with icons re-skinned, surviving reboot.

Requires **KernelSU root** (see README "How to get root") — one-time setup, then themes apply through the normal ThemeApp UI.

## Why this is hard (the wall we bypassed)

ThemeApp enforces a **signing-cert allowlist** (`x1.b.q()`): a theme zip is legal only if its signing cert's SHA1 = `6b16979905b73b62dc0aa4c038149cca5a1df0ad` (ASUS's "AMAX" key). Anything else → *"This theme pack is illegal, remove it"* + registry row deleted. Everything else in the protection (size/mtime registry checks, encrypted assets) is crackable; the cert check is not — without root. The bypass: **patch the allowlisted hash inside ThemeApp itself** to match *our* key, using the GhostLock root.

Full format analysis + dead-end ladder: [`THEME-FORMAT.md`](./THEME-FORMAT.md).

## One-time setup (root required)

Repo ships everything except the original ThemeApp:

1. **Pull the original ThemeApp** (rooted):
   ```bash
   adb shell su 0 cp /system/priv-app/AsusThemeApp/AsusThemeApp.apk /sdcard/Download/
   adb pull /sdcard/Download/AsusThemeApp.apk .
   ```
2. **Use the shipped patched build** — `apk/ThemeApp-patched.apk` = original with the allowlisted SHA1 replaced by our cert's hash (`37574b40f57734b67e12b5f72de0dcb2ce1dd2d8`). (To patch it yourself: see [`THEME-FORMAT.md`](./THEME-FORMAT.md) "BREAKTHROUGH" — in-place dex patch, CRC32 fixes, string-pool ordering.)
3. **Bind-mount it over the system app** (each boot, or via the KSU module approach — run after root is up):
   ```bash
   adb shell su 0 sh -c 'mount -o bind /data/local/tmp/AsusThemeApp-patched.apk /system/priv-app/AsusThemeApp/AsusThemeApp.apk'
   adb shell su 0 chcon u:object_r:system_file:s0 /data/local/tmp/AsusThemeApp-patched.apk
   adb shell su 0 rm /data/dalvik-cache/arm64/system@priv-app@AsusThemeApp@AsusThemeApp.apk@classes.*  # stale ART cache
   ```
   (adjust the source path to wherever you pushed the patched APK)
4. **Keep the signing key** — `apk/pt-key.keystore` (alias `pt`, storepass `ptkey123`) = the key whose cert hash is allowlisted in the patched dex. All themes must be signed with THIS key.

Reboot once. ThemeApp now accepts our-signed themes.

## Building a theme

A theme = one ZIP (APK-style) that decrypts/installs overlay modules per `manifest.json`. Easiest path: **start from a stock theme** and modify.

### 1. Get a stock theme to modify

Preloaded themes (`texas`, `batman`, `diablo`, `omni`, `simplyclassic`) live at `/system/etc/AsusTheme/themes/*.zip`:

```bash
adb shell su 0 cp /system/etc/AsusTheme/themes/texas.zip /sdcard/Download/
adb pull /sdcard/Download/texas.zip
```

### 2. Decrypt the assets

All shipped overlay assets are AES-128-CBC with a **static key**:

- Key: `x7QfTbkoIh7JPwStEXGI3A==` (base64) = `c7b41f4db928221ec93f04ad117188dc`
- IV: `YXN1cyMxMjM0AAAAAAAAAA==` = ASCII `"asus#1234"` + 7 NUL bytes

Each `assets/*.apk` / `*.zip` / `*.webp.1.enc` entry = AES-CBC-PKCS5 ciphertext of a plain zip/APK. Decrypt → edit → re-encrypt with the same key/IV. Reference tool: [zhy8388608/ASUS_Theme_Decrypt_Tool](https://github.com/zhy8388608/ASUS_Theme_Decrypt_Tool).

What's inside (from the manifest.json module map):
- `com.android.settings.apk`, `com.android.systemui.*.apk` — RRO overlay APKs (colors, QS, lockscreen, volume, charging)
- `com.asus.v2.launcher.zip` — launcher icons + animations (`launcher_ic_anim/*`, `drawable/*`)
- `com.asus.livewallpaper.apk`, `com.asus.contacts.apk`
- `previews2/*.webp.1.enc` — the preview images shown in ThemeApp

### 3. Modify + repack

- Edit decrypted overlays (apktool for RRO APKs; plain zip edit for the launcher zip)
- Re-encrypt each modified entry, same key/IV, **same ZIP entry names** (preloaded themes use `.1.enc` suffixes on entry names; store themes don't — keep the convention of your base theme)
- Give the theme a **unique `sku-id`** in `manifest.json` (any new id; do NOT reuse a preloaded sku) + edit `info.json` name/author

### 4. Sign

The whole zip is a v1+v2-signed APK structure — sign with **our key**:

```bash
java -jar uber-apk-signer.jar -a yourtheme.zip --ks pt-key.keystore --ksAlias pt --ksPass ptkey123 --ksKeyPass ptkey123
```

### 5. Register in ThemeApp's database

ThemeApp only lists themes registered in its SQLite DB:

```bash
adb push yourtheme.zip /sdcard/Android/data/com.asus.themeapp/files/themes/
# compute size + mtime to register:
stat -c "%s %Y" yourtheme.zip   # size, epoch seconds
adb shell su 0 "touch -d @<epoch> /sdcard/Android/data/com.asus.themeapp/files/themes/yourtheme.zip"
```

Insert a row into `downloaded_list` (in `apk/ThemeDatabase.db` — the app's DB at `/data/data/com.asus.themeapp/databases/ThemeDatabase.db`) with the sku-id, the exact file **size in bytes** and **last_modified in ms** (`epoch*1000`). ThemeApp byte-exact-matches these against the file (`u(sku)` check) — mismatch = silently hidden theme. Simplest: copy the DB to your PC, insert with sqlite3 matching the row shape of an existing entry, push back.

### 6. Apply

Open ThemeApp → My Themes → Downloaded → your theme → **Apply all**. Icons/overlays re-skin live; the DB row and applied state survive reboot.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| "This theme pack is illegal, remove it" | ThemeApp = stock (unpatched) OR theme signed with the wrong key | verify patched APK is bind-mounted + dalvik-cache cleared; re-sign with `pt-key.keystore` |
| Theme not listed in My Themes | DB row missing or size/mtime mismatch | re-check `downloaded_list` values vs `stat` output (size exact bytes, mtime exact ms) |
| Apply crashes ThemeApp | dex patch broke string-pool order | see THEME-FORMAT.md note (a); re-patch with pool-consistent SHA1 |
| Overlays apply but icons don't | launcher zip entry names wrong for base theme type | keep the base theme's `.enc`-suffix convention |
| ThemeApp shows blank previews | previews not re-encrypted with the right key/IV | re-encrypt `previews2/*.webp` |

## What's verified vs not

**Verified:** static-key decryption of shipped + store themes; size/mtime registry bypass (pad entry + touch); dex patch + bind-mount + cache clear; custom theme signed with our key → registered → applied end-to-end (icons re-skinned, DB row survives).

**Not verified:** building a theme from scratch (never needed a non-stock base); RRO overlay authoring specifics (apktool workflow untested on the systemui modules); `livewallpaper` module editing.
