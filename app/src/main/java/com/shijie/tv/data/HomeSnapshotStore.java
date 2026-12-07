package com.shijie.tv.data;

import android.content.Context;

import com.shijie.tv.model.Category;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.tvbox.TVBoxContentParser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;

public final class HomeSnapshotStore {
    private static final String PREFS = "home_snapshot";
    private static final String KEY_DATA = "data";
    private static final long MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L;
    private static final int MAX_ITEMS = 48;

    private HomeSnapshotStore() {}

    public static void save(Context context, String sourceId, long revision, TVBoxContentParser.Page page) {
        if (context == null || page == null || page.items.isEmpty()) return;
        try {
            JSONObject root = new JSONObject();
            root.put("sourceId", safe(sourceId));
            root.put("revision", revision);
            root.put("savedAt", System.currentTimeMillis());
            root.put("page", page.page);
            root.put("pageCount", page.pageCount);
            root.put("total", page.total);
            JSONArray categories = new JSONArray();
            for (Category category : page.categories) {
                JSONObject value = new JSONObject();
                value.put("id", category.id);
                value.put("name", category.name);
                categories.put(value);
            }
            root.put("categories", categories);
            JSONArray items = new JSONArray();
            for (int i = 0; i < page.items.size() && i < MAX_ITEMS; i++) items.put(toJson(page.items.get(i)));
            root.put("items", items);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DATA, root.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static TVBoxContentParser.Page load(Context context, String sourceId, long revision) {
        if (context == null) return null;
        try {
            String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DATA, "");
            if (raw.length() == 0) return null;
            JSONObject root = new JSONObject(raw);
            if (!safe(sourceId).equals(root.optString("sourceId", ""))
                    || revision != root.optLong("revision", -1L)
                    || System.currentTimeMillis() - root.optLong("savedAt", 0L) > MAX_AGE_MS) return null;
            TVBoxContentParser.Page page = new TVBoxContentParser.Page();
            page.page = root.optInt("page", 1);
            page.pageCount = root.optInt("pageCount", 1);
            page.total = root.optInt("total", 0);
            JSONArray categories = root.optJSONArray("categories");
            if (categories != null) for (int i = 0; i < categories.length(); i++) {
                JSONObject value = categories.optJSONObject(i);
                if (value == null) continue;
                Category category = new Category();
                category.id = value.optString("id", "");
                category.name = value.optString("name", category.id);
                if (category.id.length() > 0) page.categories.add(category);
            }
            JSONArray items = root.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                JSONObject value = items.optJSONObject(i);
                if (value != null) page.items.add(fromJson(value));
            }
            return page.items.isEmpty() ? null : page;
        } catch (Exception ignored) { return null; }
    }

    private static JSONObject toJson(MediaEntry item) throws Exception {
        JSONObject value = new JSONObject();
        value.put("id", item.id);
        value.put("name", item.name);
        value.put("pic", item.pic);
        value.put("remarks", item.remarks);
        value.put("year", item.year);
        value.put("type", item.type);
        value.put("area", item.area);
        value.put("language", item.language);
        value.put("actor", item.actor);
        value.put("director", item.director);
        value.put("content", item.content);
        value.put("sourceId", item.sourceId);
        value.put("sourceName", item.sourceName);
        value.put("siteKey", item.siteKey);
        value.put("siteName", item.siteName);
        value.put("playFrom", item.playFrom);
        value.put("playUrl", item.playUrl);
        value.put("legacySource", item.legacySource);
        JSONObject headers = new JSONObject();
        for (Map.Entry<String, String> header : item.headers.entrySet()) headers.put(header.getKey(), header.getValue());
        value.put("headers", headers);
        return value;
    }

    private static MediaEntry fromJson(JSONObject value) {
        MediaEntry item = new MediaEntry();
        item.id = value.optString("id", "");
        item.name = value.optString("name", "");
        item.pic = value.optString("pic", "");
        item.remarks = value.optString("remarks", "");
        item.year = value.optString("year", "");
        item.type = value.optString("type", "");
        item.area = value.optString("area", "");
        item.language = value.optString("language", "");
        item.actor = value.optString("actor", "");
        item.director = value.optString("director", "");
        item.content = value.optString("content", "");
        item.sourceId = value.optString("sourceId", "");
        item.sourceName = value.optString("sourceName", "");
        item.siteKey = value.optString("siteKey", "");
        item.siteName = value.optString("siteName", "");
        item.playFrom = value.optString("playFrom", "");
        item.playUrl = value.optString("playUrl", "");
        item.legacySource = value.optBoolean("legacySource", false);
        JSONObject headers = value.optJSONObject("headers");
        if (headers != null) {
            Iterator<String> names = headers.keys();
            while (names.hasNext()) {
                String name = names.next();
                item.headers.put(name, headers.optString(name, ""));
            }
        }
        return item;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
