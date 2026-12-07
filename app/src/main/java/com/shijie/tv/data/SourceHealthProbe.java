package com.shijie.tv.data;

import android.content.Context;
import android.os.SystemClock;

import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.net.HttpClient;
import com.shijie.tv.tvbox.TVBoxConfigParser;
import com.shijie.tv.tvbox.TVBoxContentParser;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 配置源健康探测。
 *
 * “已同步”只说明配置 JSON 能读，站点早空了也照样显示已同步。这里对每个源
 * 实际请求一次首页接口，用返回条目数和响应耗时算一个 0-100 分，供自动切换使用。
 *
 * 全部是阻塞调用，必须在后台线程执行。
 */
public final class SourceHealthProbe {
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_PROBE_SITES = 3;
    private static final int USABLE_SCORE = 40;

    public static final class Result {
        public final int score;
        public final int itemCount;
        public final long latencyMs;
        public final String note;

        Result(int score, int itemCount, long latencyMs, String note) {
            this.score = score;
            this.itemCount = itemCount;
            this.latencyMs = latencyMs;
            this.note = note;
        }
    }

    private static OkHttpClient client;

    private SourceHealthProbe() {}

    private static synchronized OkHttpClient client() {
        if (client == null) {
            client = HttpClient.okHttpClient().newBuilder()
                    .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .build();
        }
        return client;
    }

    /** 探测全部配置源并写入分数，最后按分数自动切换活跃源。 */
    public static int probeAll(Context context) {
        SourceRepository repository = SourceRepository.get(context);
        ArrayList<SourceRecord> snapshot = new ArrayList<SourceRecord>(repository.all());
        int available = 0;
        for (SourceRecord record : snapshot) {
            if (record.rawConfig == null || record.rawConfig.length() == 0) {
                repository.updateHealth(record, 0, 0, 0L, "配置未同步");
                continue;
            }
            Result result = probe(record);
            repository.updateHealth(record, result.score, result.itemCount, result.latencyMs, result.note);
            if (result.score >= USABLE_SCORE) available++;
        }
        repository.activateBestByHealth(false);
        return available;
    }

    public static Result probe(SourceRecord record) {
        TVBoxConfig config;
        try {
            String baseUrl = record.resolvedUrl == null || record.resolvedUrl.length() == 0
                    ? record.url : record.resolvedUrl;
            config = TVBoxConfigParser.parse(baseUrl, record.rawConfig);
            config.sourceId = record.id;
        } catch (Exception error) {
            return new Result(0, 0, 0L, "配置解析失败");
        }

        List<TVBoxSite> direct = new ArrayList<TVBoxSite>();
        List<TVBoxSite> spider = new ArrayList<TVBoxSite>();
        for (TVBoxSite site : config.sites) {
            if (site == null || site.api == null || site.api.length() == 0) continue;
            if (ContentRepository.isDirectCms(site)) direct.add(site);
            else spider.add(site);
        }

        if (direct.isEmpty() && spider.isEmpty()) {
            if (!config.lives.isEmpty()) {
                return new Result(45, config.lives.size(), 0L, "仅直播源");
            }
            return new Result(5, 0, 0L, "配置里没有可用站点");
        }

        String lastError = "";
        int probes = Math.min(MAX_PROBE_SITES, direct.size());
        for (int index = 0; index < probes; index++) {
            TVBoxSite site = direct.get(index);
            long startedAt = SystemClock.elapsedRealtime();
            try {
                String body = httpGet(ContentRepository.homeCmsUrl(site), false);
                long latency = SystemClock.elapsedRealtime() - startedAt;
                TVBoxContentParser.Page page =
                        TVBoxContentParser.parsePage(body, site.key, site.name);
                int items = page.items.size();
                if (items > 0) {
                    return new Result(score(items, latency), items, latency,
                            "首页 " + items + " 条 / " + latency + "ms");
                }
                int categories = page.categories.size();
                if (categories > 0) {
                    return new Result(40, categories, latency,
                            "仅目录 " + categories + " 个分类 / " + latency + "ms");
                }
                lastError = "首页无内容";
            } catch (Exception error) {
                lastError = error.getMessage() == null ? "请求失败" : error.getMessage();
            }
        }

        if (!spider.isEmpty()) {
            String jarUrl = config.spider == null ? "" : config.spider.trim();
            if (jarUrl.startsWith("http")) {
                long startedAt = SystemClock.elapsedRealtime();
                try {
                    httpGet(jarUrl, true);
                    long latency = SystemClock.elapsedRealtime() - startedAt;
                    return new Result(55, 0, latency, "Spider 源，插件可达 / " + latency + "ms");
                } catch (Exception error) {
                    lastError = "Spider 插件不可达";
                }
            }
            return new Result(20, 0, 0L, "Spider 源未验证：" + lastError);
        }

        return new Result(12, 0, 0L, "站点不可用：" + lastError);
    }

    /** 条目数为主、耗时为辅，映射到 0-100。 */
    static int score(int items, long latencyMs) {
        int base;
        if (items >= 60) base = 96;
        else if (items >= 30) base = 90;
        else if (items >= 12) base = 82;
        else if (items >= 4) base = 72;
        else if (items >= 1) base = 62;
        else base = 25;
        if (latencyMs > 8000L) base -= 15;
        else if (latencyMs > 4000L) base -= 8;
        return Math.max(0, Math.min(100, base));
    }

    private static String httpGet(String url, boolean probeOnly) throws Exception {
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", "ShijieTV/" + com.shijie.tv.BuildConfig.VERSION_NAME)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-cache")
                .get()
                .build();
        Response response = client().newCall(request).execute();
        try {
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) throw new IOException("响应为空");
            if (!probeOnly) return body.string();
            // 只确认插件可下载，不把整个 JAR 拉进内存。
            InputStream stream = body.byteStream();
            byte[] buffer = new byte[256];
            int read = stream.read(buffer);
            return read <= 0 ? "" : new String(buffer, 0, read, "UTF-8");
        } finally {
            response.close();
        }
    }
}