package com.fontkit;

import android.content.Context;
import android.os.RemoteException;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs as SHELL UID inside Shizuku's UserService process.
 * Shell domain has the sepolicy.rule allow (from our KSU module) to write
 * /data/system/mt_fonts/0/**, and shell can always write settings global.
 */
public class FontServiceImpl extends IFontService.Stub {

    public static final String MT_FONTS = "/data/system/mt_fonts/0";

    private final Context context;

    public FontServiceImpl(Context context) {
        this.context = context;
    }

    @Override
    public List<FontEntry> listFonts() {
        List<FontEntry> out = new ArrayList<>();
        File root = new File(MT_FONTS);
        File[] dirs = root.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (!d.isDirectory()) continue;
                boolean hasReg = new File(d, "DroidSans.ttf").exists();
                boolean hasBold = new File(d, "DroidSans-Bold.ttf").exists();
                if (hasReg || hasBold) out.add(new FontEntry(d.getName(), hasBold));
            }
        }
        return out;
    }

    @Override
    public String[] currentFont() {
        // The UserService runs as shell (uid 2000): ContentResolver calls carry the
        // app's package name, which doesn't match uid 2000 -> use the settings binary.
        try {
            String name = exec("settings", "get", "global", "flipfont_settings_name").trim();
            String path = exec("settings", "get", "global", "flipfont_settings_path").trim();
            if (name.equals("null") || name.isEmpty()) name = "default";
            return new String[]{name, path};
        } catch (Exception e) {
            return new String[]{"error: " + e.getMessage(), ""};
        }
    }

    private static String exec(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] out = readAll(p.getInputStream());
        p.waitFor();
        return new String(out);
    }

    private static byte[] readAll(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    @Override
    public String installFont(String name, byte[] ttfRegular, byte[] ttfBold) {
        try {
            if (name == null || !name.matches("[a-zA-Z0-9_]+")) return "bad name";
            File dir = new File(MT_FONTS, name);
            if (!dir.exists() && !dir.mkdirs()) return "mkdir failed (sepolicy rule missing?)";
            writeTtf(new File(dir, "DroidSans.ttf"), ttfRegular);
            if (ttfBold != null) writeTtf(new File(dir, "DroidSans-Bold.ttf"), ttfBold);
            return null;
        } catch (Exception e) {
            return e.toString();
        }
    }

    private void writeTtf(File f, byte[] data) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
        f.setReadable(true, false);
        f.setWritable(true, false);
        relabel(f.getAbsolutePath());
    }

    /** Best-effort: ensure the flipfont label so system_server + apps can read. */
    private void relabel(String path) {
        try {
            new ProcessBuilder("chcon", "u:object_r:flipfont_data_file:s0", path)
                    .redirectErrorStream(true).start().waitFor();
        } catch (Exception ignored) {
        }
    }

    @Override
    public String applyFont(String name) {
        try {
            File dir = new File(MT_FONTS, name);
            if (!dir.isDirectory()) return "no such font dir";
            // shell uid can't putString via ContentResolver (uid/package mismatch) -> settings binary:
            exec("settings", "put", "global", "flipfont_settings_name", name);
            exec("settings", "put", "global", "flipfont_settings_path", dir.getAbsolutePath());
            return null;
        } catch (Exception e) {
            return e.toString();
        }
    }

    @Override
    public boolean hasRoot() {
        try {
            return exec("su", "-c", "id -u").contains("0");
        } catch (Exception e) {
            return false;
        }
    }

    /** Module dir whose TTFs are bind-mounted over /system/fonts at boot. */
    private static final String FALLBACK_DIR =
            "/data/adb/modules/font-fallback-remap/system/fonts";

    @Override
    public String[] listFallbackSlots() {
        try {
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return new String[]{"error: no root"};
            String out = exec("su", "-c", "ls -1 " + FALLBACK_DIR);
            java.util.ArrayList<String> out2 = new java.util.ArrayList<>();
            for (String line : out.split("\n")) {
                line = line.trim();
                if (line.endsWith(".ttf")) out2.add(line);
            }
            if (out2.isEmpty()) out2.add("error: module dir empty or missing: " + out.trim());
            return out2.toArray(new String[0]);
        } catch (Exception e) {
            return new String[]{"error: " + e};
        }
    }

    /**
     * Bind-mount every module TTF over its /system/fonts counterpart, live.
     * Normally the module's post-fs-data.sh does this at boot - but only if root
     * is up AT BOOT (GhostLock re-run after every reboot = usually is not).
     * This re-activates the mounts without a reboot.
     */
    /**
     * GhostLock root appears mid/post-boot, so ksud's boot stages never run
     * (nothing re-triggers them once root exists). Run ksud post-fs-data once
     * per process - applies module sepolicy rules + module scripts, so the
     * whole module set activates on ANY root session, not just fonts.
     */
    @Override
    public String ensureModulesMounted() {
        try {
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return "no root";
            // ksud post-fs-data is idempotent (sepolicy re-apply + scripts are
            // safe to re-run) - no bookkeeping needed.
            exec("su", "-c", "/data/adb/ksud post-fs-data");
            return null;
        } catch (Exception e) {
            return e.toString();
        }
    }

    @Override
    public String mountFallbacks() {
        try {
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return "no root";
            // Idempotent: re-binding an already-bound file succeeds and keeps the
            // same content. Only files whose name matches a /system/fonts file
            // matter; extra files are mounted too (magic mount behavior).
            String cmd = "cd " + FALLBACK_DIR + " && n=0; for f in *.ttf *.otf; do " +
                    "[ -e \"$f\" ] || continue; " +
                    "if [ -e \"/system/fonts/$f\" ]; then " +
                    "mount -o bind \"$f\" /system/fonts/$f && n=$((n+1)); fi; done; echo MOUNTED:$n";
            String out = exec("su", "-c", cmd);
            if (out.contains("MOUNTED:")) return null;
            return out.trim();
        } catch (Exception e) {
            return e.toString();
        }
    }

    @Override
    public String[] systemFontFiles() {
        try {
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return new String[]{"error: no root"};
            String out = exec("su", "-c", "ls -1 /system/fonts | grep -E '\\.(ttf|otf)$'");
            java.util.ArrayList<String> list = new java.util.ArrayList<>();
            for (String line : out.split("\n")) {
                line = line.trim();
                if ((line.endsWith(".ttf") || line.endsWith(".otf")) && !line.isEmpty())
                    list.add(line);
            }
            if (list.isEmpty()) list.add("error: " + out.trim());
            return list.toArray(new String[0]);
        } catch (Exception e) {
            return new String[]{"error: " + e};
        }
    }

    @Override
    public String installFallback(String slot, byte[] ttf) {
        try {
            if (slot == null || !slot.matches("[a-zA-Z0-9._-]+\\.ttf") || slot.contains(".."))
                return "bad slot name";
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return "no root";
            File tmp = new File("/data/local/tmp", "fk_fallback.ttf");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(ttf);
            }
            String err = exec("su", "-c",
                    "cp " + tmp.getAbsolutePath() + " " + FALLBACK_DIR + "/" + slot
                    + " && chmod 644 " + FALLBACK_DIR + "/" + slot
                    + " && chcon u:object_r:system_file:s0 " + FALLBACK_DIR + "/" + slot);
            tmp.delete();
            if (err.toLowerCase().contains("denied") || err.toLowerCase().contains("no such"))
                return err.trim();
            return null; // takes effect at next reboot (bind-mount happens at boot)
        } catch (Exception e) {
            return e.toString();
        }
    }

    @Override
    public void restartFramework() {
        // No root: do nothing (settings are already written; the apply becomes
        // visible at the next reboot - the original working behavior).
        // Root: 'stop' kills adbd -> our whole process tree (Shizuku UserService is
        // an adb-shell descendant) dies with it, so a same-tree 'start' never runs =
        // framework stays down. Fix: pre-arm a DETACHED root process (init-parented,
        // survives adbd death) that starts the framework after a grace period.
        try {
            String chk = exec("su", "-c", "id -u");
            if (!chk.contains("0")) return; // no root: silent no-op, like before
            new ProcessBuilder("su", "-c", "sh -c '(sleep 4; start) > /dev/null 2>&1 &'")
                    .start().waitFor();
            Thread.sleep(500); // let the child arm itself
            new ProcessBuilder("su", "-c", "stop").start().waitFor();
            // we will be killed mid-way; do NOT attempt anything after stop
        } catch (Exception ignored) {
        }
    }
}
