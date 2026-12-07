package com.shijie.tv.tvbox;

import com.shijie.tv.model.LiveChannel;
import com.shijie.tv.model.LiveGroup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LivePlaylistParser {
    private static final Pattern ATTRIBUTE = Pattern.compile("([A-Za-z0-9_-]+)=\"([^\"]*)\"");
    private static final Pattern DATED_HLS_PATH = Pattern.compile(
            "/(?:19|20)\\d{2}/(?:0?[1-9]|1[0-2])/(?:0?[1-9]|[12]\\d|3[01])/.+\\.m3u8(?:$|[?#])",
            Pattern.CASE_INSENSITIVE);

    public static final class Source {
        public String name = "";
        public String url = "";
        public final Map<String, String> headers = new LinkedHashMap<String, String>();
    }

    private LivePlaylistParser() {}

    public static List<Source> parseSources(String baseUrl, String content) {
        ArrayList<Source> result = new ArrayList<Source>();
        try {
            String text = stripBom(content).trim();
            if (!text.startsWith("{")) return result;
            JSONObject root = new JSONObject(text);
            JSONArray lives = root.optJSONArray("lives");
            if (lives == null) return result;
            for (int i = 0; i < lives.length(); i++) addSource(result, baseUrl, lives.opt(i), "直播源 " + (i + 1));
        } catch (Exception ignored) { }
        return result;
    }

    public static List<Source> parseRawSources(String baseUrl, List<String> rawLives) {
        ArrayList<Source> result = new ArrayList<Source>();
        if (rawLives == null) return result;
        for (int i = 0; i < rawLives.size(); i++) addSource(result, baseUrl, rawLives.get(i), "直播源 " + (i + 1));
        return result;
    }

    private static void addSource(List<Source> result, String baseUrl, Object raw, String fallbackName) {
        if (raw == null || JSONObject.NULL.equals(raw)) return;
        try {
            JSONObject item;
            if (raw instanceof JSONObject) item = (JSONObject) raw;
            else {
                String value = String.valueOf(raw).trim();
                if (value.startsWith("{")) item = new JSONObject(value);
                else {
                    Source source = new Source();
                    source.name = fallbackName;
                    source.url = resolve(baseUrl, value);
                    if (source.url.length() > 0) result.add(source);
                    return;
                }
            }
            if (item.optInt("enable", 1) == 0) return;
            Source source = new Source();
            source.name = clean(item.optString("name", fallbackName));
            source.url = resolve(baseUrl, item.optString("url", "").trim());
            addHeader(source.headers, "User-Agent", first(item, "ua", "userAgent"));
            addHeader(source.headers, "Referer", first(item, "referer", "referrer"));
            JSONObject headers = item.optJSONObject("header");
            if (headers != null) copyHeaders(headers, source.headers);
            if (source.url.length() > 0) result.add(source);
        } catch (Exception ignored) { }
    }

    public static List<LiveGroup> parsePlaylist(String baseUrl, String content, String defaultGroup) throws Exception {
        return parsePlaylist(baseUrl, content, defaultGroup, true);
    }

    public static List<LiveGroup> parseVodPlaylist(String baseUrl, String content, String defaultGroup) throws Exception {
        return parsePlaylist(baseUrl, content, defaultGroup, false);
    }

    private static List<LiveGroup> parsePlaylist(String baseUrl, String content, String defaultGroup,
                                                 boolean liveOnly) throws Exception {
        String text = stripBom(content).trim();
        if (text.length() == 0 || looksLikeHtml(text)) {
            return new ArrayList<LiveGroup>();
        }
        boolean vodPlaylist = isLikelyVodPlaylist(text, defaultGroup);
        if (liveOnly && vodPlaylist) return new ArrayList<LiveGroup>();
        LinkedHashMap<String, LiveGroup> groups = new LinkedHashMap<String, LiveGroup>();
        if (text.startsWith("{") || text.startsWith("[")) {
            parseJson(baseUrl, text, clean(defaultGroup), groups, liveOnly, vodPlaylist);
        } else {
            parseLines(baseUrl, text, clean(defaultGroup), groups, liveOnly, vodPlaylist);
        }
        return new ArrayList<LiveGroup>(groups.values());
    }

    private static void parseLines(String baseUrl, String text, String defaultGroup,
                                   LinkedHashMap<String, LiveGroup> groups, boolean liveOnly,
                                   boolean vodPlaylist) {
        String group = fallbackGroup(defaultGroup);
        String pendingName = "";
        String pendingGroup = "";
        String pendingLogo = "";
        LinkedHashMap<String, String> pendingHeaders = new LinkedHashMap<String, String>();
        String[] lines = text.replace("\r", "").split("\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.length() == 0 || line.equalsIgnoreCase("#EXTM3U")) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = extinfSeparator(line);
                pendingName = comma >= 0 ? clean(line.substring(comma + 1)) : "";
                String attributes = comma >= 0 ? line.substring(0, comma) : line;
                pendingGroup = attribute(attributes, "group-title");
                pendingLogo = attribute(attributes, "tvg-logo");
                addHeader(pendingHeaders, "User-Agent",
                        firstAttribute(attributes, "http-user-agent", "user-agent"));
                addHeader(pendingHeaders, "Referer",
                        firstAttribute(attributes, "http-referrer", "http-referer", "referer", "referrer"));
                if (pendingName.length() == 0) pendingName = attribute(attributes, "tvg-name");
                continue;
            }
            if (line.startsWith("#EXTGRP:")) {
                pendingGroup = clean(line.substring(8));
                continue;
            }
            if (line.startsWith("#EXTVLCOPT:http-user-agent=")) {
                addHeader(pendingHeaders, "User-Agent", line.substring(27));
                continue;
            }
            if (line.startsWith("#EXTVLCOPT:http-referrer=")) {
                addHeader(pendingHeaders, "Referer", line.substring(25));
                continue;
            }
            if (line.startsWith("#EXTHTTP:")) {
                try { copyHeaders(new JSONObject(line.substring(9)), pendingHeaders); }
                catch (Exception ignored) { }
                continue;
            }
            if (line.startsWith("#")) continue;

            int comma = line.indexOf(',');
            if (comma > 0) {
                String left = clean(line.substring(0, comma));
                String right = line.substring(comma + 1).trim();
                if ("#genre#".equalsIgnoreCase(right)) {
                    group = fallbackGroup(left);
                    pendingName = "";
                    pendingGroup = "";
                    pendingLogo = "";
                    pendingHeaders.clear();
                    continue;
                }
                if (isPlayableUrl(right)) {
                    addChannel(groups, left, right, group, "", pendingHeaders, baseUrl,
                            liveOnly, vodPlaylist);
                    pendingHeaders.clear();
                    continue;
                }
            }
            if (isPlayableUrl(line)) {
                String channelGroup = pendingGroup.length() == 0 ? group : pendingGroup;
                addChannel(groups, pendingName, line, channelGroup, pendingLogo, pendingHeaders, baseUrl,
                        liveOnly, vodPlaylist);
                pendingName = "";
                pendingGroup = "";
                pendingLogo = "";
                pendingHeaders.clear();
            }
        }
    }

    private static int extinfSeparator(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char character = line.charAt(i);
            if (character == '"') quoted = !quoted;
            else if (character == ',' && !quoted) return i;
        }
        return -1;
    }

    private static void parseJson(String baseUrl, String text, String defaultGroup,
                                  LinkedHashMap<String, LiveGroup> groups, boolean liveOnly,
                                  boolean vodPlaylist) throws Exception {
        Object root = text.startsWith("[") ? new JSONArray(text) : new JSONObject(text);
        parseJsonValue(baseUrl, root, fallbackGroup(defaultGroup), groups, liveOnly, vodPlaylist);
    }

    private static void parseJsonValue(String baseUrl, Object value, String group,
                                       LinkedHashMap<String, LiveGroup> groups, boolean liveOnly,
                                       boolean vodPlaylist) {
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                parseJsonValue(baseUrl, array.opt(i), group, groups, liveOnly, vodPlaylist);
            }
            return;
        }
        if (!(value instanceof JSONObject)) return;
        JSONObject object = (JSONObject) value;
        String objectGroup = clean(first(object, "group", "groupName", "category"));
        if (objectGroup.length() == 0 && hasChannelCollection(object)) objectGroup = clean(object.optString("name", ""));
        if (objectGroup.length() == 0) objectGroup = group;

        String url = first(object, "url", "playUrl", "play_url", "stream");
        if (isPlayableUrl(url)) {
            LinkedHashMap<String, String> headers = new LinkedHashMap<String, String>();
            addHeader(headers, "User-Agent", first(object, "ua", "userAgent"));
            addHeader(headers, "Referer", first(object, "referer", "referrer"));
            JSONObject headerObject = object.optJSONObject("header");
            if (headerObject != null) copyHeaders(headerObject, headers);
            addChannel(groups, first(object, "name", "title", "tvgName"), url, objectGroup,
                    first(object, "logo", "tvgLogo", "pic"), headers, baseUrl, liveOnly, vodPlaylist);
        }

        String[] collections = {"groups", "channels", "list", "data", "items"};
        for (String key : collections) {
            Object child = object.opt(key);
            if (child instanceof JSONArray || child instanceof JSONObject) {
                parseJsonValue(baseUrl, child, objectGroup, groups, liveOnly, vodPlaylist);
            }
        }
    }

    private static boolean hasChannelCollection(JSONObject object) {
        return object.opt("channels") instanceof JSONArray || object.opt("list") instanceof JSONArray
                || object.opt("items") instanceof JSONArray;
    }

    private static void addChannel(LinkedHashMap<String, LiveGroup> groups, String rawName, String rawUrl,
                                   String rawGroup, String logo, Map<String, String> inheritedHeaders,
                                   String baseUrl, boolean liveOnly, boolean vodPlaylist) {
        String urlWithOptions = firstStreamUrl(rawUrl.trim());
        LinkedHashMap<String, String> headers = new LinkedHashMap<String, String>();
        if (inheritedHeaders != null) headers.putAll(inheritedHeaders);
        int option = urlWithOptions.indexOf('$');
        if (option > 0) {
            parseOptions(urlWithOptions.substring(option + 1), headers);
            urlWithOptions = urlWithOptions.substring(0, option);
        }
        String url = resolve(baseUrl, urlWithOptions);
        boolean accepted = liveOnly ? isLiveCandidate(rawName, rawGroup, url)
                : isVodCandidate(rawName, rawGroup, url, vodPlaylist);
        if (!accepted) return;
        String groupName = fallbackGroup(clean(rawGroup));
        LiveGroup group = groups.get(groupName);
        if (group == null) {
            group = new LiveGroup();
            group.name = groupName;
            groups.put(groupName, group);
        }
        LiveChannel channel = new LiveChannel();
        channel.name = clean(rawName);
        if (channel.name.length() == 0) channel.name = "未命名频道";
        channel.url = url;
        channel.group = groupName;
        channel.logo = resolve(baseUrl, clean(logo));
        channel.headers.putAll(headers);
        group.channels.add(channel);
    }

    private static void parseOptions(String value, Map<String, String> headers) {
        String[] options = value.split("&");
        for (String option : options) {
            int equals = option.indexOf('=');
            if (equals <= 0) continue;
            String key = option.substring(0, equals).trim().toLowerCase(Locale.US);
            String optionValue = option.substring(equals + 1).trim();
            if ("http-user-agent".equals(key) || "user-agent".equals(key)) addHeader(headers, "User-Agent", optionValue);
            if ("http-referrer".equals(key) || "referer".equals(key) || "referrer".equals(key)) addHeader(headers, "Referer", optionValue);
        }
    }

    private static String firstStreamUrl(String value) {
        int marker = value.indexOf("#http://");
        if (marker < 0) marker = value.indexOf("#https://");
        if (marker < 0) marker = value.indexOf("#rtmp://");
        return marker > 0 ? value.substring(0, marker) : value;
    }

    public static boolean isPlayableUrl(String value) {
        if (value == null) return false;
        String lower = value.trim().toLowerCase(Locale.US);
        return lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("rtmp://") || lower.startsWith("rtsp://")
                || lower.startsWith("udp://") || lower.startsWith("rtp://");
    }

    public static boolean isLikelyDirectStream(String value) {
        if (value == null) return false;
        if (isObviousVodUrl(value)) return false;
        String lower = value.toLowerCase(Locale.US);
        int query = lower.indexOf('?');
        if (query >= 0) lower = lower.substring(0, query);
        return lower.startsWith("rtmp://") || lower.startsWith("rtsp://") || lower.startsWith("udp://")
                || lower.startsWith("rtp://") || lower.endsWith(".m3u8") || lower.endsWith(".mpd")
                || lower.endsWith(".flv") || lower.endsWith(".ts");
    }

    public static boolean isLiveCandidate(String name, String group, String url) {
        if (!isPlayableUrl(url) || isObviousVodUrl(url)) return false;
        String label = clean(name) + " " + clean(group);
        return hasLiveLabel(label) || !hasVodLabel(label);
    }

    public static boolean isLikelyVodSource(Source source) {
        if (source == null) return false;
        String label = clean(source.name);
        if (hasLiveLabel(label)) return false;
        String lower = label.toLowerCase(Locale.US);
        return hasVodLabel(label) || lower.contains("珍藏") || lower.contains("绝品")
                || lower.contains("经典") || lower.contains("美腿") || lower.contains("资源")
                || lower.contains("jable") || lower.contains("pron") || lower.contains("porn");
    }

    private static boolean isVodCandidate(String name, String group, String url, boolean vodPlaylist) {
        if (!isPlayableUrl(url)) return false;
        if (vodPlaylist) return true;
        String label = clean(name) + " " + clean(group);
        return isObviousVodUrl(url) || (hasVodLabel(label) && !hasLiveLabel(label));
    }

    private static boolean isLikelyVodPlaylist(String text, String defaultGroup) {
        String lower = text.toLowerCase(Locale.US);
        if (lower.contains("#ext-x-endlist")
                || lower.contains("generated by enhanced video fetcher")
                || lower.contains("generated by video fetcher")) {
            return true;
        }

        int mediaCount = 0;
        int vodCount = 0;
        int liveCount = 0;
        String[] lines = text.replace("\r", "").split("\n");
        for (String rawLine : lines) {
            String candidate = extractMediaUrl(rawLine.trim());
            if (!isPlayableUrl(candidate)) continue;
            mediaCount++;
            if (isObviousVodUrl(candidate)) vodCount++;
            if (isStrongLiveUrl(candidate)) liveCount++;
            if (mediaCount >= 80) break;
        }
        if (mediaCount >= 3 && vodCount * 4 >= mediaCount * 3) return true;

        String sourceLabel = clean(defaultGroup);
        return mediaCount >= 3 && liveCount == 0 && hasVodLabel(sourceLabel) && !hasLiveLabel(sourceLabel);
    }

    private static String extractMediaUrl(String line) {
        if (line.length() == 0 || line.startsWith("#")) return "";
        int comma = line.indexOf(',');
        if (comma > 0) {
            String right = line.substring(comma + 1).trim();
            if (isPlayableUrl(right)) return firstStreamUrl(right);
        }
        return firstStreamUrl(line);
    }

    private static boolean looksLikeHtml(String text) {
        String prefix = text.substring(0, Math.min(text.length(), 1024)).toLowerCase(Locale.US);
        return prefix.startsWith("<!doctype html") || prefix.startsWith("<html")
                || (prefix.contains("<html") && (prefix.contains("<head") || prefix.contains("<body")));
    }

    private static boolean isObviousVodUrl(String value) {
        if (value == null) return false;
        String lower = value.trim().toLowerCase(Locale.US);
        int option = lower.indexOf('$');
        if (option > 0) lower = lower.substring(0, option);
        String path = lower;
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        int fragment = path.indexOf('#');
        if (fragment >= 0) path = path.substring(0, fragment);
        if (path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".avi")
                || path.endsWith(".mov") || path.endsWith(".webm") || path.endsWith(".m4v")) {
            return true;
        }
        if (lower.contains("/vod/") || lower.contains("/movie/") || lower.contains("/movies/")
                || lower.contains("/episode/") || lower.contains("/playback/")
                || lower.contains("/recorded/") || lower.contains("/video/m3u8/")) {
            return true;
        }
        return DATED_HLS_PATH.matcher(lower).find();
    }

    private static boolean isStrongLiveUrl(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.US);
        return lower.startsWith("rtmp://") || lower.startsWith("rtsp://")
                || lower.startsWith("udp://") || lower.startsWith("rtp://")
                || lower.contains("/live/") || lower.contains("/channel/")
                || lower.contains("/stream/") || lower.contains("/streams/")
                || stripUrlOptions(lower).endsWith(".flv");
    }

    private static String stripUrlOptions(String value) {
        int end = value.length();
        int query = value.indexOf('?');
        if (query >= 0) end = Math.min(end, query);
        int fragment = value.indexOf('#');
        if (fragment >= 0) end = Math.min(end, fragment);
        int option = value.indexOf('$');
        if (option >= 0) end = Math.min(end, option);
        return value.substring(0, end);
    }

    private static boolean hasLiveLabel(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.US);
        return lower.contains("直播") || lower.contains("频道") || lower.contains("電視")
                || lower.contains("电视") || lower.contains("iptv") || containsWord(lower, "live")
                || containsWord(lower, "tv");
    }

    private static boolean hasVodLabel(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.US);
        return lower.contains("点播") || lower.contains("點播") || lower.contains("回放")
                || lower.contains("录播") || lower.contains("錄播") || lower.contains("录像")
                || lower.contains("錄像") || lower.contains("视频") || lower.contains("視頻")
                || lower.contains("影片") || lower.contains("电影") || lower.contains("電影")
                || lower.contains("剧集") || lower.contains("劇集") || lower.contains("短剧")
                || lower.contains("短劇") || lower.contains("电视剧") || lower.contains("電視劇")
                || lower.contains("传媒") || lower.contains("傳媒") || lower.contains("影业")
                || lower.contains("影業") || lower.contains("系列") || lower.contains("嗅探")
                || containsWord(lower, "vod") || containsWord(lower, "movie")
                || containsWord(lower, "episode") || containsWord(lower, "replay")
                || containsWord(lower, "playback");
    }

    private static boolean containsWord(String value, String word) {
        int from = 0;
        while (true) {
            int index = value.indexOf(word, from);
            if (index < 0) return false;
            int before = index - 1;
            int after = index + word.length();
            boolean leftBoundary = before < 0 || !Character.isLetterOrDigit(value.charAt(before));
            boolean rightBoundary = after >= value.length() || !Character.isLetterOrDigit(value.charAt(after));
            if (leftBoundary && rightBoundary) return true;
            from = index + word.length();
        }
    }

    public static List<LiveGroup> merge(List<List<LiveGroup>> values) {
        LinkedHashMap<String, LiveGroup> merged = new LinkedHashMap<String, LiveGroup>();
        for (List<LiveGroup> groups : values) {
            if (groups == null) continue;
            for (LiveGroup incoming : groups) {
                LiveGroup target = merged.get(incoming.name);
                if (target == null) {
                    target = new LiveGroup();
                    target.name = incoming.name;
                    merged.put(target.name, target);
                }
                target.channels.addAll(incoming.channels);
            }
        }
        return new ArrayList<LiveGroup>(merged.values());
    }

    private static String attribute(String line, String key) {
        Matcher matcher = ATTRIBUTE.matcher(line);
        while (matcher.find()) if (key.equalsIgnoreCase(matcher.group(1))) return clean(matcher.group(2));
        return "";
    }

    private static String firstAttribute(String line, String... keys) {
        for (String key : keys) {
            String value = attribute(line, key);
            if (value.length() > 0) return value;
        }
        return "";
    }

    private static String first(JSONObject object, String... keys) {
        for (String key : keys) {
            String value = clean(object.optString(key, ""));
            if (value.length() > 0) return value;
        }
        return "";
    }

    private static void copyHeaders(JSONObject object, Map<String, String> target) {
        JSONArray names = object.names();
        if (names == null) return;
        for (int i = 0; i < names.length(); i++) {
            String key = names.optString(i);
            addHeader(target, key, object.optString(key, ""));
        }
    }

    private static void addHeader(Map<String, String> headers, String key, String value) {
        String cleaned = clean(value);
        if (cleaned.length() > 0) headers.put(key, cleaned);
    }

    private static String fallbackGroup(String value) { return value.length() == 0 ? "其他频道" : value; }

    private static String clean(String value) { return value == null ? "" : value.trim(); }

    private static String stripBom(String value) {
        if (value == null) return "";
        return value.length() > 0 && value.charAt(0) == '\ufeff' ? value.substring(1) : value;
    }

    private static String resolve(String baseUrl, String value) {
        if (value == null || value.length() == 0) return "";
        if (isPlayableUrl(value)) return value;
        try { return URI.create(baseUrl).resolve(value).toString(); }
        catch (Exception ignored) { return value; }
    }
}
