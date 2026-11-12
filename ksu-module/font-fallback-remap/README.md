# font_fallback_remap

KernelSU systemless module: **remap the last-resort font fallback family for any script** to the font of your choice. Ships with a Thai example (Chakra Petch glyphs renamed internally to `NotoSansThai*` to pass the A14 font-parser validation) — swap the TTFs to target any other language.

## Mechanism

- `module/system/fonts/NotoSansThai*.ttf` + `NotoSerifThai*.ttf` + `NotoSansThaiUI*.ttf` = your replacement font with name tables rewritten (the system validates fallback fonts against the expected family names).
- KSU bind-mounts file-over-file at boot. `fonts.xml` untouched.
- To remap a different script: replace the TTFs with your font (keep the file names + rewrite its name table the same way) — the script codes in `fonts.xml` (`und-Thai`, `und-Arab`, `und-Hans`, …) decide what loads for which language.

## Also included: rootless font management

- `sepolicy.rule` grants the adb `shell` domain write access to `flipfont_data_file` (`/data/system/mt_fonts/0/**`) — with this installed, [FontKit](../../fontkit) can install/switch system fonts with **no root prompt**.
- `post-fs-data.sh` keeps `mt_fonts` dirs world-writable (system recreates them mode 755) and relabels the module fonts.

## Requires

Root session active BEFORE system_server reads fonts (exploit runs at boot). Without root at boot, the stock fonts load — no harm.
