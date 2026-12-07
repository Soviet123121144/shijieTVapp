package com.shijie.tv;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

public class BootCompletedReceiver extends BroadcastReceiver {
    public void onReceive(Context context, Intent broadcast) {
        String action = broadcast == null ? null : broadcast.getAction();
        if (!BootLaunchPolicy.supports(action)) return;

        Intent launch = new Intent(context, MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            PendingIntent pendingLaunch = PendingIntent.getActivity(
                    context,
                    1,
                    launch,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarms == null) {
                context.startActivity(launch);
                return;
            }
            long delayMs = BootLaunchPolicy.delayMs(action);
            alarms.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delayMs,
                    pendingLaunch);
            Log.i("ShijieTV", "Scheduled launch after power-on action " + action
                    + " in " + delayMs + " ms");
        } catch (RuntimeException error) {
            Log.e("ShijieTV", "Unable to launch after TV power-on", error);
        }

        // 开机后重新挂上配置源定时刷新，避免重启丢掉 AlarmManager 任务。
        try {
            SourceRefreshScheduler.schedule(context);
        } catch (RuntimeException error) {
            Log.e("ShijieTV", "Unable to schedule source refresh after boot", error);
        }
    }
}
