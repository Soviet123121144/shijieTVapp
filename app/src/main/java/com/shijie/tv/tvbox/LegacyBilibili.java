package com.shijie.tv.tvbox;

import android.os.Build;

import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.net.HttpClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

import okhttp3.Request;
import okhttp3.Response;

public final class LegacyBilibili {
    private static final String API = "https://api.bilibili.com";
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android TV) ShijieTV/0.3.0";

    private LegacyBilibili() { }

    public static boolean supports(TVBoxConfig config, TVBoxSite site) {
        if (Build.VERSION.SDK_INT > 16 || config == null || site == null || config.sourceUrl == null
                || !config.sourceUrl.endsWith("/bb.json")) return false;
        if (!(site.ext instanceof JSONObject)) return false;
        JSONObject ext = (JSONObject) site.ext;
        return "Bilibili".equalsIgnoreCase(ext.optString("class", ""));
    }

    public static String home(TVBoxSite site) throws Exception {
        return page(site, "popular", 1, true);
    }

    public static String category(TVBoxSite site, String category, int page) throws Exception {
        return page(site, category, page, false);
    }

    public static String search(TVBoxSite site, String keyword) throws Exception {
        return page(site, "recommend", 1, false);
    }

    public static String detail(TVBoxSite site, String id) throws Exception {
        JSONObject response = get(API + "/x/web-interface/view?bvid=" + encode(id));
        JSONObject data = requireData(response);
        JSONObject item = baseItem(data);
        item.put("vod_content", clean(data.optString("desc", "")));
        item.put("vod_actor", data.optJSONObject("owner") == null ? "" : data.optJSONObject("owner").optString("name", ""));
        JSONArray pages = data.optJSONArray("pages");
        StringBuilder playUrl = new StringBuilder();
        if (pages != null) for (int i = 0; i < pages.length(); i++) {
            JSONObject page = pages.optJSONObject(i);
            if (page == null) continue;
            if (playUrl.length() > 0) playUrl.append('#');
            String name = page.optString("part", "P" + (i + 1));
            playUrl.append(name.replace("#", " ").replace("$", " "))
                    .append('$').append(id).append('|').append(page.optLong("cid"));
        }
        item.put("vod_play_from", "Bilibili");
        item.put("vod_play_url", playUrl.toString());
        JSONObject root = new JSONObject();
        root.put("list", new JSONArray().put(item));
        return root.toString();
    }

    public static String player(String episodeId) throws Exception {
        String[] values = episodeId.split("\\|", 2);
        if (values.length != 2) throw new IllegalStateException("Bilibili 播放参数无效");
        String address = API + "/x/player/playurl?bvid=" + encode(values[0]) + "&cid=" + encode(values[1]) + "&qn=64&fnval=0";
        JSONObject data = requireData(get(address));
        JSONArray durl = data.optJSONArray("durl");
        if (durl == null || durl.length() == 0) throw new IllegalStateException("Bilibili 未返回播放地址");
        JSONObject result = new JSONObject();
        result.put("parse", 0);
        result.put("url", durl.getJSONObject(0).optString("url", ""));
        result.put("header", new JSONObject().put("Referer", "https://www.bilibili.com/").put("User-Agent", USER_AGENT));
        return result.toString();
    }

    private static String page(TVBoxSite site, String category, int page, boolean includeClasses) throws Exception {
        String address;
        if ("precious".equals(category)) {
            address = API + "/x/web-interface/popular/precious?page_size=20&page=" + Math.max(1, page);
        } else if ("recommend".equals(category)) {
            address = API + "/x/web-interface/index/top/feed/rcmd?ps=20&fresh_idx=" + Math.max(1, page);
        } else {
            address = API + "/x/web-interface/popular?ps=20&pn=" + Math.max(1, page);
        }
        JSONObject data = requireData(get(address));
        JSONArray source = data.optJSONArray("list");
        if (source == null) source = data.optJSONArray("item");
        JSONArray items = new JSONArray();
        if (source != null) for (int i = 0; i < source.length(); i++) {
            JSONObject value = source.optJSONObject(i);
            if (value != null && value.optString("bvid", "").length() > 0) items.put(baseItem(value));
        }
        JSONObject root = new JSONObject();
        root.put("page", page);
        root.put("list", items);
        if (includeClasses) {
            JSONArray classes = new JSONArray();
            classes.put(category("popular", "热门"));
            classes.put(category("recommend", "推荐"));
            classes.put(category("precious", "入站必刷"));
            root.put("class", classes);
        }
        return root.toString();
    }

    private static JSONObject category(String id, String name) throws Exception {
        return new JSONObject().put("type_id", id).put("type_name", name);
    }

    private static JSONObject baseItem(JSONObject value) throws Exception {
        JSONObject item = new JSONObject();
        item.put("vod_id", value.optString("bvid", ""));
        item.put("vod_name", clean(value.optString("title", "未命名")));
        item.put("vod_pic", normalizeImage(value.optString("pic", "")));
        String type = value.optString("tname", value.optString("goto", "Bilibili"));
        item.put("vod_class", type);
        item.put("vod_remarks", formatDuration(value.optInt("duration", 0)));
        item.put("vod_content", clean(value.optString("desc", "")));
        return item;
    }

    private static JSONObject requireData(JSONObject response) throws Exception {
        if (response.optInt("code", -1) != 0) throw new IllegalStateException("Bilibili API " + response.optInt("code"));
        JSONObject data = response.optJSONObject("data");
        if (data == null) throw new IllegalStateException("Bilibili 响应为空");
        return data;
    }

    private static JSONObject get(String address) throws Exception {
        Request request = new Request.Builder()
                .url(HttpClient.networkUrl(address).toString())
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.bilibili.com/")
                .header("Accept", "application/json")
                .header("Accept-Encoding", "identity")
                .get()
                .build();
        Response response = HttpClient.okHttpClient().newCall(request).execute();
        try {
            int status = response.code();
            String body = response.body() == null ? "" : response.body().string();
            if (status < 200 || status >= 400) throw new IllegalStateException("Bilibili HTTP " + status);
            return new JSONObject(body);
        } finally {
            response.close();
        }
    }

    private static String formatDuration(int seconds) {
        if (seconds <= 0) return "";
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String normalizeImage(String value) {
        if (value.startsWith("//")) return "https:" + value;
        return value.replace("http://", "https://");
    }

    private static String clean(String value) {
        return value.replaceAll("<[^>]+>", "").replace("&quot;", "\"")
                .replace("&amp;", "&").replace("&#39;", "'").trim();
    }

    private static String encode(String value) {
        try { return java.net.URLEncoder.encode(value, "UTF-8"); }
        catch (Exception ignored) { return value; }
    }
}
