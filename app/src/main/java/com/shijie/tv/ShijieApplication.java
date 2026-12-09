package com.shijie.tv;

import android.app.Application;
import android.os.Looper;
import android.util.Log;

import com.shijie.tv.net.HttpClient;
import com.shijie.tv.net.LegacyTlsProvider;
import com.shijie.tv.tvbox.SpiderEngine;
import com.shijie.tv.tvbox.SpiderProxyServer;

import java.io.File;

public class ShijieApplication extends Application {
    public void onCreate() {
        super.onCreate();
        // 老电视的 IPv6 常常是坏的：域名一旦解析到 AAAA（甚至 2001:: 这类隧道地址）就连不上，
        // 播放和同步都会报 Failed to connect，这里优先走 IPv4。
        System.setProperty("java.net.preferIPv4Stack", "true");
        installSpiderCrashBoundary();
        LegacyTlsProvider.install();
        HttpClient.enableLegacyTls(this);
        SpiderProxyServer.startServer();
    }

    public File getCodeCacheDir() {
        return getDir("code_cache", MODE_PRIVATE);
    }

    private void installSpiderCrashBoundary() {
        final Thread.UncaughtExceptionHandler system = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread thread, Throwable error) {
                if (isSpiderFailure(error)) {
                    Log.e("ShijieTV", "第三方 Spider 异常导致崩溃，已记录黑名单", error);
                    SpiderEngine.rememberCrash(ShijieApplication.this);
                    if (thread != Looper.getMainLooper().getThread()) {
                        return;
                    }
                }
                if (system != null) system.uncaughtException(thread, error);
            }
        });
    }

    private static boolean isSpiderFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            for (StackTraceElement frame : cause.getStackTrace()) {
                if (frame.getClassName().startsWith("com.github.catvod.")) return true;
            }
        }
        return false;
    }
}
