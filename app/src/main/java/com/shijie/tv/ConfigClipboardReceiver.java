package com.shijie.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.Charset;

public class ConfigClipboardReceiver extends BroadcastReceiver {
    public static final String ACTION_PASTE_CONFIG = "com.shijie.tv.action.PASTE_CONFIG";
    public static final String EXTRA_TEXT_BASE64 = "text_base64";
    private static final int MAX_TEXT_BYTES = 64 * 1024;

    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_PASTE_CONFIG.equals(intent.getAction())) return;
        String encoded = intent.getStringExtra(EXTRA_TEXT_BASE64);
        if (encoded == null || encoded.length() == 0) return;
        try {
            byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
            if (bytes.length == 0 || bytes.length > MAX_TEXT_BYTES) return;
            String text = new String(bytes, Charset.forName("UTF-8"));
            ConfigClipboardBridge.submit(text);
            Log.i("ShijieTV", "Received computer text for the config editor");
        } catch (IllegalArgumentException error) {
            Log.w("ShijieTV", "Rejected invalid computer text payload", error);
        }
    }
}
