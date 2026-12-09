package com.shijie.tv.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.shijie.tv.BuildConfig;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.net.HttpClient;
import com.shijie.tv.tvbox.TVBoxConfigParser;
import com.shijie.tv.tvbox.TVBoxConfigNormalizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;

public class SourceRepository {
    private static final String TAG = "ShijieTV";
    private static final int MAX_CONFIG_POINTER_DEPTH = 3;
    private static final int DEFAULT_SOURCES_VERSION = 3;
    private static final String RETIRED_DEFAULT_OK_URL = "https://clun.top/ok.json";
    private static final int MAX_HTML_MULTI_ENTRIES = 30;
    private static final java.util.regex.Pattern HTML_ANCHOR = java.util.regex.Pattern.compile(
            "<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL);
    public static final long AUTO_REFRESH_INTERVAL_MS = 12L * 60L * 60L * 1000L;
    /** 清单同步周期：6 小时。 */
    public static final long MANIFEST_REFRESH_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final String KEY_MANIFEST_URL = "manifestUrl";
    private static final String KEY_MANIFEST_RESOLVED = "manifestResolvedUrl";
    private static final String KEY_MANIFEST_CHECKED_AT = "manifestCheckedAt";
    private static final String KEY_MANIFEST_LAST_ERROR = "manifestLastError";
    /** 内置备用镜像：任一地址可达即可完成自动更新，换网络环境不用改包。 */
    private static final String[] MANIFEST_MIRRORS = new String[]{
            "http://192.168.1.8:8000/sources.json",
            "http://192.168.31.241:8000/sources.json"
    };
    private static final String KEY_MANIFEST_APPLIED_AT = "manifestAppliedAt";
    private static final String KEY_MANIFEST_VERSION = "manifestVersion";
    private static final String KEY_MANIFEST_URLS = "manifestUrls";
    private static final String KEY_SITE_PREFS = "sitePreferred";
    private static final String KEY_SITE_CHOSEN = "siteChosen";
    private static final String KEY_AUTO_SWITCH = "autoSwitchSite";
    private static final String KEY_MANIFEST_COUNT = "manifestCount";
    private static final String[][] DEFAULT_SOURCES = new String[][]{
            {"VBox 自用", "https://clun.top/box.json"},
            {"TVBox PG", "https://clun.top/jsm.json"},
            {"TVBox 18+", "https://clun.top/fun.json"},
            {"TVBox 张佬 A", "https://clun.top/aa.json"},
            {"TVBox 张佬 B", "https://clun.top/bb.json"},
            {"TVBox 多仓", "https://gitlab.com/noimank/tvbox/-/raw/main/tvboxmuti.json"}
    };

    public static final class SyncCancelledException extends Exception {
        SyncCancelledException() { super("配置同步已取消"); }
    }

    public static final class AutoRefreshSummary {
        public final int succeeded;
        public final int total;
        public final long completedAt;

        AutoRefreshSummary(int succeeded, int total, long completedAt) {
            this.succeeded = succeeded;
            this.total = total;
            this.completedAt = completedAt;
        }
    }

    public static AutoRefreshSummary summaryOf(int succeeded, int total, long completedAt) {
        return new AutoRefreshSummary(succeeded, total, completedAt);
    }

    public static final class MultiSourceEntry {
        public final String name;
        public final String url;

        MultiSourceEntry(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    private static final class MultiSourceException extends Exception {
        final List<MultiSourceEntry> entries;

        MultiSourceException(List<MultiSourceEntry> entries) {
            super("发现多仓配置接口");
            this.entries = entries;
        }
    }

    public interface Callback<T> {
        void onSuccess(T value);
        void onError(Exception error);
    }

    private static SourceRepository instance;
    private final Context context;
    private final SharedPreferences preferences;
    private final List<SourceRecord> records = new ArrayList<SourceRecord>();
    private boolean autoRefreshInProgress;

    public static synchronized SourceRepository get(Context context) {
        if (instance == null) instance = new SourceRepository(context.getApplicationContext());
        return instance;
    }

    private SourceRepository(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("sources", Context.MODE_PRIVATE);
        load();
    }

    public List<SourceRecord> all() { return Collections.unmodifiableList(records); }

    public long lastAutoRefreshAt() { return preferences.getLong("lastAutoRefreshAt", 0L); }

    public int lastAutoRefreshSucceeded() { return preferences.getInt("lastAutoRefreshSucceeded", 0); }

    public int lastAutoRefreshTotal() { return preferences.getInt("lastAutoRefreshTotal", 0); }

    public synchronized boolean isAutoRefreshInProgress() { return autoRefreshInProgress; }

    static boolean needsAutoRefresh(SourceRecord record, long now) {
        if (record == null || record.url == null || record.url.trim().length() == 0) return false;
        long reference = Math.max(record.updatedAt, record.autoRefreshAttemptAt);
        return reference <= 0L || now - reference >= AUTO_REFRESH_INTERVAL_MS;
    }

    public synchronized long millisecondsUntilNextAutoRefresh(long now) {
        if (autoRefreshInProgress) return 5L * 60L * 1000L;
        long delay = AUTO_REFRESH_INTERVAL_MS;
        boolean found = false;
        for (SourceRecord record : records) {
            if (record.url == null || record.url.trim().length() == 0) continue;
            found = true;
            long reference = Math.max(record.updatedAt, record.autoRefreshAttemptAt);
            if (reference <= 0L) return 0L;
            delay = Math.min(delay, Math.max(0L, AUTO_REFRESH_INTERVAL_MS - (now - reference)));
        }
        return found ? delay : AUTO_REFRESH_INTERVAL_MS;
    }

    public synchronized boolean refreshAllIfDue(final Callback<AutoRefreshSummary> callback) {
        return refreshAllInternal(false, callback);
    }

    /** 后台线程用：阻塞等待一轮刷新结束，force=true 时忽略 12 小时调度限制。 */
    public AutoRefreshSummary refreshAllBlocking(boolean force, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AutoRefreshSummary[] holder = new AutoRefreshSummary[1];
        boolean started = refreshAllInternal(force, new Callback<AutoRefreshSummary>() {
            public void onSuccess(AutoRefreshSummary summary) {
                holder[0] = summary;
                latch.countDown();
            }

            public void onError(Exception error) { latch.countDown(); }
        });
        if (!started) return new AutoRefreshSummary(0, 0, System.currentTimeMillis());
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return holder[0] == null
                ? new AutoRefreshSummary(0, 0, System.currentTimeMillis()) : holder[0];
    }

    private synchronized boolean refreshAllInternal(boolean force, final Callback<AutoRefreshSummary> callback) {
        if (autoRefreshInProgress) return false;
        final long startedAt = System.currentTimeMillis();
        final ArrayList<SourceRecord> targets = new ArrayList<SourceRecord>();
        for (SourceRecord record : records) {
            if (record.url == null || record.url.trim().length() == 0) continue;
            if (force || needsAutoRefresh(record, startedAt)) targets.add(record);
        }
        if (targets.isEmpty()) return false;

        autoRefreshInProgress = true;
        for (SourceRecord record : targets) record.autoRefreshAttemptAt = startedAt;
        save();
        final int[] remaining = new int[]{targets.size()};
        final int[] succeeded = new int[]{0};
        for (final SourceRecord record : targets) {
            refresh(record, new Callback<SourceRecord>() {
                public void onSuccess(SourceRecord value) { finishAutoRefresh(targets.size(), remaining, succeeded, true, callback); }
                public void onError(Exception error) { finishAutoRefresh(targets.size(), remaining, succeeded, false, callback); }
            });
        }
        return true;
    }

    private synchronized void finishAutoRefresh(int total, int[] remaining, int[] succeeded, boolean success,
                                                Callback<AutoRefreshSummary> callback) {
        if (success) succeeded[0]++;
        remaining[0]--;
        if (remaining[0] > 0) return;
        autoRefreshInProgress = false;
        long completedAt = System.currentTimeMillis();
        preferences.edit()
                .putLong("lastAutoRefreshAt", completedAt)
                .putInt("lastAutoRefreshSucceeded", succeeded[0])
                .putInt("lastAutoRefreshTotal", total)
                .apply();
        if (callback != null) callback.onSuccess(new AutoRefreshSummary(succeeded[0], total, completedAt));
    }

    public SourceRecord active() {
        for (SourceRecord record : records) if (record.active) return record;
        return records.isEmpty() ? null : records.get(0);
    }

    public TVBoxConfig activeConfig() throws Exception {
        SourceRecord active = active();
        if (active == null || active.rawConfig.length() == 0) return null;
        return configForRecord(active);
    }

    public List<TVBoxConfig> searchConfigs() {
        ArrayList<TVBoxConfig> result = new ArrayList<TVBoxConfig>();
        ArrayList<SourceRecord> ordered = new ArrayList<SourceRecord>();
        SourceRecord active = active();
        if (active != null) ordered.add(active);
        for (SourceRecord record : records) if (record != active) ordered.add(record);
        for (SourceRecord record : ordered) {
            if (record.rawConfig.length() == 0) continue;
            try {
                result.add(configForRecord(record));
            } catch (Exception error) {
                Log.w(TAG, "跳过无法解析的搜索配置源 " + record.name, error);
            }
        }
        return result;
    }

    public TVBoxConfig configById(String sourceId) throws Exception {
        if (sourceId == null || sourceId.length() == 0) return activeConfig();
        SourceRecord record = findById(sourceId);
        if (record == null) throw new IllegalStateException("内容所属配置源已被删除，请重新搜索");
        if (record.rawConfig.length() == 0) throw new IllegalStateException("内容所属配置源尚未同步，请先同步配置");
        return configForRecord(record);
    }

    private TVBoxConfig configForRecord(SourceRecord record) throws Exception {
        String baseUrl = record.resolvedUrl.length() == 0 ? record.url : record.resolvedUrl;
        TVBoxConfig config = TVBoxConfigParser.parse(baseUrl, record.rawConfig);
        config.sourceId = record.id;
        config.sourceName = record.name;
        config.sourceRevision = record.revision;
        return config;
    }

    public SourceRecord add(final String url, final Callback<SourceRecord> callback) {
        return addRecord("", url, callback);
    }

    public SourceRecord add(final String name, final String url, final Callback<SourceRecord> callback) {
        return addRecord(name, url, callback);
    }

    private SourceRecord addRecord(final String presetName, final String url, final Callback<SourceRecord> callback) {
        SourceRecord existing = findDuplicateSource(url);
        if (existing != null) {
            if (presetName != null && presetName.trim().length() > 0) {
                existing.presetName = presetName.trim();
                existing.name = existing.presetName;
            }
            save();
            refresh(existing, new Callback<SourceRecord>() {
                public void onSuccess(SourceRecord value) {
                    setActive(value);
                    callback.onSuccess(value);
                }

                public void onError(Exception error) { callback.onError(error); }
            });
            return existing;
        }
        final SourceRecord record = new SourceRecord();
        ensureId(record);
        record.url = url == null ? "" : url.trim();
        record.presetName = presetName == null ? "" : presetName.trim();
        record.name = record.presetName.length() == 0
                ? TVBoxConfigParser.suggestName(record.url) : record.presetName;
        record.active = records.isEmpty();
        records.add(record);
        normalizeActive();
        save();
        refresh(record, new Callback<SourceRecord>() {
            public void onSuccess(SourceRecord value) {
                setActive(value);
                callback.onSuccess(value);
            }

            public void onError(Exception error) {
                if (error instanceof MultiSourceException) {
                    expandMultiSource(record, (MultiSourceException) error, callback);
                    return;
                }
                callback.onError(error);
            }
        });
        return record;
    }

    public void update(final SourceRecord record, final String url, final Callback<SourceRecord> callback) {
        if (!records.contains(record)) {
            callback.onError(new IllegalStateException("该配置已被删除"));
            return;
        }
        final String nextUrl = url == null ? "" : url.trim();
        if (nextUrl.equals(record.url)) {
            refresh(record, activateOnSuccess(callback));
            return;
        }

        final int generation = ++record.syncGeneration;
        final String previousState = record.state;
        record.state = "验证中";
        save();
        fetch(nextUrl, new FetchCallback() {
            public void onSuccess(String resolvedUrl, String value, TVBoxConfig config) {
                if (!isCurrent(record, generation)) {
                    callback.onError(new SyncCancelledException());
                    return;
                }
                record.url = nextUrl;
                record.presetName = "";
                applyFetched(record, resolvedUrl, value, config);
                setActive(record);
                callback.onSuccess(record);
            }

            public void onError(Exception error, String state) {
                if (!isCurrent(record, generation)) {
                    callback.onError(new SyncCancelledException());
                    return;
                }
                if (error instanceof MultiSourceException) {
                    expandMultiSource(record, (MultiSourceException) error, callback);
                    return;
                }
                record.state = previousState;
                save();
                callback.onError(error);
            }
        });
    }

    public void update(final SourceRecord record, final String ignoredName, final String url, final Callback<SourceRecord> callback) {
        update(record, url, callback);
    }

    public SourceRecord remove(SourceRecord target) {
        int index = records.indexOf(target);
        if (index < 0) return active();
        boolean wasActive = target.active;
        target.syncGeneration++;
        records.remove(index);
        if (wasActive && !records.isEmpty()) records.get(Math.min(index, records.size() - 1)).active = true;
        normalizeActive();
        save();
        return active();
    }

    public synchronized int clearAll() {
        int count = records.size();
        for (SourceRecord record : records) record.syncGeneration++;
        records.clear();
        preferences.edit()
                .putString("records", "[]")
                .putInt("defaultSourcesVersion", DEFAULT_SOURCES_VERSION)
                .remove("lastAutoRefreshAt")
                .remove("lastAutoRefreshSucceeded")
                .remove("lastAutoRefreshTotal")
                .apply();
        return count;
    }

    public void setActive(SourceRecord target) {
        if (activateRecord(records, target)) save();
    }

    static boolean activateRecord(List<SourceRecord> records, SourceRecord target) {
        if (records == null || !records.contains(target)) return false;
        boolean changed = false;
        for (SourceRecord record : records) {
            boolean active = record == target;
            if (record.active != active) {
                record.active = active;
                changed = true;
            }
        }
        return changed;
    }

    private Callback<SourceRecord> activateOnSuccess(final Callback<SourceRecord> callback) {
        return new Callback<SourceRecord>() {
            public void onSuccess(SourceRecord record) {
                setActive(record);
                callback.onSuccess(record);
            }

            public void onError(Exception error) { callback.onError(error); }
        };
    }

    public void markActiveRuntimeState(String state) {
        SourceRecord record = active();
        if (record == null) return;
        record.state = state;
        save();
    }

    public void markRuntimeState(TVBoxConfig config, String state) {
        if (config == null) return;
        SourceRecord record = findById(config.sourceId);
        if (record == null) {
            for (SourceRecord candidate : records) {
                String resolved = candidate.resolvedUrl.length() == 0 ? candidate.url : candidate.resolvedUrl;
                if (resolved.equals(config.sourceUrl) && candidate.revision == config.sourceRevision) {
                    record = candidate;
                    break;
                }
            }
        }
        if (record == null || record.revision != config.sourceRevision) return;
        record.state = state;
        save();
    }

    public void refresh(final SourceRecord record, final Callback<SourceRecord> callback) {
        if (!records.contains(record)) {
            callback.onError(new IllegalStateException("该配置已被删除"));
            return;
        }
        final int generation = ++record.syncGeneration;
        record.state = "加载中";
        save();
        fetch(record.url, new FetchCallback() {
            public void onSuccess(String resolvedUrl, String value, TVBoxConfig config) {
                if (!isCurrent(record, generation)) {
                    callback.onError(new SyncCancelledException());
                    return;
                }
                applyFetched(record, resolvedUrl, value, config);
                callback.onSuccess(record);
            }

            public void onError(Exception error, String state) {
                if (!isCurrent(record, generation)) {
                    callback.onError(new SyncCancelledException());
                    return;
                }
                if (error instanceof MultiSourceException) {
                    expandMultiSource(record, (MultiSourceException) error, callback);
                    return;
                }
                record.state = state;
                save();
                callback.onError(error);
            }
        });
    }

    /** 探测接口类型：返回多仓列表（含单个仓时返回该列表），普通配置接口返回空列表。不自动展开或同步。 */
    public void probe(final String address, final Callback<List<MultiSourceEntry>> callback) {
        fetch(address, new FetchCallback() {
            public void onSuccess(String resolvedUrl, String value, TVBoxConfig config) {
                callback.onSuccess(Collections.<MultiSourceEntry>emptyList());
            }

            public void onError(Exception error, String state) {
                if (error instanceof MultiSourceException) {
                    callback.onSuccess(((MultiSourceException) error).entries);
                    return;
                }
                callback.onError(error);
            }
        });
    }

    private void fetch(final String address, final FetchCallback callback) {
        fetch(address, 0, new ArrayList<String>(), callback);
    }

    private void fetch(final String address, final int depth, final List<String> visited, final FetchCallback callback) {
        final int keyMarker = address.indexOf(";pk;");
        final String requestAddress = keyMarker < 0 ? address : address.substring(0, keyMarker);
        final String configKey = keyMarker < 0 ? "" : address.substring(keyMarker + 4);
        if (!TVBoxConfigNormalizer.isHttpUrl(requestAddress)) {
            callback.onError(new IllegalArgumentException("配置地址必须是 HTTP 或 HTTPS 接口"), "地址错误");
            return;
        }
        if (depth > MAX_CONFIG_POINTER_DEPTH || visited.contains(address)) {
            callback.onError(new IllegalStateException("配置接口存在循环指向或嵌套层级过深"), "格式错误");
            return;
        }
        final ArrayList<String> nextVisited = new ArrayList<String>(visited);
        nextVisited.add(address);
        HttpClient.getTextResponse(requestAddress, null, new HttpClient.Callback<HttpClient.TextResponse>() {
            public void onSuccess(HttpClient.TextResponse response) {
                try {
                    List<MultiSourceEntry> rawEntries = parseMultiSourceContent(response.finalUrl, response.body);
                    if (rawEntries.isEmpty()) {
                        // 导航式多仓：页面本身是 HTML，里面列出若干接口地址。
                        rawEntries = parseHtmlMultiSource(response.finalUrl, response.body);
                    }
                    if (!rawEntries.isEmpty()) {
                        callback.onError(new MultiSourceException(rawEntries), "多仓源");
                        return;
                    }
                    TVBoxConfigNormalizer.Result normalized = TVBoxConfigNormalizer.normalize(response.body, configKey);
                    if (normalized.pointsToUrl()) {
                        String nextAddress = TVBoxConfigParser.resolve(response.finalUrl, normalized.nextUrl);
                        fetch(nextAddress, depth + 1, nextVisited, callback);
                        return;
                    }
                    List<MultiSourceEntry> entries = parseMultiSourceLinks(response.finalUrl, normalized.json);
                    if (!entries.isEmpty()) {
                        callback.onError(new MultiSourceException(entries), "多仓源");
                        return;
                    }
                    TVBoxConfig config = TVBoxConfigParser.parse(response.finalUrl, normalized.json);
                    callback.onSuccess(response.finalUrl, normalized.json, config);
                } catch (Exception error) {
                    if (SourceErrorClassifier.looksLikeHtml(response.body)) {
                        SourceErrorClassifier.Result result = SourceErrorClassifier.http(200, response.body);
                        callback.onError(new IllegalStateException(result.message, error), result.state);
                        return;
                    }
                    callback.onError(new IllegalStateException("配置内容解析失败：" + error.getMessage(), error), "格式错误");
                }
            }

            public void onError(final Exception error) {
                SourceErrorClassifier.Result result = classify(error);
                callback.onError(new IllegalStateException(result.message, error), result.state);
            }
        });
    }

    private SourceErrorClassifier.Result classify(Exception error) {
        if (error instanceof HttpClient.HttpStatusException) {
            HttpClient.HttpStatusException http = (HttpClient.HttpStatusException) error;
            return SourceErrorClassifier.http(http.statusCode, http.responseBody);
        }
        return SourceErrorClassifier.network(error);
    }

    static List<MultiSourceEntry> parseMultiSourceLinks(String baseUrl, String json) throws Exception {
        ArrayList<MultiSourceEntry> result = new ArrayList<MultiSourceEntry>();
        JSONArray urls = new JSONObject(json).optJSONArray("urls");
        if (urls == null) return result;
        collectMultiSourceEntries(baseUrl, urls, result);
        return result;
    }

    /** 识别原始响应是否为多仓格式：JSON 数组（[{name,url}] 或 ["url"]）或纯文本（每行"名称 地址"）。 */
    static List<MultiSourceEntry> parseMultiSourceContent(String baseUrl, String content) {
        if (content == null) return Collections.emptyList();
        String body = content.trim();
        if (body.length() == 0) return Collections.emptyList();
        if (body.startsWith("[")) {
            try {
                JSONArray array = new JSONArray(body);
                ArrayList<MultiSourceEntry> result = new ArrayList<MultiSourceEntry>();
                collectMultiSourceEntries(baseUrl, array, result);
                return result;
            } catch (Exception ignored) {
                return Collections.emptyList();
            }
        }
        if (body.startsWith("{")) {
            try {
                JSONObject obj = new JSONObject(body);
                JSONArray houses = obj.optJSONArray("storeHouse");
                if (houses != null) {
                    ArrayList<MultiSourceEntry> result = new ArrayList<MultiSourceEntry>();
                    collectStoreHouseEntries(baseUrl, houses, result);
                    return result;
                }
            } catch (Exception ignored) {
                // 不是合法 JSON，继续按单配置处理
            }
            return Collections.emptyList();
        }
        return parseTextMultiSource(baseUrl, body);
    }

    /** 影视仓 storeHouse 多仓：{ "storeHouse": [{ "sourceName": 名称, "sourceUrl": 地址 }] }。 */
    private static void collectStoreHouseEntries(String baseUrl, JSONArray houses, List<MultiSourceEntry> result) {
        for (int index = 0; index < houses.length(); index++) {
            Object raw = houses.opt(index);
            if (!(raw instanceof JSONObject)) continue;
            JSONObject item = (JSONObject) raw;
            String name = item.optString("sourceName", "").trim();
            String value = item.optString("sourceUrl", "").trim();
            if (value.length() == 0) continue;
            String resolved = TVBoxConfigParser.resolve(baseUrl, value);
            int keyMarker = resolved.indexOf(";pk;");
            String requestAddress = keyMarker < 0 ? resolved : resolved.substring(0, keyMarker);
            if (!TVBoxConfigNormalizer.isHttpUrl(requestAddress)) continue;
            boolean duplicate = false;
            for (MultiSourceEntry existing : result) {
                if (existing.url.equalsIgnoreCase(resolved)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                if (name.length() == 0) name = TVBoxConfigParser.suggestName(resolved);
                result.add(new MultiSourceEntry(name, resolved));
            }
        }
    }

    /** 纯文本多仓：每行一个接口，"名称 地址" 或只有地址；以 # 或 // 开头视为注释。 */
    static List<MultiSourceEntry> parseTextMultiSource(String baseUrl, String content) {
        ArrayList<MultiSourceEntry> result = new ArrayList<MultiSourceEntry>();
        if (content == null) return result;
        String[] lines = content.replace('\r', '\n').split("\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.length() == 0 || trimmed.startsWith("#") || trimmed.startsWith("//")) continue;
            String[] parts = trimmed.split("[\\t ]+", 2);
            String urlPart = (parts.length == 2 ? parts[1] : parts[0]).trim();
            String namePart = parts.length == 2 ? parts[0].trim() : "";
            if (!TVBoxConfigNormalizer.isHttpUrl(urlPart)) continue;
            String resolved = TVBoxConfigParser.resolve(baseUrl, urlPart);
            if (!TVBoxConfigNormalizer.isHttpUrl(resolved)) continue;
            boolean duplicate = false;
            for (MultiSourceEntry existing : result) {
                if (existing.url.equalsIgnoreCase(resolved)) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) continue;
            String name = namePart.length() == 0 ? TVBoxConfigParser.suggestName(resolved) : namePart;
            result.add(new MultiSourceEntry(name, resolved));
        }
        if (result.size() == 1) {
            int meaningfulLines = 0;
            boolean namedLine = false;
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.length() == 0 || trimmed.startsWith("#") || trimmed.startsWith("//")) continue;
                meaningfulLines++;
                String[] parts = trimmed.split("[\\t ]+", 2);
                if (parts.length == 2 && TVBoxConfigNormalizer.isHttpUrl(parts[1].trim())) namedLine = true;
            }
            if (meaningfulLines <= 1 && !namedLine) return Collections.emptyList();
        }
        return result;
    }

    /** 导航页式多仓：页面是 HTML，正文里用 <a href> 列出若干配置接口。 */
    static List<MultiSourceEntry> parseHtmlMultiSource(String baseUrl, String html) {
        ArrayList<MultiSourceEntry> result = new ArrayList<MultiSourceEntry>();
        if (html == null || html.length() == 0) return result;
        if (!SourceErrorClassifier.looksLikeHtml(html)) return result;
        Matcher matcher = HTML_ANCHOR.matcher(html);
        while (matcher.find() && result.size() < MAX_HTML_MULTI_ENTRIES) {
            String href = unescapeHtml(matcher.group(1)).trim();
            if (href.length() == 0 || href.startsWith("#") || href.toLowerCase(Locale.US).startsWith("javascript:")) {
                continue;
            }
            if (!looksLikeConfigLink(href)) continue;
            String resolved = TVBoxConfigParser.resolve(baseUrl, href);
            if (!TVBoxConfigNormalizer.isHttpUrl(resolved)) continue;
            if (baseUrl != null && resolved.equalsIgnoreCase(baseUrl.trim())) continue;
            boolean duplicate = false;
            for (MultiSourceEntry existing : result) {
                if (existing.url.equalsIgnoreCase(resolved)) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) continue;
            String label = cleanAnchorText(matcher.group(2));
            if (label.length() == 0 || TVBoxConfigNormalizer.isHttpUrl(label)) {
                // 锚文本就是地址时，取它前面紧跟的那段文字当名字，例如 "<li>自用 <a href=...>"
                label = nearbyLabel(html, matcher.start());
            }
            if (label.length() == 0 || TVBoxConfigNormalizer.isHttpUrl(label)) {
                label = TVBoxConfigParser.suggestName(resolved);
            }
            result.add(new MultiSourceEntry(label, resolved));
        }
        // 导航页不可信：只认同站点的配置链接，且至少两条，否则宁可不展开。
        // 广告页、跳转页里零散的外链不算多仓。
        String baseHost = hostOf(baseUrl);
        int sameHost = 0;
        for (MultiSourceEntry entry : result) {
            if (baseHost.length() > 0 && baseHost.equalsIgnoreCase(hostOf(entry.url))) sameHost++;
        }
        if (sameHost < 2) return new ArrayList<MultiSourceEntry>();
        return result;
    }

    private static String hostOf(String url) {
        if (url == null) return "";
        String value = url.trim();
        int scheme = value.indexOf("://");
        if (scheme < 0) return "";
        String rest = value.substring(scheme + 3);
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        int port = host.indexOf(':');
        if (port >= 0) host = host.substring(0, port);
        return host.toLowerCase(Locale.US);
    }

    private static boolean looksLikeConfigLink(String href) {
        String lower = href.toLowerCase(Locale.US);
        int query = lower.indexOf('?');
        String path = query < 0 ? lower : lower.substring(0, query);
        String[] blocked = new String[]{".css", ".js", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".svg",
                ".woff", ".woff2", ".html", ".htm", ".zip", ".apk", ".mp4"};
        for (String suffix : blocked) {
            if (path.endsWith(suffix)) return false;
        }
        return path.endsWith(".json") || path.endsWith(".txt") || path.endsWith(".php");
    }

    private static String cleanAnchorText(String raw) {
        if (raw == null) return "";
        String text = raw.replaceAll("<[^>]*>", " ");
        text = unescapeHtml(text).replaceAll("\\s+", " ").trim();
        if (text.length() > 40) text = text.substring(0, 40).trim();
        return text;
    }

    /** 取 <a> 前面紧跟的那小段文字当名字，形如 "<li>自用 <a href=...>"。 */
    private static String nearbyLabel(String html, int anchorStart) {
        if (html == null || anchorStart <= 0) return "";
        int liStart = html.lastIndexOf("<li", anchorStart);
        if (liStart < 0 || anchorStart - liStart > 400) return "";
        String segment = cleanAnchorText(html.substring(liStart, anchorStart));
        if (segment.length() == 0) return "";
        // "<li>张佬 <a ...>" 里的标签文字就在最前面，取第一个片段
        String candidate = segment.split("[|/·、,，:：\\s]+")[0].trim();
        if (candidate.length() == 0 || candidate.length() > 16) return "";
        if (candidate.toLowerCase(Locale.US).contains("http")) return "";
        return candidate;
    }

    private static String unescapeHtml(String raw) {
        if (raw == null) return "";
        return raw.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
    }

    private static void collectMultiSourceEntries(String baseUrl, JSONArray urls, List<MultiSourceEntry> result) {
        for (int index = 0; index < urls.length(); index++) {
            Object raw = urls.opt(index);
            String name = "";
            String value = "";
            if (raw instanceof JSONObject) {
                JSONObject item = (JSONObject) raw;
                name = item.optString("name", "").trim();
                value = item.optString("url", "").trim();
            } else if (raw != null) {
                value = String.valueOf(raw).trim();
            }
            if (value.length() == 0) continue;
            String resolved = TVBoxConfigParser.resolve(baseUrl, value);
            int keyMarker = resolved.indexOf(";pk;");
            String requestAddress = keyMarker < 0 ? resolved : resolved.substring(0, keyMarker);
            if (!TVBoxConfigNormalizer.isHttpUrl(requestAddress)) continue;
            boolean duplicate = false;
            for (MultiSourceEntry existing : result) {
                if (existing.url.equalsIgnoreCase(resolved)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                if (name.length() == 0) name = TVBoxConfigParser.suggestName(resolved);
                result.add(new MultiSourceEntry(name, resolved));
            }
        }
    }

    /** 批量导入勾选的多仓接口：逐个创建/复用配置源并同步，成功后将首个可用源设为当前源。 */
    public void importMultiSource(final List<MultiSourceEntry> entries, final Callback<SourceRecord> callback) {
        importMultiSource(entries, SourceRecord.ORIGIN_USER, "", callback);
    }

    /**
     * 多仓展开：子源继承父仓的 origin 并记录 parentUrl。
     * 这样清单里的多仓条目消失后，它展开出来的子源能跟着一起清理。
     */
    private void importMultiSource(final List<MultiSourceEntry> entries, final String origin,
                                   final String parentUrl, final Callback<SourceRecord> callback) {
        if (entries == null || entries.isEmpty()) {
            callback.onError(new IllegalStateException("没有可导入的多仓接口"));
            return;
        }
        final int[] remaining = new int[]{entries.size()};
        final SourceRecord[] firstSuccess = new SourceRecord[]{null};
        final Exception[] lastError = new Exception[]{null};
        for (MultiSourceEntry entry : entries) {
            SourceRecord existing = findDuplicateSource(entry.url);
            final SourceRecord child = existing == null ? new SourceRecord() : existing;
            if (existing == null) {
                ensureId(child);
                child.url = entry.url;
                child.resolvedUrl = entry.url;
                child.active = false;
                if (origin != null && origin.length() > 0) child.origin = origin;
                records.add(child);
            } else if (origin != null && SourceRecord.ORIGIN_MANIFEST.equals(origin)) {
                child.origin = origin;
            }
            if (parentUrl != null && parentUrl.length() > 0) child.parentUrl = parentUrl;
            child.name = entry.name;
            child.presetName = entry.name;
            refresh(child, new Callback<SourceRecord>() {
                public void onSuccess(SourceRecord value) {
                    if (firstSuccess[0] == null) {
                        firstSuccess[0] = value;
                        setActive(value);
                    }
                    finishMultiSourceImport(remaining, firstSuccess, lastError, callback);
                }

                public void onError(Exception error) {
                    lastError[0] = error;
                    finishMultiSourceImport(remaining, firstSuccess, lastError, callback);
                }
            });
        }
        save();
    }

    private void expandMultiSource(final SourceRecord placeholder, MultiSourceException multi,
                                   final Callback<SourceRecord> callback) {
        records.remove(placeholder);
        placeholder.syncGeneration++;
        normalizeActive();
        String origin = placeholder.origin == null || placeholder.origin.length() == 0
                ? SourceRecord.ORIGIN_USER : placeholder.origin;
        // 记下父仓，后面每轮维护会重读它，子源增删才能跟上上游。
        rememberMultiParent(placeholder.url, placeholder.presetName, origin);
        importMultiSource(multi.entries, origin, placeholder.url == null ? "" : placeholder.url, callback);
    }

    private void finishMultiSourceImport(int[] remaining, SourceRecord[] firstSuccess,
                                         Exception[] lastError, Callback<SourceRecord> callback) {
        remaining[0]--;
        if (remaining[0] > 0) return;
        if (firstSuccess[0] != null) callback.onSuccess(firstSuccess[0]);
        else callback.onError(lastError[0] == null ? new IllegalStateException("多仓配置没有可用接口") : lastError[0]);
    }

    private void applyFetched(SourceRecord record, String resolvedUrl, String value, TVBoxConfig config) {
        boolean changed = !value.equals(record.rawConfig);
        String previousState = record.state;
        if (changed) record.revision++;
        applyFetchedName(record, resolvedUrl, config);
        record.resolvedUrl = resolvedUrl;
        record.rawConfig = value;
        record.state = !changed && "内容可用".equals(previousState) ? previousState : fetchedState(config);
        record.updatedAt = System.currentTimeMillis();
        save();
    }

    static String fetchedState(TVBoxConfig config) {
        if (config.sites.isEmpty() && config.lives.isEmpty()) return "配置为空";
        if (config.sites.isEmpty()) return "仅直播";
        return "已同步";
    }

    static void applyFetchedName(SourceRecord record, String resolvedUrl, TVBoxConfig config) {
        if (record.presetName != null && record.presetName.trim().length() > 0) {
            record.name = record.presetName;
            return;
        }
        String suggestedName = config == null ? "" : config.suggestedName;
        if (suggestedName == null || suggestedName.trim().length() == 0) {
            suggestedName = TVBoxConfigParser.suggestName(resolvedUrl);
        }
        record.name = suggestedName;
    }

    private boolean isCurrent(SourceRecord record, int generation) {
        return records.contains(record) && record.syncGeneration == generation;
    }

    private SourceRecord findById(String sourceId) {
        if (sourceId == null || sourceId.length() == 0) return null;
        for (SourceRecord record : records) if (sourceId.equals(record.id)) return record;
        return null;
    }

    static boolean ensureId(SourceRecord record) {
        if (record.id != null && record.id.trim().length() > 0) return false;
        record.id = UUID.randomUUID().toString();
        return true;
    }

    public static List<String> splitConfigAddresses(String value) {
        ArrayList<String> addresses = new ArrayList<String>();
        if (value == null) return addresses;
        String[] lines = value.replace('\r', '\n').split("\\n");
        for (String line : lines) {
            String address = line.trim();
            if (address.length() > 0 && !addresses.contains(address)) addresses.add(address);
        }
        return addresses;
    }

    private interface FetchCallback {
        void onSuccess(String resolvedUrl, String value, TVBoxConfig config);
        void onError(Exception error, String state);
    }

    private void normalizeActive() {
        boolean found = false;
        for (SourceRecord record : records) {
            if (record.active && !found) found = true;
            else if (record.active) record.active = false;
        }
        if (!found && !records.isEmpty()) records.get(0).active = true;
    }

    private SourceRecord findDuplicateSource(String url) {
        String candidate = url == null ? "" : url.trim();
        if (candidate.length() == 0) return null;
        for (SourceRecord record : records) {
            if (sameSourceUrl(candidate, record.url) || sameSourceUrl(candidate, record.resolvedUrl)) return record;
        }
        return null;
    }

    private static boolean sameSourceUrl(String left, String right) {
        return left != null && right != null && left.trim().length() > 0
                && left.trim().equalsIgnoreCase(right.trim());
    }

    static boolean deduplicateRecords(List<SourceRecord> target) {
        boolean changed = false;
        for (int index = 0; index < target.size(); index++) {
            for (int duplicateIndex = target.size() - 1; duplicateIndex > index; duplicateIndex--) {
                SourceRecord first = target.get(index);
                SourceRecord duplicate = target.get(duplicateIndex);
                if (!sameSourceUrl(first.url, duplicate.url)
                        && !sameSourceUrl(first.url, duplicate.resolvedUrl)
                        && !sameSourceUrl(first.resolvedUrl, duplicate.url)
                        && !sameSourceUrl(first.resolvedUrl, duplicate.resolvedUrl)) continue;
                SourceRecord keep = isNewer(duplicate, first) ? duplicate : first;
                keep.active = first.active || duplicate.active;
                target.set(index, keep);
                target.remove(duplicateIndex);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean isNewer(SourceRecord candidate, SourceRecord current) {
        if (candidate.updatedAt != current.updatedAt) return candidate.updatedAt > current.updatedAt;
        if (candidate.revision != current.revision) return candidate.revision > current.revision;
        return candidate.rawConfig.length() > current.rawConfig.length();
    }

    private void load() {
        records.clear();
        boolean addedIds = false;
        try {
            JSONArray array = new JSONArray(preferences.getString("records", "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);
                SourceRecord record = new SourceRecord();
                record.id = object.optString("id", "");
                record.name = object.optString("name", "TVBox 配置");
                record.presetName = object.optString("presetName", "");
                record.url = object.optString("url", "");
                record.resolvedUrl = object.optString("resolvedUrl", record.url);
                record.rawConfig = object.optString("rawConfig", object.optString("rawJson", ""));
                record.state = object.optString("state", "未加载");
                if ("不是配置JSON".equals(record.state)) record.state = "不是配置内容";
                if ("可用".equals(record.state)) record.state = "已同步";
                if ("DNS不可用".equals(record.state)) record.state = "域名失效";
                record.active = object.optBoolean("active", false);
                record.updatedAt = object.optLong("updatedAt", 0);
                record.autoRefreshAttemptAt = object.optLong("autoRefreshAttemptAt", 0);
                record.revision = object.optLong("revision", record.rawConfig.length() == 0 ? 0 : 1);
                record.origin = object.optString("origin", "");
                if (record.origin.length() == 0) {
                    record.origin = isBuiltinUrl(record.url)
                            ? SourceRecord.ORIGIN_BUILTIN : SourceRecord.ORIGIN_USER;
                }
                record.healthScore = object.optInt("healthScore", -1);
                record.healthCheckedAt = object.optLong("healthCheckedAt", 0);
                record.lastItemCount = object.optInt("lastItemCount", 0);
                record.lastLatencyMs = object.optLong("lastLatencyMs", 0);
                record.healthNote = object.optString("healthNote", "");
                record.parentUrl = object.optString("parentUrl", "");
                if (ensureId(record)) addedIds = true;
                records.add(record);
            }
        } catch (Exception ignored) { }
        boolean deduplicated = deduplicateRecords(records);
        boolean needsMigration = preferences.getInt("defaultSourcesVersion", 0) < DEFAULT_SOURCES_VERSION;
        if (needsMigration) {
            removeRetiredDefaultSources(records);
            // 已经由远端清单接管时不再塞入内置兜底源，避免首屏一堆死链。
            if (!hasManifestSources(records)) mergeDefaultSources(records);
        }
        normalizeActive();
        if (needsMigration || addedIds || deduplicated) save();
    }

    static boolean mergeDefaultSources(List<SourceRecord> target) {
        boolean changed = deduplicateRecords(target);
        for (SourceRecord record : target) if (ensureId(record)) changed = true;
        boolean hasActive = false;
        for (SourceRecord record : target) if (record.active) { hasActive = true; break; }
        for (String[] source : DEFAULT_SOURCES) {
            SourceRecord matched = null;
            for (SourceRecord record : target) {
                if (source[1].equalsIgnoreCase(record.url == null ? "" : record.url.trim())) {
                    matched = record;
                    break;
                }
            }
            if (matched == null) {
                matched = new SourceRecord();
                ensureId(matched);
                matched.name = source[0];
                matched.presetName = source[0];
                matched.url = source[1];
                matched.resolvedUrl = source[1];
                matched.state = "待同步";
                matched.origin = SourceRecord.ORIGIN_BUILTIN;
                matched.active = !hasActive;
                hasActive = true;
                target.add(matched);
                changed = true;
            } else if (!source[0].equals(matched.presetName) || !source[0].equals(matched.name)) {
                matched.presetName = source[0];
                matched.name = source[0];
                if (matched.origin == null || matched.origin.length() == 0) {
                    matched.origin = SourceRecord.ORIGIN_BUILTIN;
                }
                changed = true;
            }
        }
        return changed;
    }

    static boolean removeRetiredDefaultSources(List<SourceRecord> target) {
        boolean changed = false;
        for (int index = target.size() - 1; index >= 0; index--) {
            SourceRecord record = target.get(index);
            if (RETIRED_DEFAULT_OK_URL.equalsIgnoreCase(record.url == null ? "" : record.url.trim())
                    && "TVBox OK".equals(record.presetName)) {
                target.remove(index);
                changed = true;
            }
        }
        return changed;
    }

    // ------------------------------------------------------------------
    // 远端源清单：自动新增、改名、下线，用户不需要手工维护地址
    // ------------------------------------------------------------------

    public static final class ManifestApplyResult {
        public final int added;
        public final int renamed;
        public final int removed;
        public final int total;

        ManifestApplyResult(int added, int renamed, int removed, int total) {
            this.added = added;
            this.renamed = renamed;
            this.removed = removed;
            this.total = total;
        }
    }

    public String manifestUrl() {
        String saved = preferences.getString(KEY_MANIFEST_URL, "");
        if (saved != null && saved.trim().length() > 0) return saved.trim();
        String resolved = preferences.getString(KEY_MANIFEST_RESOLVED, "");
        if (resolved != null && resolved.trim().length() > 0) return resolved.trim();
        String fallback = BuildConfig.SOURCE_MANIFEST_URL;
        return fallback == null ? "" : fallback.trim();
    }

    /** 依次尝试的清单地址：手填 > 上次成功的镜像 > 构建默认 > 内置镜像。 */
    public List<String> manifestCandidates() {
        ArrayList<String> urls = new ArrayList<String>();
        addManifestCandidate(urls, preferences.getString(KEY_MANIFEST_URL, null));
        addManifestCandidate(urls, preferences.getString(KEY_MANIFEST_RESOLVED, null));
        addManifestCandidate(urls, BuildConfig.SOURCE_MANIFEST_URL);
        for (String mirror : MANIFEST_MIRRORS) addManifestCandidate(urls, mirror);
        return urls;
    }

    private static void addManifestCandidate(List<String> urls, String url) {
        if (url == null) return;
        String trimmed = url.trim();
        if (trimmed.length() == 0) return;
        if (urls.contains(trimmed)) return;
        urls.add(trimmed);
    }

    public String manifestResolvedUrl() {
        String value = preferences.getString(KEY_MANIFEST_RESOLVED, "");
        return value == null ? "" : value.trim();
    }

    public void setManifestResolvedUrl(String url) {
        preferences.edit().putString(KEY_MANIFEST_RESOLVED, url == null ? "" : url.trim()).apply();
    }

    public long manifestCheckedAt() { return preferences.getLong(KEY_MANIFEST_CHECKED_AT, 0L); }

    public void setManifestCheckedAt(long timestamp) {
        preferences.edit().putLong(KEY_MANIFEST_CHECKED_AT, timestamp).apply();
    }

    public String manifestLastError() {
        String value = preferences.getString(KEY_MANIFEST_LAST_ERROR, "");
        return value == null ? "" : value;
    }

    public void setManifestLastError(String message) {
        preferences.edit().putString(KEY_MANIFEST_LAST_ERROR, message == null ? "" : message).apply();
    }

    public void setManifestUrl(String url) {
        preferences.edit().putString(KEY_MANIFEST_URL, url == null ? "" : url.trim()).apply();
    }

    public long manifestAppliedAt() { return preferences.getLong(KEY_MANIFEST_APPLIED_AT, 0L); }

    public int manifestVersion() { return preferences.getInt(KEY_MANIFEST_VERSION, 0); }

    public int manifestSourceCount() { return preferences.getInt(KEY_MANIFEST_COUNT, 0); }

    public boolean manifestDue(long now) {
        long appliedAt = manifestAppliedAt();
        return appliedAt <= 0L || now - appliedAt >= MANIFEST_REFRESH_INTERVAL_MS;
    }

    // ------------------------------------------------------------------
    // 影源（站点）选择：每条配置记住自己选中的站点
    // ------------------------------------------------------------------

    public String preferredSite(String sourceId) {
        if (sourceId == null || sourceId.length() == 0) return "";
        return readSiteMap(KEY_SITE_PREFS).optString(sourceId, "");
    }

    public void setPreferredSite(String sourceId, String siteKey) {
        writeSiteMap(KEY_SITE_PREFS, sourceId, siteKey);
    }

    /** 上次换源成功的站点：下次遇到网盘源时优先试它，直接跳到能播的站点。 */
    public String autoSwitchSite(String sourceId) {
        if (sourceId == null || sourceId.length() == 0) return "";
        return readSiteMap(KEY_AUTO_SWITCH).optString(sourceId, "");
    }

    public void setAutoSwitchSite(String sourceId, String siteKey) {
        if (sourceId == null || sourceId.length() == 0) return;
        writeSiteMap(KEY_AUTO_SWITCH, sourceId, siteKey);
    }

    /** 用户手动选定的影源：优先级最高，自动挑源失败也不会把它改掉。 */
    public String chosenSite(String sourceId) {
        if (sourceId == null || sourceId.length() == 0) return "";
        return readSiteMap(KEY_SITE_CHOSEN).optString(sourceId, "");
    }

    public void setChosenSite(String sourceId, String siteKey) {
        writeSiteMap(KEY_SITE_CHOSEN, sourceId, siteKey);
    }

    private void writeSiteMap(String key, String sourceId, String siteKey) {
        if (sourceId == null || sourceId.length() == 0) return;
        JSONObject map = readSiteMap(key);
        try {
            if (siteKey == null || siteKey.length() == 0) map.remove(sourceId);
            else map.put(sourceId, siteKey);
        } catch (Exception ignored) {
            return;
        }
        preferences.edit().putString(key, map.toString()).apply();
    }

    private JSONObject readSiteMap(String key) {
        String raw = preferences.getString(key, "");
        if (raw == null || raw.trim().length() == 0) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    public synchronized ManifestApplyResult applyManifest(SourceManifest.Model model) {
        int added = 0;
        int renamed = 0;
        int removed = 0;
        Set<String> incoming = new HashSet<String>();
        if (model != null) {
            for (SourceManifest.Entry entry : model.entries) {
                String key = entry.url.toLowerCase(Locale.US);
                if (!incoming.add(key)) continue;
                SourceRecord existing = findDuplicateSource(entry.url);
                if (existing == null) {
                    SourceRecord record = new SourceRecord();
                    ensureId(record);
                    record.url = entry.url;
                    record.resolvedUrl = entry.url;
                    record.presetName = entry.name;
                    record.name = entry.name;
                    record.origin = SourceRecord.ORIGIN_MANIFEST;
                    record.state = "待同步";
                    records.add(record);
                    added++;
                } else {
                    if (!entry.name.equals(existing.presetName) || !entry.name.equals(existing.name)) {
                        existing.presetName = entry.name;
                        existing.name = entry.name;
                        renamed++;
                    }
                    existing.origin = SourceRecord.ORIGIN_MANIFEST;
                }
            }
        }

        // 清单里已不存在的 manifest 源：非当前使用的直接下线。
        for (int index = records.size() - 1; index >= 0; index--) {
            SourceRecord record = records.get(index);
            if (!record.isManifestSource() || record.active) continue;
            String url = record.url == null ? "" : record.url.toLowerCase(Locale.US);
            if (incoming.contains(url)) continue;
            boolean wasParent = isMultiParent(record.url);
            record.syncGeneration++;
            records.remove(index);
            if (wasParent) forgetMultiParent(record.url);
            removed++;
        }

        // 多仓父源被清单移除后，它展开出来的子源也一并清掉（同样跳过正在使用的）。
        for (int index = records.size() - 1; index >= 0; index--) {
            SourceRecord record = records.get(index);
            if (record.active) continue;
            String parent = record.parentUrl == null ? "" : record.parentUrl.toLowerCase(Locale.US);
            if (parent.length() == 0) continue;
            if (incoming.contains(parent)) continue;
            record.syncGeneration++;
            records.remove(index);
            removed++;
        }

        // 清单里已经没有的多仓父仓，连同它的记录一起忘掉；子源留给下一轮 prune 清。
        for (MultiParent parent : multiParents()) {
            if (!SourceRecord.ORIGIN_MANIFEST.equals(parent.origin)) continue;
            if (incoming.contains(parent.url.toLowerCase(Locale.US))) continue;
            forgetMultiParent(parent.url);
        }

        int manifestCount = countManifestSources();
        if (manifestCount > 0) {
            // 清单已经接管，内置兜底源（非当前使用）可以清掉，避免首屏一堆死链。
            for (int index = records.size() - 1; index >= 0; index--) {
                SourceRecord record = records.get(index);
                if (!record.isBuiltinSource() || record.active) continue;
                record.syncGeneration++;
                records.remove(index);
                removed++;
            }
        }

        normalizeActive();
        StringBuilder manifestUrls = new StringBuilder();
        for (String url : incoming) {
            if (manifestUrls.length() > 0) manifestUrls.append('\n');
            manifestUrls.append(url);
        }
        preferences.edit()
                .putLong(KEY_MANIFEST_APPLIED_AT, System.currentTimeMillis())
                .putInt(KEY_MANIFEST_VERSION, model == null ? 0 : model.version)
                .putInt(KEY_MANIFEST_COUNT, countManifestSources())
                .putString(KEY_MANIFEST_URLS, manifestUrls.toString())
                .apply();
        save();
        return new ManifestApplyResult(added, renamed, removed, countManifestSources());
    }

    /**
     * 上一轮因为"正在使用"而躲过下线的清单源，在切走之后补删。
     * 返回删除条数。
     */
    public synchronized int pruneManifestLeftovers() {
        String joined = preferences.getString(KEY_MANIFEST_URLS, "");
        if (joined == null || joined.trim().length() == 0) return 0;
        Set<String> keep = new HashSet<String>();
        for (String line : joined.split("\n")) {
            String url = line.trim().toLowerCase(Locale.US);
            if (url.length() > 0) keep.add(url);
        }
        if (keep.isEmpty()) return 0;
        int removed = 0;
        for (int index = records.size() - 1; index >= 0; index--) {
            SourceRecord record = records.get(index);
            if (!record.isManifestSource() || record.active) continue;
            String url = record.url == null ? "" : record.url.toLowerCase(Locale.US);
            if (keep.contains(url)) continue;
            record.syncGeneration++;
            records.remove(index);
            removed++;
        }
        if (removed > 0) {
            normalizeActive();
            preferences.edit().putInt(KEY_MANIFEST_COUNT, countManifestSources()).apply();
            save();
        }
        return removed;
    }

    public synchronized int countManifestSources() {
        int count = 0;
        for (SourceRecord record : records) if (record.isManifestSource()) count++;
        return count;
    }

    static boolean hasManifestSources(List<SourceRecord> target) {
        if (target == null) return false;
        for (SourceRecord record : target) if (record.isManifestSource()) return true;
        return false;
    }

    static boolean isBuiltinUrl(String url) {
        if (url == null) return false;
        String value = url.trim();
        for (String[] source : DEFAULT_SOURCES) {
            if (source[1].equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 多仓父仓：定期重读，子源增删跟随上游
    // ------------------------------------------------------------------

    private static final String KEY_MULTI_PARENTS = "multiParents";

    public static final class MultiParent {
        public String url = "";
        public String name = "";
        public String origin = SourceRecord.ORIGIN_MANIFEST;
    }

    public static final class MultiReconcileResult {
        public int added;
        public int removed;
        public int kept;
        public int parentsRefreshed;
        public int parentErrors;
    }

    private synchronized List<MultiParent> multiParents() {
        ArrayList<MultiParent> list = new ArrayList<MultiParent>();
        String raw = preferences.getString(KEY_MULTI_PARENTS, "");
        if (raw == null || raw.length() == 0) return list;
        try {
            JSONArray array = new JSONArray(raw);
            for (int index = 0; index < array.length(); index++) {
                JSONObject item = array.optJSONObject(index);
                if (item == null) continue;
                MultiParent parent = new MultiParent();
                parent.url = item.optString("url", "").trim();
                parent.name = item.optString("name", "").trim();
                parent.origin = item.optString("origin", SourceRecord.ORIGIN_MANIFEST);
                if (parent.url.length() > 0) list.add(parent);
            }
        } catch (Exception ignored) { }
        return list;
    }

    private synchronized void saveMultiParents(List<MultiParent> parents) {
        JSONArray array = new JSONArray();
        for (MultiParent parent : parents) {
            JSONObject item = new JSONObject();
            try {
                item.put("url", parent.url);
                item.put("name", parent.name);
                item.put("origin", parent.origin);
                array.put(item);
            } catch (Exception ignored) { }
        }
        preferences.edit().putString(KEY_MULTI_PARENTS, array.toString()).apply();
    }

    /** 记下多仓父仓地址，后续每轮维护都要重读它看子源有没有变。 */
    public synchronized void rememberMultiParent(String url, String name, String origin) {
        if (url == null || url.trim().length() == 0) return;
        String value = url.trim();
        List<MultiParent> parents = multiParents();
        for (MultiParent parent : parents) {
            if (parent.url.equalsIgnoreCase(value)) {
                if (name != null && name.length() > 0) parent.name = name;
                if (origin != null && origin.length() > 0) parent.origin = origin;
                saveMultiParents(parents);
                return;
            }
        }
        MultiParent parent = new MultiParent();
        parent.url = value;
        parent.name = name == null ? "" : name;
        parent.origin = origin == null || origin.length() == 0
                ? SourceRecord.ORIGIN_USER : origin;
        parents.add(parent);
        saveMultiParents(parents);
    }

    public synchronized void forgetMultiParent(String url) {
        if (url == null || url.trim().length() == 0) return;
        String value = url.trim();
        List<MultiParent> parents = multiParents();
        for (int index = parents.size() - 1; index >= 0; index--) {
            if (parents.get(index).url.equalsIgnoreCase(value)) parents.remove(index);
        }
        saveMultiParents(parents);
    }

    public synchronized boolean isMultiParent(String url) {
        if (url == null) return false;
        for (MultiParent parent : multiParents()) {
            if (parent.url.equalsIgnoreCase(url.trim())) return true;
        }
        return false;
    }

    public List<String> multiParentUrls() {
        ArrayList<String> urls = new ArrayList<String>();
        for (MultiParent parent : multiParents()) urls.add(parent.url);
        return urls;
    }

    /**
     * 重读每个多仓父仓：上游新增的子源补进来，上游去掉的子源删掉。
     * 拉取失败的父仓这一轮原地跳过，避免网络抖动把子源全清空。
     */
    public MultiReconcileResult reconcileMultiSources() {
        MultiReconcileResult result = new MultiReconcileResult();
        List<MultiParent> parents = multiParents();
        if (parents.isEmpty()) return result;
        boolean changed = false;
        for (MultiParent parent : parents) {
            String body;
            try {
                body = fetchMultiParentText(parent.url);
            } catch (Exception error) {
                result.parentErrors++;
                Log.w(TAG, "多仓父仓读取失败：" + parent.url + " / " + error.getMessage());
                continue;
            }
            List<MultiSourceEntry> entries = parseMultiEntries(parent.url, body);
            result.parentsRefreshed++;
            if (entries.isEmpty()) {
                // 上游可能临时返回了单配置或空内容，这一轮不动子源。
                continue;
            }
            Set<String> upstream = new HashSet<String>();
            for (MultiSourceEntry entry : entries) upstream.add(entry.url.toLowerCase(Locale.US));

            synchronized (this) {
                for (MultiSourceEntry entry : entries) {
                    if (findChild(parent.url, entry.url) != null) continue;
                    SourceRecord duplicate = findDuplicateSource(entry.url);
                    if (duplicate != null) {
                        if (duplicate.parentUrl == null || duplicate.parentUrl.length() == 0) {
                            duplicate.parentUrl = parent.url;
                        }
                        continue;
                    }
                    SourceRecord child = new SourceRecord();
                    ensureId(child);
                    child.url = entry.url;
                    child.resolvedUrl = entry.url;
                    child.name = entry.name;
                    child.presetName = entry.name;
                    child.origin = parent.origin;
                    child.parentUrl = parent.url;
                    child.state = "待同步";
                    records.add(child);
                    result.added++;
                    changed = true;
                }

                for (int index = records.size() - 1; index >= 0; index--) {
                    SourceRecord child = records.get(index);
                    if (child.parentUrl == null || !child.parentUrl.equalsIgnoreCase(parent.url)) continue;
                    String url = child.url == null ? "" : child.url.toLowerCase(Locale.US);
                    if (upstream.contains(url)) continue;
                    if (child.active && !switchAwayFrom(child)) {
                        result.kept++;
                        continue;
                    }
                    child.syncGeneration++;
                    records.remove(index);
                    result.removed++;
                    changed = true;
                }

                if (changed) {
                    normalizeActive();
                    save();
                }
            }
        }
        return result;
    }

    /**
     * 父仓已经不在清单里（或被用户删掉）时，它留下的子源就是孤儿。
     * 正在使用的那个先找一个可用替代源，切过去之后再删，避免看电视时配置突然消失。
     */
    public synchronized int pruneOrphanChildren() {
        Set<String> valid = new HashSet<String>();
        for (MultiParent parent : multiParents()) valid.add(parent.url.toLowerCase(Locale.US));
        int removed = 0;
        for (int index = records.size() - 1; index >= 0; index--) {
            SourceRecord record = records.get(index);
            String parent = record.parentUrl == null ? "" : record.parentUrl.toLowerCase(Locale.US);
            if (parent.length() == 0) continue;
            if (valid.contains(parent)) continue;
            if (record.active && !switchAwayFrom(record)) continue;
            record.syncGeneration++;
            records.remove(index);
            removed++;
        }
        // 清单已接管的情况下，剩下的非活跃内置兜底源也一并清掉。
        if (hasManifestSources(records)) {
            for (int index = records.size() - 1; index >= 0; index--) {
                SourceRecord record = records.get(index);
                if (record.active || !record.isBuiltinSource()) continue;
                record.syncGeneration++;
                records.remove(index);
                removed++;
            }
        }
        if (removed > 0) {
            normalizeActive();
            save();
        }
        return removed;
    }

    /** 三种多仓格式都试一遍：对象里的 urls、storeHouse、JSON 数组、纯文本。 */
    private static List<MultiSourceEntry> parseMultiEntries(String baseUrl, String body) {
        List<MultiSourceEntry> entries = parseMultiSourceContent(baseUrl, body);
        if (entries.isEmpty()) {
            entries = parseHtmlMultiSource(baseUrl, body);
        }
        if (!entries.isEmpty()) return entries;
        try {
            entries = parseMultiSourceLinks(baseUrl, body);
        } catch (Exception ignored) {
            entries = Collections.emptyList();
        }
        return entries;
    }

    private SourceRecord findChild(String parentUrl, String url) {
        for (SourceRecord record : records) {
            if (record.parentUrl == null || record.url == null) continue;
            if (!record.parentUrl.equalsIgnoreCase(parentUrl)) continue;
            if (!record.url.equalsIgnoreCase(url)) continue;
            return record;
        }
        return null;
    }

    private boolean switchAwayFrom(SourceRecord orphan) {
        SourceRecord best = null;
        for (SourceRecord record : records) {
            if (record == orphan || !isHealthyCandidate(record)) continue;
            if (best == null || isBetterSource(record, best)) best = record;
        }
        if (best == null) return false;
        setActive(best);
        return true;
    }

    private String fetchMultiParentText(String url) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] body = new String[]{null};
        final Exception[] failure = new Exception[]{null};
        HttpClient.getString(url, Collections.<String, String>emptyMap(), new HttpClient.Callback<String>() {
            public void onSuccess(String value) {
                body[0] = value;
                latch.countDown();
            }

            public void onError(Exception error) {
                failure[0] = error;
                latch.countDown();
            }
        });
        if (!latch.await(20L, TimeUnit.SECONDS)) {
            throw new IllegalStateException("读取超时");
        }
        if (failure[0] != null) throw failure[0];
        return body[0] == null ? "" : body[0];
    }

    // ------------------------------------------------------------------
    // 源健康度：探测结果 + 自动切换到最优源
    // ------------------------------------------------------------------

    public void updateHealth(SourceRecord record, int score, int itemCount, long latencyMs, String note) {
        if (record == null || !records.contains(record)) return;
        record.healthScore = Math.max(0, Math.min(100, score));
        record.healthCheckedAt = System.currentTimeMillis();
        record.lastItemCount = Math.max(0, itemCount);
        record.lastLatencyMs = Math.max(0L, latencyMs);
        record.healthNote = note == null ? "" : note;
        save();
    }

    public synchronized boolean activateBestByHealth(boolean force) {
        SourceRecord best = null;
        for (SourceRecord record : records) {
            if (!isHealthyCandidate(record)) continue;
            if (best == null || isBetterSource(record, best)) best = record;
        }
        if (best == null) return false;

        SourceRecord current = active();
        if (current == null) {
            setActive(best);
            return true;
        }
        if (!force) {
            int currentScore = isHealthyCandidate(current) ? current.healthScore : -1;
            if (best == current) return false;
            if (best.healthScore <= currentScore) return false;
            // 分数拉不开差距就不切，避免两台源互相抖。
            if (best.healthScore - currentScore < 8) return false;
        }
        setActive(best);
        return true;
    }

    static boolean isHealthyCandidate(SourceRecord record) {
        return record != null
                && record.rawConfig != null && record.rawConfig.length() > 0
                && record.healthScore >= 40;
    }

    private static boolean isBetterSource(SourceRecord candidate, SourceRecord current) {
        if (candidate.healthScore != current.healthScore) return candidate.healthScore > current.healthScore;
        if (candidate.lastItemCount != current.lastItemCount) return candidate.lastItemCount > current.lastItemCount;
        return candidate.updatedAt > current.updatedAt;
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (SourceRecord record : records) {
            JSONObject object = new JSONObject();
            try {
                object.put("id", record.id);
                object.put("name", record.name);
                object.put("presetName", record.presetName);
                object.put("url", record.url);
                object.put("resolvedUrl", record.resolvedUrl);
                object.put("rawConfig", record.rawConfig);
                object.put("state", record.state);
                object.put("active", record.active);
                object.put("updatedAt", record.updatedAt);
                object.put("autoRefreshAttemptAt", record.autoRefreshAttemptAt);
                object.put("revision", record.revision);
                object.put("origin", record.origin);
                object.put("parentUrl", record.parentUrl);
                object.put("healthScore", record.healthScore);
                object.put("healthCheckedAt", record.healthCheckedAt);
                object.put("lastItemCount", record.lastItemCount);
                object.put("lastLatencyMs", record.lastLatencyMs);
                object.put("healthNote", record.healthNote);
                array.put(object);
            } catch (Exception ignored) { }
        }
        preferences.edit()
                .putString("records", array.toString())
                .putInt("defaultSourcesVersion", DEFAULT_SOURCES_VERSION)
                .apply();
    }
}
