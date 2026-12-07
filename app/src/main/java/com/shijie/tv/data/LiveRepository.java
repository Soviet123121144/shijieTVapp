package com.shijie.tv.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.shijie.tv.model.LiveChannel;
import com.shijie.tv.model.LiveGroup;
import com.shijie.tv.model.LiveSourceRecord;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.net.HttpClient;
import com.shijie.tv.tvbox.LivePlaylistParser;
import com.shijie.tv.tvbox.TVBoxConfigParser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LiveRepository {
    public interface Callback<T> {
        void onSuccess(T value);
        void onError(Exception error);
    }

    private static LiveRepository instance;
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final ExecutorService PARSE_EXECUTOR = Executors.newSingleThreadExecutor();
    private final Context context;
    private final SharedPreferences preferences;
    private final ArrayList<LiveSourceRecord> records = new ArrayList<LiveSourceRecord>();
    private List<LiveGroup> cachedGroups;

    public static synchronized LiveRepository get(Context context) {
        if (instance == null) instance = new LiveRepository(context.getApplicationContext());
        return instance;
    }

    private LiveRepository(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("live_source", Context.MODE_PRIVATE);
        loadRecords();
    }

    public List<LiveSourceRecord> all() { return Collections.unmodifiableList(records); }

    public LiveSourceRecord active() {
        for (LiveSourceRecord record : records) if (record.active) return record;
        return records.isEmpty() ? null : records.get(0);
    }

    public String getEndpoint() {
        LiveSourceRecord active = active();
        return active == null ? "" : active.url;
    }

    public LiveSourceRecord add(String name, String endpoint) {
        LiveSourceRecord record = new LiveSourceRecord();
        record.id = UUID.randomUUID().toString();
        record.url = endpoint == null ? "" : endpoint.trim();
        record.name = cleanName(name, record.url);
        record.active = records.isEmpty();
        records.add(record);
        normalizeActive();
        saveRecords();
        clearMemoryCache();
        return record;
    }

    public void update(LiveSourceRecord record, String name, String endpoint) {
        if (record == null || !records.contains(record)) return;
        record.url = endpoint == null ? "" : endpoint.trim();
        record.name = cleanName(name, record.url);
        saveRecords();
        clearMemoryCache();
    }

    public void setActive(LiveSourceRecord target) {
        if (target == null || !records.contains(target)) return;
        for (LiveSourceRecord record : records) record.active = record == target;
        saveRecords();
        clearMemoryCache();
    }

    public LiveSourceRecord remove(LiveSourceRecord target) {
        if (target == null) return active();
        boolean wasActive = target.active;
        records.remove(target);
        if (wasActive) {
            for (LiveSourceRecord record : records) record.active = false;
            if (!records.isEmpty()) records.get(0).active = true;
        }
        normalizeActive();
        saveRecords();
        clearMemoryCache();
        return active();
    }

    public void setEndpoint(String endpoint) {
        String value = endpoint == null ? "" : endpoint.trim();
        if (value.length() == 0) {
            records.clear();
            saveRecords();
            clearMemoryCache();
            return;
        }
        LiveSourceRecord active = active();
        if (active == null) add("", value);
        else update(active, active.name, value);
    }

    public void clearMemoryCache() { cachedGroups = null; }

    public void load(boolean forceRefresh, final Callback<List<LiveGroup>> callback) {
        if (!forceRefresh && cachedGroups != null) {
            callback.onSuccess(cachedGroups);
            return;
        }
        String endpoint = getEndpoint();
        if (endpoint.length() > 0) {
            loadEndpoint(endpoint, callback);
            return;
        }
        try {
            TVBoxConfig config = SourceRepository.get(context).activeConfig();
            if (config == null) throw new IllegalStateException("请先添加直播源接口");
            List<LivePlaylistParser.Source> sources = LivePlaylistParser.parseRawSources(config.sourceUrl, config.lives);
            if (sources.isEmpty()) throw new IllegalStateException("当前配置没有直播源，请添加直播源接口");
            loadSources(sources, callback);
        } catch (Exception error) { callback.onError(error); }
    }

    private void loadEndpoint(final String endpoint, final Callback<List<LiveGroup>> callback) {
        if (LivePlaylistParser.isLikelyDirectStream(endpoint)) {
            LivePlaylistParser.Source source = new LivePlaylistParser.Source();
            source.name = "直播";
            source.url = endpoint;
            finishParsed(singleChannel(source), callback);
            return;
        }
        HttpClient.getLargeTextResponse(endpoint, Collections.<String, String>emptyMap(), new HttpClient.Callback<HttpClient.TextResponse>() {
            public void onSuccess(final HttpClient.TextResponse response) {
                PARSE_EXECUTOR.execute(new Runnable() {
                    public void run() {
                        try {
                            final List<LivePlaylistParser.Source> sources = LivePlaylistParser.parseSources(
                                    response.finalUrl, response.body);
                            if (!sources.isEmpty()) {
                                postToMain(new Runnable() {
                                    public void run() { loadSources(sources, callback); }
                                });
                                return;
                            }
                            final List<LiveGroup> groups = LivePlaylistParser.parsePlaylist(
                                    response.finalUrl, response.body, "直播");
                            postToMain(new Runnable() {
                                public void run() { finishParsed(groups, callback); }
                            });
                        } catch (final Exception error) {
                            postToMain(new Runnable() {
                                public void run() { callback.onError(error); }
                            });
                        }
                    }
                });
            }

            public void onError(Exception error) { callback.onError(error); }
        });
    }

    private void loadSources(final List<LivePlaylistParser.Source> sources,
                             final Callback<List<LiveGroup>> callback) {
        final ArrayList<List<LiveGroup>> loaded = new ArrayList<List<LiveGroup>>();
        final int[] remaining = {sources.size()};
        final Exception[] firstError = {null};
        for (final LivePlaylistParser.Source source : sources) {
            if (LivePlaylistParser.isLikelyDirectStream(source.url)) {
                loaded.add(singleChannel(source));
                finishSource(loaded, remaining, firstError, callback);
                continue;
            }
            HttpClient.getLargeTextResponse(source.url, source.headers, new HttpClient.Callback<HttpClient.TextResponse>() {
                public void onSuccess(final HttpClient.TextResponse response) {
                    PARSE_EXECUTOR.execute(new Runnable() {
                        public void run() {
                            try {
                                final List<LiveGroup> groups = LivePlaylistParser.parsePlaylist(
                                        response.finalUrl, response.body, source.name);
                                applyHeaders(groups, source);
                                postToMain(new Runnable() {
                                    public void run() {
                                        loaded.add(groups);
                                        finishSource(loaded, remaining, firstError, callback);
                                    }
                                });
                            } catch (final Exception error) {
                                postToMain(new Runnable() {
                                    public void run() {
                                        if (firstError[0] == null) firstError[0] = error;
                                        finishSource(loaded, remaining, firstError, callback);
                                    }
                                });
                            }
                        }
                    });
                }

                public void onError(Exception error) {
                    if (firstError[0] == null) firstError[0] = error;
                    finishSource(loaded, remaining, firstError, callback);
                }
            });
        }
    }

    private void finishSource(ArrayList<List<LiveGroup>> loaded, int[] remaining, Exception[] firstError,
                              Callback<List<LiveGroup>> callback) {
        remaining[0]--;
        if (remaining[0] > 0) return;
        List<LiveGroup> merged = LivePlaylistParser.merge(loaded);
        if (countChannels(merged) == 0) {
            Exception error = firstError[0] == null ? new IllegalStateException("直播源没有返回可播放频道") : firstError[0];
            callback.onError(new IllegalStateException("直播源加载失败：" + error.getMessage(), error));
            return;
        }
        finishParsed(merged, callback);
    }

    private void finishParsed(List<LiveGroup> groups, Callback<List<LiveGroup>> callback) {
        if (countChannels(groups) == 0) {
            callback.onError(new IllegalStateException("直播源没有返回可播放频道"));
            return;
        }
        cachedGroups = groups;
        callback.onSuccess(groups);
    }

    private static void postToMain(Runnable action) {
        MAIN_HANDLER.post(action);
    }

    private static List<LiveGroup> singleChannel(LivePlaylistParser.Source source) {
        LiveGroup group = new LiveGroup();
        group.name = source.name.length() == 0 ? "直播" : source.name;
        LiveChannel channel = new LiveChannel();
        channel.name = group.name;
        channel.group = group.name;
        channel.url = source.url;
        channel.headers.putAll(source.headers);
        group.channels.add(channel);
        ArrayList<LiveGroup> result = new ArrayList<LiveGroup>();
        result.add(group);
        return result;
    }

    private static void applyHeaders(List<LiveGroup> groups, LivePlaylistParser.Source source) {
        if (source.headers.isEmpty()) return;
        for (LiveGroup group : groups) {
            for (LiveChannel channel : group.channels) {
                for (String key : source.headers.keySet()) {
                    if (!channel.headers.containsKey(key)) channel.headers.put(key, source.headers.get(key));
                }
            }
        }
    }

    private static int countChannels(List<LiveGroup> groups) {
        int count = 0;
        if (groups != null) for (LiveGroup group : groups) count += group.channels.size();
        return count;
    }

    private void loadRecords() {
        String value = preferences.getString("records", "");
        if (value.length() > 0) {
            try {
                JSONArray array = new JSONArray(value);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.optJSONObject(i);
                    if (object == null) continue;
                    LiveSourceRecord record = new LiveSourceRecord();
                    record.id = object.optString("id", UUID.randomUUID().toString());
                    record.name = object.optString("name", "").trim();
                    record.url = object.optString("url", "").trim();
                    record.active = object.optBoolean("active", false);
                    if (record.url.length() > 0) {
                        if (record.name.length() == 0) record.name = cleanName("", record.url);
                        records.add(record);
                    }
                }
            } catch (Exception ignored) { records.clear(); }
        }
        if (records.isEmpty()) {
            String legacy = preferences.getString("endpoint", "").trim();
            if (legacy.length() > 0) {
                LiveSourceRecord record = new LiveSourceRecord();
                record.id = UUID.randomUUID().toString();
                record.name = cleanName("", legacy);
                record.url = legacy;
                record.active = true;
                records.add(record);
                saveRecords();
            }
        }
        normalizeActive();
    }

    private void normalizeActive() {
        LiveSourceRecord selected = null;
        for (LiveSourceRecord record : records) {
            if (record.active && selected == null) selected = record;
            else record.active = false;
        }
        if (selected == null && !records.isEmpty()) records.get(0).active = true;
    }

    private void saveRecords() {
        JSONArray array = new JSONArray();
        try {
            for (LiveSourceRecord record : records) {
                JSONObject object = new JSONObject();
                object.put("id", record.id);
                object.put("name", record.name);
                object.put("url", record.url);
                object.put("active", record.active);
                array.put(object);
            }
        } catch (Exception ignored) { }
        preferences.edit().putString("records", array.toString()).remove("endpoint").apply();
    }

    private static String cleanName(String name, String url) {
        String value = name == null ? "" : name.trim();
        if (value.length() > 0) return value;
        return TVBoxConfigParser.suggestName(url).replace("TVBox 配置", "直播源");
    }
}
