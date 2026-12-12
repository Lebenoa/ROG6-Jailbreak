#!/system/bin/sh
# Relabel module fonts to system_file context so system_server + apps can map them
chcon u:object_r:system_file:s0 /data/adb/modules/font-fallback-remap/system/fonts/*.ttf 2>/dev/null
# shell-writable flipfont dirs (non-root font install route)
mkdir -p /data/system/mt_fonts/0 2>/dev/null
chmod 777 /data/system/mt_fonts/0 2>/dev/null
chmod 777 /data/system/mt_fonts/0/* 2>/dev/null
