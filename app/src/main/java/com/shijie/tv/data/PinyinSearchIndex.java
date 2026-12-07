package com.shijie.tv.data;

import android.content.Context;

import com.shijie.tv.model.MediaEntry;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

public final class PinyinSearchIndex {
    private static final String PREFS = "search_suggestions";
    private static final String KEY_NAMES = "names";
    private static final int MAX_NAMES = 160;
    private static final String[] COMMON_TERMS = {
            "电影", "电视剧", "连续剧", "短剧", "动漫", "动画片", "综艺", "纪录片",
            "喜剧", "动作", "爱情", "科幻", "恐怖", "悬疑", "剧情", "战争", "犯罪",
            "国产", "大陆", "香港", "台湾", "日本", "韩国", "欧美", "美国", "英国",
            "国语", "粤语", "英语", "日语", "韩语", "最新", "热门", "经典", "高清"
    };
    private static final int[] INITIAL_BOUNDARIES = {
            1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787, 3106, 3212,
            3472, 3635, 3722, 3730, 3858, 4027, 4086, 4390, 4558, 4684, 4925, 5249
    };
    private static final char[] INITIALS = {
            'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'J', 'K', 'L', 'M',
            'N', 'O', 'P', 'Q', 'R', 'S', 'T', 'W', 'X', 'Y', 'Z'
    };

    private PinyinSearchIndex() {}

    public static void add(Context context, List<MediaEntry> items) {
        if (context == null || items == null || items.isEmpty()) return;
        LinkedHashSet<String> names = new LinkedHashSet<String>();
        for (MediaEntry item : items) {
            if (item != null && item.name != null && item.name.trim().length() > 0) names.add(item.name.trim());
        }
        names.addAll(read(context));
        JSONArray array = new JSONArray();
        int count = 0;
        for (String name : names) {
            array.put(name);
            if (++count >= MAX_NAMES) break;
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_NAMES, array.toString()).apply();
    }

    public static List<String> suggestions(Context context, String query, int limit) {
        ArrayList<String> result = new ArrayList<String>();
        String needle = compositionLetters(query);
        if (context == null || needle.length() == 0 || limit <= 0) return result;
        LinkedHashSet<String> exact = new LinkedHashSet<String>();
        LinkedHashSet<String> fallback = new LinkedHashSet<String>();
        for (String term : COMMON_TERMS) addWordMatches(exact, term, needle, limit * 3);
        for (String name : read(context)) {
            String term = chineseSearchTerm(name);
            if (term.length() == 0) continue;
            for (String segment : chineseSegments(term)) {
                addWordMatches(exact, segment, needle, limit * 3);
                if (exact.size() >= limit * 3) break;
            }
            if (chineseInitials(term).startsWith(needle)) fallback.add(shorten(term, 12));
        }
        append(result, exact, limit);
        append(result, fallback, limit);
        return result;
    }

    private static void addWordMatches(LinkedHashSet<String> result, String segment,
                                       String needle, int maxMatches) {
        if (segment == null || segment.length() == 0 || result.size() >= maxMatches) return;
        int minimumLength = Math.max(1, needle.length());
        for (int start = 0; start < segment.length() && result.size() < maxMatches; start++) {
            String suffix = segment.substring(start);
            if (!chineseInitials(suffix).startsWith(needle)) continue;
            int maximumLength = Math.min(segment.length() - start, minimumLength + 3);
            for (int length = minimumLength; length <= maximumLength; length++) {
                result.add(segment.substring(start, start + length));
                if (result.size() >= maxMatches) return;
            }
        }
    }

    private static List<String> chineseSegments(String value) {
        ArrayList<String> result = new ArrayList<String>();
        StringBuilder current = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (isChinese(codePoint)) {
                current.appendCodePoint(codePoint);
            } else if (current.length() > 0) {
                result.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) result.add(current.toString());
        return result;
    }

    private static String shorten(String value, int maxCharacters) {
        return value.length() <= maxCharacters ? value : value.substring(0, maxCharacters);
    }

    private static void append(List<String> result, LinkedHashSet<String> values, int limit) {
        for (String value : values) {
            if (result.size() >= limit) return;
            if (!result.contains(value)) result.add(value);
        }
    }

    static String initials(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint < 128 && Character.isLetterOrDigit(codePoint)) {
                result.append(Character.toUpperCase((char) codePoint));
            } else if (codePoint <= Character.MAX_VALUE) {
                char initial = chineseInitial((char) codePoint);
                if (initial != 0) result.append(initial);
            }
        }
        return result.toString();
    }

    static String chineseInitials(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint <= Character.MAX_VALUE && isChinese(codePoint)) {
                char initial = chineseInitial((char) codePoint);
                if (initial != 0) result.append(initial);
            }
        }
        return result.toString();
    }

    static String chineseSearchTerm(String value) {
        if (value == null) return "";
        int firstChinese = -1;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            if (isChinese(codePoint)) {
                firstChinese = offset;
                break;
            }
            offset += Character.charCount(codePoint);
        }
        return firstChinese < 0 ? "" : value.substring(firstChinese).trim();
    }

    static String compositionLetters(String value) {
        if (value == null) return "";
        int start = value.length();
        while (start > 0) {
            char character = value.charAt(start - 1);
            if (!(character >= 'A' && character <= 'Z'
                    || character >= 'a' && character <= 'z'
                    || character >= '0' && character <= '9')) break;
            start--;
        }
        return lettersOnly(value.substring(start));
    }

    private static boolean isChinese(int codePoint) {
        return codePoint >= 0x3400 && codePoint <= 0x4DBF
                || codePoint >= 0x4E00 && codePoint <= 0x9FFF;
    }

    private static char chineseInitial(char value) {
        try {
            byte[] bytes = String.valueOf(value).getBytes("GB2312");
            if (bytes.length < 2) return 0;
            int sector = (bytes[0] & 0xFF) - 160;
            int position = (bytes[1] & 0xFF) - 160;
            int code = sector * 100 + position;
            for (int i = INITIAL_BOUNDARIES.length - 1; i >= 0; i--) {
                if (code >= INITIAL_BOUNDARIES[i]) return INITIALS[i];
            }
        } catch (Exception ignored) { }
        return 0;
    }

    private static String lettersOnly(String value) {
        if (value == null) return "";
        String upper = value.toUpperCase(Locale.US);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < upper.length(); i++) {
            char character = upper.charAt(i);
            if (character >= 'A' && character <= 'Z' || character >= '0' && character <= '9') {
                result.append(character);
            }
        }
        return result.toString();
    }

    private static List<String> read(Context context) {
        ArrayList<String> result = new ArrayList<String>();
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NAMES, "[]");
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "").trim();
                if (value.length() > 0 && !result.contains(value)) result.add(value);
            }
        } catch (Exception ignored) { }
        return result;
    }
}
