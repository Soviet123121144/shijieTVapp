package com.github.catvod.crawler;

import android.util.Log;

/** Logging bridge expected by TVBox-compatible Spider implementations. */
public final class SpiderDebug {
    private static final String TAG = "CatVodSpider";

    private SpiderDebug() {
    }

    public static void log(String message) {
        Log.d(TAG, message == null ? "null" : message);
    }

    public static void log(Throwable error) {
        if (error == null) {
            Log.e(TAG, "null");
        } else {
            Log.e(TAG, "Spider error", error);
        }
    }
}
