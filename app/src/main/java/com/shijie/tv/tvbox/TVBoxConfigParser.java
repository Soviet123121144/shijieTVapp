package com.shijie.tv.tvbox;

import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.Locale;

public final class TVBoxConfigParser {
    private static final int MAX_SUGGESTED_NAME_CODE_POINTS = 64;

    private TVBoxConfigParser() {}

    public static TVBoxConfig parse(String sourceUrl, String content) throws Exception {
        TVBoxConfigNormalizer.Result normalized = TVBoxConfigNormalizer.normalize(content);
        if (normalized.pointsToUrl()) throw new IllegalArgumentException("配置正文指向另一个接口，需要先获取该地址");
        JSONObject root = new JSONObject(normalized.json);
        TVBoxConfig config = new TVBoxConfig();
        config.sourceUrl = sourceUrl;
        config.suggestedName = rootSuggestedName(root);
        if (config.suggestedName.length() == 0) config.suggestedName = suggestName(sourceUrl);
        config.spider = resolve(sourceUrl, cleanSpider(root.optString("spider", "")));

        JSONArray sites = root.optJSONArray("sites");
        if (sites != null) for (int i = 0; i < sites.length(); i++) {
            JSONObject item = sites.optJSONObject(i);
            if (item == null) continue;
            TVBoxSite site = new TVBoxSite();
            site.key = item.optString("key", "site_" + i);
            site.name = item.optString("name", site.key);
            site.type = item.optInt("type", 0);
            site.api = item.optString("api", "");
            site.searchable = item.optInt("searchable", 1) != 0;
            site.quickSearch = item.optInt("quickSearch", 0) != 0;
            site.filterable = item.optInt("filterable", 0) != 0;
            site.ext = item.opt("ext");
            if (!site.api.startsWith("csp_") && !site.api.startsWith("http")) site.api = resolve(sourceUrl, site.api);
            config.sites.add(site);
        }

        JSONArray lives = root.optJSONArray("lives");
        if (lives != null) for (int i = 0; i < lives.length(); i++) config.lives.add(String.valueOf(lives.opt(i)));
        JSONArray parses = root.optJSONArray("parses");
        if (parses != null) for (int i = 0; i < parses.length(); i++) config.parses.add(String.valueOf(parses.opt(i)));
        JSONArray flags = root.optJSONArray("flags");
        if (flags != null) for (int i = 0; i < flags.length(); i++) config.flags.add(flags.optString(i));
        JSONArray ijk = root.optJSONArray("ijk");
        config.ijkCount = ijk == null ? 0 : ijk.length();
        return config;
    }

    private static String cleanSpider(String value) {
        int semicolon = value.indexOf(';');
        return semicolon > 0 ? value.substring(0, semicolon) : value;
    }

    private static String rootSuggestedName(JSONObject root) {
        String[] keys = {"name", "title", "configName"};
        for (String key : keys) {
            Object value = root.opt(key);
            if (!(value instanceof String)) continue;
            String cleaned = cleanSuggestedName((String) value);
            if (cleaned.length() > 0) return cleaned;
        }
        JSONArray sites = root.optJSONArray("sites");
        if (sites != null) {
            for (int index = 0; index < sites.length(); index++) {
                JSONObject site = sites.optJSONObject(index);
                if (site == null) continue;
                String cleaned = cleanSuggestedName(site.optString("name", ""));
                if (cleaned.length() > 0 && !cleaned.equalsIgnoreCase("site_" + index)) return cleaned;
            }
        }
        return "";
    }

    private static String cleanSuggestedName(String value) {
        if (value == null) return "";
        StringBuilder cleaned = new StringBuilder();
        boolean pendingSpace = false;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            int type = Character.getType(codePoint);
            boolean separator = Character.isWhitespace(codePoint)
                    || Character.isISOControl(codePoint)
                    || type == Character.FORMAT
                    || type == Character.SPACE_SEPARATOR
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR;
            if (separator) {
                pendingSpace = cleaned.length() > 0;
                continue;
            }
            if (pendingSpace) cleaned.append(' ');
            cleaned.appendCodePoint(codePoint);
            pendingSpace = false;
        }
        String result = cleaned.toString();
        int count = result.codePointCount(0, result.length());
        if (count > MAX_SUGGESTED_NAME_CODE_POINTS) {
            result = result.substring(0, result.offsetByCodePoints(0, MAX_SUGGESTED_NAME_CODE_POINTS)).trim();
        }
        return result;
    }

    public static String suggestName(String sourceUrl) {
        if (sourceUrl == null || sourceUrl.trim().length() == 0) return "TVBox 配置";
        try {
            URI uri = URI.create(sourceUrl.trim());
            String host = uri.getHost();
            if (host == null) host = "";
            host = host.toLowerCase(Locale.US);
            if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[" + host + "]";
            if (host.length() > 0 && uri.getPort() >= 0) host += ":" + uri.getPort();

            String pathName = lastPathSegment(uri.getPath());
            String generated = host;
            if (pathName.length() > 0) generated += (generated.length() == 0 ? "" : "/") + pathName;
            generated = cleanSuggestedName(generated);
            if (generated.length() > 0) return generated;
        } catch (Exception ignored) { }
        return "TVBox 配置";
    }

    private static String lastPathSegment(String path) {
        if (path == null || path.length() == 0) return "";
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') end--;
        if (end == 0) return "";
        int start = path.lastIndexOf('/', end - 1) + 1;
        String segment = cleanSuggestedName(path.substring(start, end));
        return ".".equals(segment) || "..".equals(segment) ? "" : segment;
    }

    public static String resolve(String base, String value) {
        if (value == null || value.length() == 0 || value.startsWith("http://") || value.startsWith("https://")) return value == null ? "" : value;
        try { return URI.create(base).resolve(value).toString(); }
        catch (Exception ignored) { return value; }
    }
}
