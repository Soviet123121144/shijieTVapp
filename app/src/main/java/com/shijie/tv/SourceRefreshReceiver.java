package com.shijie.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.shijie.tv.data.SourceMaintenance;

public class SourceRefreshReceiver extends BroadcastReceiver {
    private static final String TAG = "ShijieTV";

    public void onReceive(Context context, Intent intent) {
        if (intent == null || !SourceRefreshScheduler.ACTION.equals(intent.getAction())) return;
        final PendingResult pendingResult = goAsync();
        try {
            SourceMaintenance.runAsync(context, true, new SourceMaintenance.Callback() {
                public void onFinished(SourceMaintenance.Summary summary) {
                    pendingResult.finish();
                }
            });
        } catch (RuntimeException error) {
            Log.e(TAG, "后台刷新源失败", error);
            pendingResult.finish();
        }
    }
}