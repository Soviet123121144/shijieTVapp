package com.shijie.tv;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

/**
 * 配置源后台刷新调度：每 6 小时唤醒一次 SourceRefreshReceiver。
 * 不依赖应用进程存活，关机重启后由 BootCompletedReceiver 重新注册。
 */
public final class SourceRefreshScheduler {
    public static final String ACTION = "com.shijie.tv.action.REFRESH_SOURCES";
    public static final long INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final String TAG = "ShijieTV";
    private static final int REQUEST_CODE = 2093;

    private SourceRefreshScheduler() {}

    public static void schedule(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        try {
            alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL_MS,
                    INTERVAL_MS,
                    pendingIntent(context));
            Log.i(TAG, "配置源定时刷新已注册，周期 " + (INTERVAL_MS / 3600000L) + " 小时");
        } catch (RuntimeException error) {
            Log.e(TAG, "配置源定时刷新注册失败", error);
        }
    }

    public static void cancel(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        alarms.cancel(pendingIntent(context));
    }

    private static PendingIntent pendingIntent(Context context) {
        Intent intent = new Intent(context, SourceRefreshReceiver.class);
        intent.setAction(ACTION);
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT);
    }
}