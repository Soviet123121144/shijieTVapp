package com.shijie.tv.data;

import android.os.Build;

import com.shijie.tv.tvbox.TVBoxConfigNormalizer;
import com.shijie.tv.tvbox.TVBoxConfigParser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 远端配置源清单。
 *
 * 清单返回的是一批“候选配置接口”，应用据此自动新增、更新和下线配置源，
 * 用户不再需要手工搜索地址。
 *
 * 支持三种写法：
 * 1. { "version": 3, "updatedAt": 1700000000000, "sources": [ { "name": "...", "url": "...", "minApi": 16 } ] }
 * 2. { "urls": [ { "name": "...", "url": "..." } ] }      // 与多仓格式兼容
 * 3. [ { "name": "...", "url": "..." } ]                  // 纯数组
 */
public final class SourceManifest {
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_ENTRIES = 60;

    public static final class Entry {
        public final String name;
        public final String url;
        public final int minApi;
        public final int weight;
        public final String note;

        Entry(String name, String url, int minApi, int weight, String note) {
            this.name = name;
            this.url = url;
            this.minApi = minApi;
            this.weight = weight;
            this.note = note;
        }
    }

    public static final class Model {
        public final int version;
        public final long updatedAt;
        public final List<Entry> entries;
        /** 真正拉到这份清单的地址（重定向后的最终地址），用于记住可用镜像。 */
        public final String sourceUrl;

        Model(int version, long updatedAt, List<Entry> entries) {
            this(version, updatedAt, entries, "");
        }

        Model(int version, long updatedAt, List<Entry> entries, String sourceUrl) {
            this.version = version;
            this.updatedAt = updatedAt;
            this.entries = Collections.unmodifiableList(entries);
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
        }

        public boolean isEmpty() { return entries.isEmpty(); }
    }

    private SourceManifest() {}

    /** 同步拉取并解析清单，调用方需自行放在后台线程。 */
    public static Model fetch(String address) throws Exception {
        if (address == null || address.trim().length() == 0) {
            throw new IllegalArgumentException("源清单地址为空");
        }
        String url = address.trim();
        if (!TVBoxConfigNormalizer.isHttpUrl(url)) {
            throw new IllegalArgumentException("源清单地址必须是 HTTP 或 HTTPS 接口");
        }

        OkHttpClient client = com.shijie.tv.net.HttpClient.okHttpClient().newBuilder()
                .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build();
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "ShijieTV/" + com.shijie.tv.BuildConfig.VERSION_NAME)
                .header("Accept", "application/json, text/plain, */*")
                .header("Cache-Control", "no-cache")
                .get()
                .build();

        Response response = client.newCall(request).execute();
        try {
            if (!response.isSuccessful()) {
                throw new IOException("源清单请求失败：HTTP " + response.code());
            }
            ResponseBody body = response.body();
            String text = body == null ? "" : body.string();
            String finalUrl = response.request().url().toString();
            return parse(text, finalUrl);
        } finally {
            response.close();
        }
    }

    public static Model parse(String content, String baseUrl) throws Exception {
        return parse(content, baseUrl, Build.VERSION.SDK_INT);
    }

    static Model parse(String content, String baseUrl, int deviceApi) throws Exception {
        String body = content == null ? "" : content.trim();
        if (body.length() == 0) throw new IllegalStateException("源清单内容为空");

        JSONObject root = null;
        JSONArray items = null;
        if (body.startsWith("{")) {
            root = new JSONObject(body);
            items = root.optJSONArray("sources");
            if (items == null) items = root.optJSONArray("urls");
        } else if (body.startsWith("[")) {
            items = new JSONArray(body);
        }
        if (items == null) throw new IllegalStateException("源清单缺少 sources 数组");

        int version = root == null ? 0 : root.optInt("version", 0);
        long updatedAt = root == null ? 0L : parseTimestamp(root.opt("updatedAt"));

        ArrayList<Entry> entries = new ArrayList<Entry>();
        for (int index = 0; index < items.length() && entries.size() < MAX_ENTRIES; index++) {
            Object raw = items.opt(index);
            Entry entry = raw instanceof JSONObject
                    ? parseEntry((JSONObject) raw, baseUrl, deviceApi)
                    : parseEntry(raw == null ? "" : String.valueOf(raw), baseUrl, deviceApi);
            if (entry == null) continue;
            boolean duplicate = false;
            for (Entry existing : entries) {
                if (existing.url.equalsIgnoreCase(entry.url)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) entries.add(entry);
        }
        return new Model(version, updatedAt, entries, baseUrl);
    }

    private static Entry parseEntry(JSONObject item, String baseUrl, int deviceApi) {
        String name = item.optString("name", "").trim();
        if (name.length() == 0) name = item.optString("sourceName", "").trim();
        String url = item.optString("url", "").trim();
        if (url.length() == 0) url = item.optString("sourceUrl", "").trim();
        int minApi = item.optInt("minApi", 0);
        int weight = item.optInt("weight", 0);
        String note = item.optString("note", item.optString("desc", "")).trim();
        return buildEntry(name, url, minApi, weight, note, baseUrl, deviceApi);
    }

    private static Entry parseEntry(String value, String baseUrl, int deviceApi) {
        return buildEntry("", value, 0, 0, "", baseUrl, deviceApi);
    }

    private static Entry buildEntry(String name, String url, int minApi, int weight, String note,
                                    String baseUrl, int deviceApi) {
        if (url.length() == 0) return null;
        String resolved = TVBoxConfigParser.resolve(baseUrl, url);
        int keyMarker = resolved.indexOf(";pk;");
        String requestAddress = keyMarker < 0 ? resolved : resolved.substring(0, keyMarker);
        if (!TVBoxConfigNormalizer.isHttpUrl(requestAddress)) return null;
        // 老电视是 Dalvik（API 16），minApi 高于本机的一律剔除，避免拉回一堆跑不了的 Spider 源。
        if (minApi > 0 && minApi > deviceApi) return null;
        if (name.length() == 0) name = TVBoxConfigParser.suggestName(resolved);
        return new Entry(name, resolved, minApi, weight, note);
    }

    private static long parseTimestamp(Object value) {
        if (value == null || value == JSONObject.NULL) return 0L;
        if (value instanceof Number) return ((Number) value).longValue();
        String text = String.valueOf(value).trim();
        if (text.length() == 0) return 0L;
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            // 允许 "2026-12-07" 这类日期字符串，仅作展示，不参与判断
            return 0L;
        }
    }
}