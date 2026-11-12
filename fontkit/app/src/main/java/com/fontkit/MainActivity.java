package com.fontkit;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.util.List;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity implements Shizuku.OnRequestPermissionResultListener {

    private LinearLayout listContainer;
    private TextView statusView, currentView;
    private Button shizukuBtn;
    private FontServiceConnection conn;
    private String pendingPick; // font dir awaiting TTF import

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int BLACK = 0xFF000000;
        int TEXT = 0xFFEAEAEA;
        int MUTED = 0xFF9A9A9A;
        int CARD = 0xFF161616;
        int CARD_ACTIVE = 0xFF1F3A1F;
        int ACCENT = 0xFF7BD87B;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BLACK);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("FontKit");
        title.setTextSize(28);
        title.setTextColor(TEXT);
        root.addView(title);

        currentView = new TextView(this);
        currentView.setTextSize(15);
        currentView.setTextColor(ACCENT);
        currentView.setPadding(0, (int) (8 * getResources().getDisplayMetrics().density), 0, 0);
        root.addView(currentView);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setTextColor(MUTED);
        statusView.setPadding(0, (int) (6 * getResources().getDisplayMetrics().density), 0, (int) (12 * getResources().getDisplayMetrics().density));
        root.addView(statusView);

        shizukuBtn = new Button(this);
        shizukuBtn.setText("Connect Shizuku");
        shizukuBtn.setOnClickListener(v -> connectShizuku());
        root.addView(shizukuBtn);

        Button addBtn = new Button(this);
        addBtn.setText("+ Add font from TTF file");
        addBtn.setOnClickListener(v -> pickTtf());
        root.addView(addBtn);

        TextView listTitle = new TextView(this);
        listTitle.setText("INSTALLED FONTS — tap a card to apply");
        listTitle.setTextSize(12);
        listTitle.setTextColor(MUTED);
        listTitle.setPadding(0, (int) (16 * getResources().getDisplayMetrics().density), 0, (int) (4 * getResources().getDisplayMetrics().density));
        root.addView(listTitle);

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        TextView hint = new TextView(this);
        hint.setText("After applying: closed-and-reopened apps use the new font automatically. An app that doesn't change is still resident in memory — force-stop it (Settings → Apps) and reopen.");
        hint.setTextSize(12);
        hint.setTextColor(MUTED);
        hint.setPadding(0, (int) (16 * getResources().getDisplayMetrics().density), 0, 0);
        root.addView(hint);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        Shizuku.addRequestPermissionResultListener(this);
        connectShizuku();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(this);
        if (conn != null) conn.unbind(this);
        super.onDestroy();
    }

    private void connectShizuku() {
        boolean avail = Shizuku.pingBinder();
        if (!avail) {
            statusView.setText("Shizuku not running - open the Shizuku app and start it (wireless debugging).");
            return;
        }
        if (Shizuku.getVersion() < 11) {
            statusView.setText("Shizuku too old (need >=11 for UserService).");
            return;
        }
        if ((Shizuku.checkSelfPermission() & 1) != 0) {
            Shizuku.requestPermission(0);
            return;
        }
        bindService();
    }

    @Override
    public void onRequestPermissionResult(int requestCode, int grantResult) {
        if (grantResult == PackageManager.PERMISSION_GRANTED) bindService();
        else statusView.setText("Shizuku permission denied.");
    }

    private void bindService() {
        if (conn != null && conn.binder != null) return;
        conn = new FontServiceConnection(() -> runOnUiThread(this::refresh));
        conn.bind(this);
        statusView.setText("Shizuku connected. Loading fonts...");
        // GhostLock root appears after boot -> ksud's boot stages never ran.
        // On every service bind with root available, re-trigger them (idempotent):
        new Thread(() -> {
            try {
                IFontService svc = IFontService.Stub.asInterface(conn.binder);
                if (svc != null && svc.hasRoot()) svc.ensureModulesMounted();
            } catch (RemoteException ignored) {
            }
        }).start();
    }

    // ---- TTF import via SAF (Storage Access Framework): no storage perms needed ----

    private static final int PICK_CODE = 41;

    private void pickTtf() {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_CODE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_CODE || data == null || data.getData() == null) return;
        if (pendingFallbackSlot != null) {
            importFallbackTtf(data.getData(), pendingFallbackSlot);
            pendingFallbackSlot = null;
            return;
        }
        String fname = guessName(data.getData());
        pendingPick = fname;
        importTtf(data.getData(), fname);
    }

    private void importFallbackTtf(android.net.Uri uri, String slot) {
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                byte[] data = readAll(in);
                String err = conn.service().installFallback(slot, data);
                runOnUiThread(() -> {
                    statusView.setText(err == null
                            ? "Fallback " + slot + " replaced — REBOOT to take effect (or tap “Apply fallbacks now”)."
                            : "Fallback error: " + err);
                });
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText("Read error: " + e));
            }
        }).start();
    }

    private String guessName(android.net.Uri uri) {
        String n = new File(uri.getPath()).getName();
        if (uri.getLastPathSegment() != null) n = uri.getLastPathSegment();
        n = n.replaceAll("(?i)\\.ttf$", "").replaceAll("[^a-zA-Z0-9_]", "");
        return n.isEmpty() ? "imported" : n.toLowerCase();
    }

    private void importTtf(android.net.Uri uri, String name) {
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                byte[] data = readAll(in);
                String err = conn.service().installFont(name, data, null);
                runOnUiThread(() -> {
                    statusView.setText(err == null ? "Installed " + name + ". Tap it to apply." : "Install error: " + err);
                    refresh();
                });
            } catch (Exception e) {
                runOnUiThread(() -> statusView.setText("Read error: " + e));
            }
        }).start();
    }

    private byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    // ---- UI refresh ----

    private void refresh() {
        if (conn == null || conn.binder == null) {
            statusView.setText("Service not bound.");
            if (shizukuBtn != null) shizukuBtn.setVisibility(View.VISIBLE);
            return;
        }
        try {
            IFontService svc = IFontService.Stub.asInterface(conn.binder);
            if (shizukuBtn != null) shizukuBtn.setVisibility(View.GONE);
            String[] cur = svc.currentFont();
            if (cur == null || cur.length < 2) {
                statusView.setText("Service protocol mismatch - force-stop FontKit (and Shizuku) and reopen.");
                return;
            }
            currentView.setText("Current: " + cur[0] + "\nPath: " + cur[1]);

            List<FontEntry> fonts = svc.listFonts();
            listContainer.removeAllViews();
            String currentName = cur[0];
            for (FontEntry f : fonts) {
                View row = makeRow(svc, f, f.name.equals(currentName));
                listContainer.addView(row);
            }
            if (fonts.isEmpty()) statusView.setText("No fonts yet — tap “+ Add font from TTF file”.");
            else if (statusView.getText().toString().contains("Loading")) statusView.setText("");

            // Fallback section (root only): replace the script-fallback fonts the
            // font-fallback-remap module bind-mounts over /system/fonts at boot.
            if (svc.hasRoot()) addFallbackSection(svc);
        } catch (RemoteException e) {
            statusView.setText("Service error: " + e);
        }
    }

    private LinearLayout fallbackContainer;
    private String pendingFallbackSlot;

    private void addFallbackSection(IFontService svc) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int MUTED = 0xFF9A9A9A, CARD = 0xFF101010, TEXT = 0xFFEAEAEA;

        // Lazy-create the section shell once (added to the root layout at the bottom)
        if (fallbackContainer == null) {
            fallbackContainer = new LinearLayout(this);
            fallbackContainer.setOrientation(LinearLayout.VERTICAL);
            LinearLayout root = (LinearLayout) listContainer.getParent();
            TextView ft = new TextView(this);
            ft.setText("FALLBACK FONTS — replace any script's fallback font. Tap REPLACE on an existing slot, or ADD a new one. Takes effect after reboot.");
            ft.setTextSize(12);
            ft.setTextColor(MUTED);
            ft.setPadding(0, (int) (24 * dm.density), 0, (int) (4 * dm.density));
            root.addView(ft);
            root.addView(fallbackContainer);
        }
        fallbackContainer.removeAllViews();

        try {
            String[] slots = svc.listFallbackSlots();
            if (slots == null || slots.length == 0 || slots[0].startsWith("error")) {
                TextView tv = new TextView(this);
                tv.setTextSize(12);
                tv.setTextColor(MUTED);
                tv.setText(slots != null && slots.length > 0 ? slots[0] : "no slots");
                fallbackContainer.addView(tv);
                return;
            }
            for (String slot : slots) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                int m = (int) (8 * dm.density);
                row.setPadding(m, m, m, m);
                row.setBackgroundColor(CARD);

                TextView tv = new TextView(this);
                tv.setTextSize(14);
                tv.setTextColor(TEXT);
                tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                tv.setText(slot);
                row.addView(tv);

                Button rep = new Button(this);
                rep.setText("Replace");
                rep.setOnClickListener(v -> {
                    pendingFallbackSlot = slot;
                    pickTtf();
                });
                row.addView(rep);
                fallbackContainer.addView(row);
            }

            // Add a NEW slot: pick any file /system/fonts mounts (magic mount makes
            // the new file appear at boot; the module's fonts.xml already references
            // every stock family, so same-name replacement is picked up).
            Button add = new Button(this);
            add.setText("+ Add other script slot");
            add.setOnClickListener(v -> {
                try {
                    String[] sys = svc.systemFontFiles();
                    if (sys == null || sys.length == 0 || sys[0].startsWith("error")) {
                        statusView.setText(sys != null && sys.length > 0 ? sys[0] : "no system font list");
                        return;
                    }
                    java.util.Arrays.sort(sys);
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("Which /system/fonts file to shadow?")
                            .setItems(sys, (d, w) -> {
                                pendingFallbackSlot = sys[w];
                                pickTtf();
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                } catch (RemoteException e) {
                    statusView.setText("error: " + e);
                }
            });
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            int m2 = (int) (4 * dm.density);
            lp.setMargins(0, m2, 0, 0);
            add.setLayoutParams(lp);
            fallbackContainer.addView(add);

            Button mount = new Button(this);
            mount.setText("Apply fallbacks now (mount) ⚠ new apps only");
            mount.setOnClickListener(v -> {
                statusView.setText("Mounting fallback fonts...");
                new Thread(() -> {
                    try {
                        String err = svc.mountFallbacks();
                        runOnUiThread(() -> statusView.setText(err == null
                                ? "Fallbacks mounted - newly launched apps use them now. NOTE: a framework restart AFTER mounting can leave running renderers with broken glyphs (squares); force-stop the affected app or reboot to fix."
                                : "Mount error: " + err));
                    } catch (RemoteException e) {
                        runOnUiThread(() -> statusView.setText("Mount failed: " + e));
                    }
                }).start();
            });
            android.widget.LinearLayout.LayoutParams lp2 = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp2.setMargins(0, m2, 0, 0);
            mount.setLayoutParams(lp2);
            fallbackContainer.addView(mount);

            Button restart = new Button(this);
            restart.setText("Restart framework (all apps switch at once)");
            restart.setOnClickListener(v -> {
                statusView.setText("Restarting framework - open apps may need relaunch afterward...");
                new Thread(() -> {
                    try {
                        svc.restartFramework();
                    } catch (RemoteException ignored) {
                    }
                }).start();
            });
            android.widget.LinearLayout.LayoutParams lp3 = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp3.setMargins(0, m2, 0, (int) (16 * dm.density));
            restart.setLayoutParams(lp3);
            fallbackContainer.addView(restart);
        } catch (RemoteException e) {
            TextView tv = new TextView(this);
            tv.setTextColor(MUTED);
            tv.setText("fallback error: " + e);
            fallbackContainer.addView(tv);
        }
    }

    private View makeRow(IFontService svc, FontEntry f, boolean active) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int CARD = 0xFF161616, CARD_ACTIVE = 0xFF1F3A1F, TEXT = 0xFFEAEAEA, MUTED = 0xFF9A9A9A, ACCENT = 0xFF7BD87B;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int m = (int) (8 * dm.density);
        row.setPadding(m, m, m, m);
        row.setBackgroundColor(active ? CARD_ACTIVE : CARD);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView tv = new TextView(this);
        tv.setTextSize(18);
        tv.setTextColor(active ? ACCENT : TEXT);
        tv.setText(f.name);
        col.addView(tv);

        TextView sub = new TextView(this);
        sub.setTextSize(12);
        sub.setTextColor(MUTED);
        sub.setText(active ? "ACTIVE — current system font" : (f.hasBold ? "regular + bold" : "regular only"));
        col.addView(sub);
        row.addView(col);

        if (!active) {
            Button apply = new Button(this);
            apply.setText("Apply");
            apply.setOnClickListener(v -> applyFont(svc, f.name));
            row.addView(apply);
        }
        // Whole card tappable = applies (or no-op feedback if already active)
        row.setOnClickListener(v -> applyFont(svc, f.name));
        return row;
    }

    private void applyFont(IFontService svc, String name) {
        try {
            String[] cur = svc.currentFont();
            if (cur != null && cur.length >= 2 && name.equals(cur[0])) {
                statusView.setText(name + " is already the active font.");
                return;
            }
        } catch (RemoteException ignored) {
        }
        statusView.setText("Applying " + name + "...");
        new Thread(() -> {
            try {
                String err = svc.applyFont(name);
                if (err == null) {
                    boolean root = svc.hasRoot();
                    runOnUiThread(() -> {
                        if (root) {
                            // Root up: let the user choose bulk framework restart
                            // (everything at once) or skip it - the lazy per-app
                            // apply (new launches + force-stop/reopen) needs no
                            // restart at all.
                            new android.app.AlertDialog.Builder(this)
                                    .setTitle("Font applied")
                                    .setMessage("Restart the framework now to switch ALL apps at once?\n\nSkip it: closed-and-reopened apps get the font automatically; a resident app that doesn't change needs force-stop + reopen.")
                                    .setPositiveButton("Restart", (d, w) ->
                                            new Thread(() -> {
                                                try {
                                                    svc.restartFramework();
                                                } catch (RemoteException re) {
                                                    // off the binder thread; nothing more to report
                                                }
                                                runOnUiThread(() -> statusView.setText("Framework restarting - " + name + " is the system font."));
                                            }).start())
                                    .setNegativeButton("Skip", (d, w) -> {
                                        statusView.setText("Done - " + name + " is the system font (reopened apps get it automatically).");
                                        refresh();
                                    })
                                    .setCancelable(false)
                                    .show();
                        } else {
                            statusView.setText("Done - " + name + " is the system font (reopened apps get it automatically).");
                            refresh();
                        }
                    });
                } else {
                    runOnUiThread(() -> {
                        statusView.setText("Apply error: " + err);
                        refresh();
                    });
                }
            } catch (RemoteException e) {
                runOnUiThread(() -> statusView.setText("Apply failed: " + e));
            }
        }).start();
    }
}
