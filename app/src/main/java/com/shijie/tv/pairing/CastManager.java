package com.shijie.tv.pairing;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import com.shijie.tv.PlayerActivity;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayResult;

import java.io.IOException;

/** Keeps the casting endpoint alive for the lifetime of the app process. */
public final class CastManager {
    private static CastManager instance;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private CastServer server;

    private CastManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized CastManager get(Context context) {
        if (instance == null) instance = new CastManager(context);
        return instance;
    }

    public synchronized String start() throws IOException {
        if (server != null) return server.getPairingUrl();
        final String address = LanPairingServer.findLanIpv4Address();
        server = CastServer.start(address, new CastServer.Listener() {
            public void onCastRequested(final String title, final String url) {
                main.post(new Runnable() {
                    public void run() { launchPlayer(title, url); }
                });
            }

            public void onControl(final String command, final long position) {
                main.post(new Runnable() {
                    public void run() { CastController.sendControl(context, command, position); }
                });
            }
        });
        return server.getPairingUrl();
    }

    public synchronized boolean isRunning() {
        return server != null;
    }

    public synchronized String pairingUrl() {
        return server == null ? "" : server.getPairingUrl();
    }

    public synchronized void stop() {
        CastServer value = server;
        server = null;
        if (value != null) value.stop();
    }

    private void launchPlayer(String title, String url) {
        PlayResult play = new PlayResult();
        play.url = url;
        MediaEntry media = new MediaEntry();
        media.name = title.length() == 0 ? "手机投屏" : title;
        media.siteName = "手机投屏";
        media.sourceName = "手机";
        Intent intent = new Intent(context, PlayerActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("play", play);
        intent.putExtra("media", media);
        intent.putExtra("episode", "");
        intent.putExtra("cast_session", true);
        context.startActivity(intent);
    }
}
