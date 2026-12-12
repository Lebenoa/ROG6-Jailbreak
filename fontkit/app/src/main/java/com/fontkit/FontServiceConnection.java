package com.fontkit;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;

import rikka.shizuku.Shizuku;

/**
 * Binds IFontService through Shizuku's UserService mechanism.
 * The UserService component = FontServiceImpl itself (a Binder/Stub class,
 * which is what Shizuku expects - NOT an android.app.Service).
 */
public class FontServiceConnection implements ServiceConnection {

    public interface Runnable0 { void run(); }

    public IBinder binder;
    private final Runnable0 onBound;

    public FontServiceConnection(Runnable0 onBound) {
        this.onBound = onBound;
    }

    public IFontService service() {
        return IFontService.Stub.asInterface(binder);
    }

    private Shizuku.UserServiceArgs args(Context context) {
        return new Shizuku.UserServiceArgs(
                new ComponentName(context, FontServiceImpl.class))
                .processNameSuffix("fontworker")
                .debuggable(true)
                .version(4);
    }

    public void bind(Context context) {
        Shizuku.bindUserService(args(context), this);
    }

    public void unbind(Context context) {
        try {
            Shizuku.unbindUserService(args(context), this, true);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        binder = service;
        onBound.run();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        binder = null;
    }
}
