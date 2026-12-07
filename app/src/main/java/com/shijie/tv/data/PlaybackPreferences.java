package com.shijie.tv.data;

import android.content.Context;

public final class PlaybackPreferences {
    public static final String AUTO = "auto";
    public static final String HARDWARE = "hardware";
    public static final String SOFTWARE = "software";
    private static final String PREFS = "playback";
    private static final String KEY_DECODER = "decoder";
    private static final String KEY_SKIP_INTRO_SECONDS = "skip_intro_seconds";
    private static final String KEY_SKIP_OUTRO_SECONDS = "skip_outro_seconds";
    private static final String KEY_PLAYBACK_SPEED = "playback_speed";
    public static final int MAX_SKIP_SECONDS = 600;

    private PlaybackPreferences() {}

    public static String decoderMode(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_DECODER, AUTO);
    }

    public static void setDecoderMode(Context context, String mode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_DECODER, SOFTWARE.equals(mode) || HARDWARE.equals(mode) ? mode : AUTO)
                .apply();
    }

    public static int skipIntroSeconds(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_SKIP_INTRO_SECONDS, 0);
    }

    public static void setSkipIntroSeconds(Context context, int seconds) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_SKIP_INTRO_SECONDS, clampSkipSeconds(seconds))
                .apply();
    }

    public static int skipOutroSeconds(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_SKIP_OUTRO_SECONDS, 0);
    }

    public static void setSkipOutroSeconds(Context context, int seconds) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_SKIP_OUTRO_SECONDS, clampSkipSeconds(seconds))
                .apply();
    }

    public static float playbackSpeed(Context context) {
        float speed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getFloat(KEY_PLAYBACK_SPEED, 1f);
        return speed > 0f ? speed : 1f;
    }

    public static void setPlaybackSpeed(Context context, float speed) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat(KEY_PLAYBACK_SPEED, speed > 0f ? speed : 1f)
                .apply();
    }

    private static int clampSkipSeconds(int seconds) {
        return Math.max(0, Math.min(MAX_SKIP_SECONDS, seconds));
    }

    public static String decoderLabel(String mode) {
        if (SOFTWARE.equals(mode)) return "软件解码";
        if (HARDWARE.equals(mode)) return "硬件解码";
        return "自动解码";
    }
}
