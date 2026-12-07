package com.shijie.tv.tvbox;

import com.shijie.tv.model.Category;
import com.shijie.tv.model.CategoryFilter;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayLine;
import com.shijie.tv.model.Episode;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.StringReader;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class TVBoxContentParser {
    public static class Page {
        public final List<Category> categories = new ArrayList<Category>();
        public final Map<String, List<CategoryFilter>> filters =
                new LinkedHashMap<String, List<CategoryFilter>>();
        public final List<MediaEntry> items = new ArrayList<MediaEntry>();
        public int page;
        public int pageCount;
        public int pageSize;
        public int total;
        public int searchedSources;
        public int failedSources;
    }

    private TVBoxContentParser() {}

    public static Page parsePage(String json, String siteKey, String siteName) throws Exception {
        if (json.trim().startsWith("<")) return parseXml(json, siteKey, siteName);
        JSONObject root = new JSONObject(json);
        Page page = new Page();
        parsePagination(root, page);
        JSONObject dataObject = root.optJSONObject("data");
        if (dataObject != null) parsePagination(dataObject, page);
        parseFilters(root.optJSONObject("filters"), page);
        if (dataObject != null) parseFilters(dataObject.optJSONObject("filters"), page);
        parseClasses(root, page);
        if (dataObject != null) parseClasses(dataObject, page);
        JSONArray list = findList(root);
        if (list != null) for (int i = 0; i < list.length(); i++) {
            JSONObject object = list.optJSONObject(i);
            if (object != null) page.items.add(parseItem(object, siteKey, siteName));
        }
        if (page.categories.isEmpty() && list != null) deriveCategories(list, page);
        return page;
    }

    private static void parseClasses(JSONObject root, Page page) {
        String[] names = {"class", "classes", "types"};
        for (String name : names) {
            JSONArray classes = root.optJSONArray(name);
            if (classes == null) continue;
            for (int i = 0; i < classes.length(); i++) {
                JSONObject object = classes.optJSONObject(i);
                if (object == null) continue;
                addCategory(page, object.optString("type_id", object.optString("id", "")),
                        object.optString("type_name", object.optString("name", "")));
            }
        }
    }

    private static void deriveCategories(JSONArray list, Page page) {
        for (int i = 0; i < list.length(); i++) {
            JSONObject object = list.optJSONObject(i);
            if (object == null) continue;
            String id = object.optString("type_id", object.optString("typeId", ""));
            String name = object.optString("type_name", object.optString("typeName",
                    object.optString("vod_class", "")));
            addCategory(page, id, name);
        }
    }

    private static void addCategory(Page page, String rawId, String rawName) {
        String id = rawId == null ? "" : rawId.trim();
        if (id.length() == 0) return;
        for (Category existing : page.categories) if (id.equals(existing.id)) return;
        Category category = new Category();
        category.id = id;
        category.name = rawName == null || rawName.trim().length() == 0 ? id : rawName.trim();
        page.categories.add(category);
    }

    private static void parseFilters(JSONObject filters, Page page) {
        if (filters == null) return;
        Iterator<String> categoryIds = filters.keys();
        while (categoryIds.hasNext()) {
            String categoryId = categoryIds.next();
            JSONArray definitions = filters.optJSONArray(categoryId);
            if (definitions == null) continue;
            ArrayList<CategoryFilter> parsed = new ArrayList<CategoryFilter>();
            for (int i = 0; i < definitions.length(); i++) {
                JSONObject definition = definitions.optJSONObject(i);
                if (definition == null) continue;
                CategoryFilter filter = new CategoryFilter();
                filter.key = definition.optString("key", "").trim();
                filter.name = definition.optString("name", filter.key).trim();
                JSONArray values = definition.optJSONArray("value");
                if (filter.key.length() == 0 || values == null) continue;
                for (int j = 0; j < values.length(); j++) {
                    JSONObject value = values.optJSONObject(j);
                    if (value == null) continue;
                    CategoryFilter.Option option = new CategoryFilter.Option();
                    option.name = value.optString("n", value.optString("name", "")).trim();
                    option.value = value.optString("v", value.optString("value", ""));
                    if (option.name.length() > 0) filter.options.add(option);
                }
                if (!filter.options.isEmpty()) parsed.add(filter);
            }
            if (!parsed.isEmpty()) page.filters.put(categoryId, parsed);
        }
    }

    private static void parsePagination(JSONObject object, Page page) {
        page.page = firstPositive(page.page, object, "page", "pageindex", "pageIndex", "current");
        page.pageCount = firstPositive(page.pageCount, object, "pagecount", "pageCount", "totalpage", "totalPage", "pages");
        page.pageSize = firstPositive(page.pageSize, object, "limit", "pagesize", "pageSize", "size");
        page.total = firstPositive(page.total, object, "total", "recordcount", "recordCount", "totalCount");
    }

    private static int firstPositive(int current, JSONObject object, String... names) {
        if (current > 0) return current;
        for (String name : names) {
            int value = object.optInt(name, 0);
            if (value > 0) return value;
        }
        return current;
    }

    public static MediaEntry parseDetail(String json, String siteKey, String siteName) throws Exception {
        if (json.trim().startsWith("<")) {
            Page page = parseXml(json, siteKey, siteName);
            if (page.items.isEmpty()) throw new IllegalStateException("详情为空");
            return page.items.get(0);
        }
        JSONObject root = new JSONObject(json);
        JSONArray list = findList(root);
        if (list == null || list.length() == 0) throw new IllegalStateException("详情为空");
        return parseItem(list.getJSONObject(0), siteKey, siteName);
    }

    private static JSONArray findList(JSONObject root) {
        JSONArray list = root.optJSONArray("list");
        if (list != null) return list;
        list = root.optJSONArray("data");
        if (list != null) return list;
        JSONObject data = root.optJSONObject("data");
        return data == null ? null : data.optJSONArray("list");
    }

    private static MediaEntry parseItem(JSONObject object, String siteKey, String siteName) {
        MediaEntry item = new MediaEntry();
        item.id = object.optString("vod_id", object.optString("id", ""));
        item.name = object.optString("vod_name", object.optString("name", "未命名"));
        item.pic = object.optString("vod_pic", object.optString("pic", ""));
        item.remarks = object.optString("vod_remarks", object.optString("remarks", ""));
        item.year = object.optString("vod_year", "");
        item.type = object.optString("vod_class", object.optString("type_name", ""));
        item.area = object.optString("vod_area", "");
        item.language = object.optString("vod_lang", object.optString("lang", ""));
        item.actor = object.optString("vod_actor", "");
        item.director = object.optString("vod_director", "");
        item.content = object.optString("vod_content", object.optString("vod_blurb", ""));
        item.playFrom = object.optString("vod_play_from", "");
        item.playUrl = object.optString("vod_play_url", "");
        item.siteKey = siteKey;
        item.siteName = siteName;
        return item;
    }

    public static List<PlayLine> parseLines(MediaEntry entry) {
        List<PlayLine> result = new ArrayList<PlayLine>();
        String[] names = entry.playFrom.split("\\$\\$\\$", -1);
        String[] lines = entry.playUrl.split("\\$\\$\\$", -1);
        for (int i = 0; i < lines.length; i++) {
            String name = i < names.length && names[i].length() > 0 ? names[i] : "线路 " + (i + 1);
            PlayLine line = new PlayLine(name);
            String[] episodes = lines[i].split("#");
            for (String value : episodes) {
                if (value.length() == 0) continue;
                int split = value.indexOf('$');
                String episodeName = split > 0 ? value.substring(0, split) : "播放";
                String episodeId = split > 0 ? value.substring(split + 1) : value;
                line.episodes.add(new Episode(episodeName, episodeId));
            }
            if (!line.episodes.isEmpty()) result.add(line);
        }
        return result;
    }

    public static PlayLine preferredLine(List<PlayLine> lines) {
        if (lines == null || lines.isEmpty()) return null;
        PlayLine best = lines.get(0);
        int bestScore = lineScore(best);
        for (int i = 1; i < lines.size(); i++) {
            PlayLine candidate = lines.get(i);
            int score = lineScore(candidate);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    private static int lineScore(PlayLine line) {
        if (line == null || line.episodes.isEmpty()) return Integer.MIN_VALUE;
        String name = line.name == null ? "" : line.name.toLowerCase(Locale.US);
        int score = 0;
        if (name.contains("m3u8") || name.contains("direct") || name.contains("直连") || name.contains("直链") || name.contains("极速")) score += 60;
        if (name.contains("解析") || name.contains("parse") || name.contains("vip")) score -= 20;
        String id = line.episodes.get(0).id == null ? "" : line.episodes.get(0).id.toLowerCase(Locale.US);
        if (id.startsWith("data:")) score += 120;
        else if (id.startsWith("http://") || id.startsWith("https://")) score += 10;
        if (id.contains(".m3u8") || id.contains(".mp4") || id.contains(".mpd")
                || id.contains("type=m3u8") || id.contains("format=m3u8")) score += 100;
        return score;
    }

    private static Page parseXml(String xml, String siteKey, String siteName) throws Exception {
        Page page = new Page();
        XmlPullParser parser = newXmlPullParser();
        parser.setInput(new StringReader(xml));
        MediaEntry current = null;
        String tag = "";
        String currentFlag = "";
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                tag = parser.getName();
                parsePagination(parser, page);
                if ("video".equals(tag)) {
                    current = new MediaEntry();
                    current.siteKey = siteKey;
                    current.siteName = siteName;
                } else if ("ty".equals(tag) && current == null) {
                    Category category = new Category();
                    category.id = parser.getAttributeValue(null, "id");
                    category.name = parser.nextText();
                    page.categories.add(category);
                    tag = "";
                } else if ("dd".equals(tag)) {
                    currentFlag = parser.getAttributeValue(null, "flag");
                }
            } else if ((event == XmlPullParser.TEXT || event == XmlPullParser.CDSECT || event == XmlPullParser.ENTITY_REF)
                    && current != null) {
                String value = parser.getText() == null ? "" : parser.getText().trim();
                if (value.length() > 0) {
                    if ("id".equals(tag)) current.id = value;
                    else if ("name".equals(tag)) current.name = value;
                    else if ("pic".equals(tag)) current.pic = value;
                    else if ("note".equals(tag)) current.remarks = value;
                    else if ("year".equals(tag)) current.year = value;
                    else if ("type".equals(tag)) current.type = value;
                    else if ("area".equals(tag)) current.area = value;
                    else if ("lang".equals(tag)) current.language = value;
                    else if ("actor".equals(tag)) current.actor = value;
                    else if ("director".equals(tag)) current.director = value;
                    else if ("des".equals(tag)) current.content = value;
                    else if ("dd".equals(tag)) {
                        if (current.playUrl.length() > 0) {
                            current.playUrl += "$$$";
                            current.playFrom += "$$$";
                        }
                        current.playUrl += value;
                        current.playFrom += currentFlag == null || currentFlag.length() == 0 ? "线路" : currentFlag;
                    }
                }
            } else if (event == XmlPullParser.END_TAG) {
                if ("video".equals(parser.getName()) && current != null) {
                    page.items.add(current);
                    current = null;
                }
                tag = "";
            }
            event = parser.next();
        }
        return page;
    }

    private static XmlPullParser newXmlPullParser() throws Exception {
        try {
            return android.util.Xml.newPullParser();
        } catch (RuntimeException ignored) {
            // JVM unit tests use the test-only kxml2 implementation instead of Android framework code.
            return XmlPullParserFactory.newInstance().newPullParser();
        }
    }

    private static void parsePagination(XmlPullParser parser, Page page) {
        page.page = firstPositive(page.page, parser, "page", "pageindex", "pageIndex", "current");
        page.pageCount = firstPositive(page.pageCount, parser, "pagecount", "pageCount", "totalpage", "totalPage", "pages");
        page.pageSize = firstPositive(page.pageSize, parser, "limit", "pagesize", "pageSize", "size");
        page.total = firstPositive(page.total, parser, "total", "recordcount", "recordCount", "totalCount");
    }

    private static int firstPositive(int current, XmlPullParser parser, String... names) {
        if (current > 0) return current;
        for (String name : names) {
            String raw = parser.getAttributeValue(null, name);
            if (raw == null || raw.length() == 0) continue;
            try {
                int value = Integer.parseInt(raw);
                if (value > 0) return value;
            } catch (NumberFormatException ignored) { }
        }
        return current;
    }
}
