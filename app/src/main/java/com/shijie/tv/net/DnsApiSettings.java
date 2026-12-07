package com.shijie.tv.net;

import android.content.Context;

import java.net.InetAddress;

/** Stores literal DNS server addresses used only by this application's requests. */
public final class DnsApiSettings {
    private static final String PREFS = "network";
    private static final String KEY_PRIMARY = "dns_primary_server";
    private static final String KEY_SECONDARY = "dns_secondary_server";

    private DnsApiSettings() {}

    public static String getPrimary(Context context) {
        return get(context, KEY_PRIMARY);
    }

    public static String getSecondary(Context context) {
        return get(context, KEY_SECONDARY);
    }

    public static void set(Context context, String primary, String secondary) {
        if (context == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PRIMARY, normalize(primary))
                .putString(KEY_SECONDARY, normalize(secondary))
                .apply();
    }

    public static boolean isValid(String value) {
        String address = normalize(value);
        if (address.length() == 0) return true;
        if (address.indexOf('/') >= 0 || address.indexOf(' ') >= 0
                || address.indexOf("://") >= 0) return false;
        if (address.indexOf(':') >= 0) {
            try {
                return InetAddress.getByName(address).getHostAddress().indexOf(':') >= 0;
            } catch (Exception ignored) {
                return false;
            }
        }
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.length() == 0 || part.length() > 3) return false;
            for (int index = 0; index < part.length(); index++) {
                if (part.charAt(index) < '0' || part.charAt(index) > '9') return false;
            }
            try {
                if (Integer.parseInt(part) > 255) return false;
            } catch (Exception ignored) {
                return false;
            }
        }
        return true;
    }

    public static String summary(Context context) {
        String primary = getPrimary(context);
        String secondary = getSecondary(context);
        if (primary.length() == 0 && secondary.length() == 0) return "请求使用系统 DNS";
        if (secondary.length() == 0) return "首选 " + primary;
        if (primary.length() == 0) return "备用 " + secondary;
        return primary + " / " + secondary;
    }

    private static String get(Context context, String key) {
        if (context == null) return "";
        return normalize(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, ""));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
