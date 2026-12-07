package com.shijie.tv.data;

import android.content.Context;

import com.shijie.tv.model.CategoryFilter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class CategoryFilterStore {
    private static final String PREFS = "category_filters";
    private static final String KEY_DATA = "data";
    private static final int MAX_ENTRIES = 200;

    private final Context context;

    CategoryFilterStore(Context context) {
        this.context = context.getApplicationContext();
    }

    List<CategoryFilter> load(String sourceId, long revision, String siteKey, String categoryId) {
        try {
            JSONObject root = data();
            JSONObject entry = root.optJSONObject(key(sourceId, revision, siteKey, categoryId));
            return entry == null ? null : decode(entry.optJSONArray("filters"));
        } catch (Exception ignored) { return null; }
    }

    void save(String sourceId, long revision, String siteKey, String categoryId,
              List<CategoryFilter> filters) {
        if (filters == null || filters.isEmpty() || categoryId == null || categoryId.length() == 0) return;
        try {
            JSONObject root = data();
            JSONObject entry = new JSONObject();
            entry.put("savedAt", System.currentTimeMillis());
            entry.put("filters", encode(filters));
            root.put(key(sourceId, revision, siteKey, categoryId), entry);
            trim(root);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DATA, root.toString()).apply();
        } catch (Exception ignored) { }
    }

    private JSONObject data() {
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DATA, "{}");
        try { return new JSONObject(raw); }
        catch (Exception ignored) { return new JSONObject(); }
    }

    private static JSONArray encode(List<CategoryFilter> filters) throws Exception {
        JSONArray result = new JSONArray();
        for (CategoryFilter filter : filters) {
            JSONObject definition = new JSONObject();
            definition.put("key", filter.key);
            definition.put("name", filter.name);
            JSONArray options = new JSONArray();
            for (CategoryFilter.Option option : filter.options) {
                JSONObject value = new JSONObject();
                value.put("name", option.name);
                value.put("value", option.value);
                options.put(value);
            }
            definition.put("options", options);
            result.put(definition);
        }
        return result;
    }

    private static List<CategoryFilter> decode(JSONArray definitions) {
        if (definitions == null) return null;
        ArrayList<CategoryFilter> result = new ArrayList<CategoryFilter>();
        for (int i = 0; i < definitions.length(); i++) {
            JSONObject definition = definitions.optJSONObject(i);
            if (definition == null) continue;
            CategoryFilter filter = new CategoryFilter();
            filter.key = definition.optString("key", "");
            filter.name = definition.optString("name", filter.key);
            JSONArray options = definition.optJSONArray("options");
            if (options != null) for (int j = 0; j < options.length(); j++) {
                JSONObject value = options.optJSONObject(j);
                if (value == null) continue;
                CategoryFilter.Option option = new CategoryFilter.Option();
                option.name = value.optString("name", "");
                option.value = value.optString("value", "");
                if (option.name.length() > 0) filter.options.add(option);
            }
            if (filter.key.length() > 0 && !filter.options.isEmpty()) result.add(filter);
        }
        return result.isEmpty() ? null : result;
    }

    private static void trim(JSONObject root) {
        while (root.length() > MAX_ENTRIES) {
            String oldestKey = null;
            long oldest = Long.MAX_VALUE;
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = root.optJSONObject(key);
                long savedAt = entry == null ? 0L : entry.optLong("savedAt", 0L);
                if (savedAt < oldest) {
                    oldest = savedAt;
                    oldestKey = key;
                }
            }
            if (oldestKey == null) return;
            root.remove(oldestKey);
        }
    }

    private static String key(String sourceId, long revision, String siteKey, String categoryId) {
        return safe(sourceId) + "\n" + revision + "\n" + safe(siteKey) + "\n" + safe(categoryId);
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
