package com.fontkit;

parcelable FontEntry;

interface IFontService {
    List<FontEntry> listFonts();
    String installFont(String name, in byte[] ttfRegular, in byte[] ttfBold);
    String applyFont(String name);
    void restartFramework();
    String[] currentFont();
    // APPEND-ONLY: inserting methods mid-interface shifts binder transaction IDs;
    // a stale UserService process then dispatches calls to the wrong method
    // (crashed the app once). Only add new methods at the end + bump versionCode.
    boolean hasRoot();
    String[] listFallbackSlots();
    String[] systemFontFiles();
    String installFallback(String slot, in byte[] ttf);
    String mountFallbacks();
    String ensureModulesMounted();
}
