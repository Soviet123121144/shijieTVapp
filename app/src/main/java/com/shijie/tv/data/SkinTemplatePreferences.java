package com.shijie.tv.data;

import android.content.Context;

public final class SkinTemplatePreferences {
    public static final String CINEMA = "cinema";
    public static final String EDITORIAL = "editorial";
    public static final String LIVE = "live";

    private static final String PREFS = "appearance";
    private static final String KEY_TEMPLATE = "skin_template";

    private SkinTemplatePreferences() {
    }

    public static String get(Context context) {
        return normalize(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_TEMPLATE, CINEMA));
    }

    public static void set(Context context, String template) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TEMPLATE, normalize(template))
                .commit();
    }

    public static String normalize(String template) {
        if (EDITORIAL.equals(template) || LIVE.equals(template)) return template;
        return CINEMA;
    }

    public static String label(String template) {
        if (EDITORIAL.equals(normalize(template))) return "编辑海报墙";
        if (LIVE.equals(normalize(template))) return "直播控制台";
        return "影院沉浸";
    }

    public static String description(String template) {
        if (EDITORIAL.equals(normalize(template))) return "片单优先 · 留白排版 · 温暖纸张色";
        if (LIVE.equals(normalize(template))) return "频道优先 · 信息密度 · 荧光控制色";
        return "点播优先 · 深色影院 · 高对比焦点";
    }
}
