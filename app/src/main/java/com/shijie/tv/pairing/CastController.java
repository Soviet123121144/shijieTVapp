package com.shijie.tv.pairing;

import android.content.Context;
import android.content.Intent;

/** Shared state and commands for the phone casting page and the TV player. */
public final class CastController {
    public static final String ACTION_CONTROL = "com.shijie.tv.action.CAST_CONTROL";
    public static final String EXTRA_COMMAND = "command";
    public static final String EXTRA_POSITION = "position";

    private static Object owner;
    private static String title = "";
    private static String url = "";
    private static boolean active;
    private static boolean playing;
    private static long position;
    private static long duration;

    private CastController() { }

    public static synchronized void setPending(String value, String address) {
        title = value == null ? "手机投屏" : value;
        url = address == null ? "" : address;
        active = true;
        playing = false;
        position = 0L;
        duration = 0L;
    }

    public static synchronized void activate(Object playerOwner, String value, String address) {
        owner = playerOwner;
        setPending(value, address);
    }

    public static synchronized boolean isOwner(Object playerOwner) {
        return owner == playerOwner;
    }

    public static synchronized void publish(Object playerOwner, boolean isPlaying,
                                             long currentPosition, long totalDuration) {
        if (owner != playerOwner) return;
        active = true;
        playing = isPlaying;
        position = Math.max(0L, currentPosition);
        duration = Math.max(0L, totalDuration);
    }

    public static synchronized void deactivate(Object playerOwner) {
        if (owner != playerOwner) return;
        owner = null;
        active = false;
        playing = false;
        position = 0L;
        duration = 0L;
    }

    public static void sendControl(Context context, String command, long value) {
        if (context == null || command == null) return;
        Intent intent = new Intent(ACTION_CONTROL);
        intent.setPackage(context.getPackageName());
        intent.putExtra(EXTRA_COMMAND, command);
        intent.putExtra(EXTRA_POSITION, value);
        context.sendBroadcast(intent);
    }

    public static synchronized String statusJson() {
        return "{\"active\":" + active
                + ",\"title\":\"" + jsonEscape(title)
                + "\",\"playing\":" + playing
                + ",\"position\":" + position
                + ",\"duration\":" + duration + "}";
    }

    private static String jsonEscape(String value) {
        if (value == null) return "";
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character == '\\') escaped.append("\\\\");
            else if (character == '"') escaped.append("\\\"");
            else if (character == '\n') escaped.append("\\n");
            else if (character == '\r') escaped.append("\\r");
            else if (character == '\t') escaped.append("\\t");
            else escaped.append(character);
        }
        return escaped.toString();
    }
}
