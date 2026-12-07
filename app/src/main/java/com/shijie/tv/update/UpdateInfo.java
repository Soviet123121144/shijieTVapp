package com.shijie.tv.update;

import org.json.JSONObject;

import java.net.URI;
import java.net.URL;
import java.util.Locale;

public final class UpdateInfo {
    public int versionCode;
    public String versionName = "";
    public String apkUrl = "";
    public String sha256 = "";
    public String notes = "";
    public long size;
    public int minSdk = 16;
    public boolean mandatory;

    public static UpdateInfo parse(String manifestUrl, String content) throws Exception {
        String value = content == null ? "" : content.trim();
        if (value.length() > 0 && value.charAt(0) == '\ufeff') value = value.substring(1).trim();
        JSONObject root = new JSONObject(value);
        JSONObject data = root.optJSONObject("data");
        JSONObject object = data == null ? root : data;

        UpdateInfo info = new UpdateInfo();
        info.versionCode = firstInt(object, "versionCode", "version_code");
        if (info.versionCode <= 0) throw new IllegalArgumentException("更新接口缺少有效的 versionCode");
        info.versionName = firstString(object, "versionName", "version_name", "version");
        if (info.versionName.length() == 0) info.versionName = String.valueOf(info.versionCode);
        String apk = firstString(object, "apkUrl", "apk_url", "downloadUrl", "download_url", "apk", "url");
        if (apk.length() == 0) throw new IllegalArgumentException("更新接口缺少 APK 下载地址");
        info.apkUrl = resolve(manifestUrl, apk);
        ensureHttpUrl(info.apkUrl);
        info.sha256 = firstString(object, "sha256", "sha_256").replace(" ", "").toLowerCase(Locale.US);
        info.notes = firstString(object, "notes", "changelog", "changeLog", "description");
        info.size = firstLong(object, "size", "fileSize", "file_size");
        int minSdk = firstInt(object, "minSdk", "min_sdk");
        if (minSdk > 0) info.minSdk = minSdk;
        info.mandatory = object.optBoolean("mandatory", object.optBoolean("force", false));
        return info;
    }

    public boolean isNewerThan(int currentVersionCode) {
        return versionCode > currentVersionCode;
    }

    private static String firstString(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = object.optString(key, "").trim();
            if (value.length() > 0 && !"null".equalsIgnoreCase(value)) return value;
        }
        return "";
    }

    private static int firstInt(JSONObject object, String... keys) {
        for (String key : keys) {
            if (!object.has(key)) continue;
            int value = object.optInt(key, 0);
            if (value > 0) return value;
            try { return Integer.parseInt(object.optString(key, "0")); }
            catch (Exception ignored) { }
        }
        return 0;
    }

    private static long firstLong(JSONObject object, String... keys) {
        for (String key : keys) {
            if (!object.has(key)) continue;
            long value = object.optLong(key, 0);
            if (value > 0) return value;
            try { return Long.parseLong(object.optString(key, "0")); }
            catch (Exception ignored) { }
        }
        return 0;
    }

    private static String resolve(String base, String value) {
        try { return URI.create(base).resolve(value).toString(); }
        catch (Exception ignored) { return value; }
    }

    private static void ensureHttpUrl(String address) throws Exception {
        URL url = new URL(address);
        String protocol = url.getProtocol();
        if (!("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol)) || url.getHost().length() == 0) {
            throw new IllegalArgumentException("APK 下载地址必须是 HTTP 或 HTTPS 地址");
        }
    }
}
