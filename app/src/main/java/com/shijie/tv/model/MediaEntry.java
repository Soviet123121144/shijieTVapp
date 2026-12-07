package com.shijie.tv.model;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

public class MediaEntry implements Serializable {
    private static final long serialVersionUID = 1L;

    public String id = "";
    public String name = "";
    public String pic = "";
    public String remarks = "";
    public String year = "";
    public String type = "";
    public String area = "";
    public String language = "";
    public String actor = "";
    public String director = "";
    public String content = "";
    public String sourceId = "";
    public String sourceName = "";
    public String siteKey = "";
    public String siteName = "";
    public String playFrom = "";
    public String playUrl = "";
    public final Map<String, String> headers = new HashMap<String, String>();
    public boolean legacySource;

    public String subtitle() {
        StringBuilder value = new StringBuilder();
        if (!type.isEmpty()) value.append(type);
        if (!year.isEmpty()) {
            if (value.length() > 0) value.append(" · ");
            value.append(year);
        }
        return value.toString();
    }

    public void normalize() {
        id = safe(id);
        name = safe(name);
        pic = safe(pic);
        remarks = safe(remarks);
        year = safe(year);
        type = safe(type);
        area = safe(area);
        language = safe(language);
        actor = safe(actor);
        director = safe(director);
        content = safe(content);
        sourceId = safe(sourceId);
        sourceName = safe(sourceName);
        siteKey = safe(siteKey);
        siteName = safe(siteName);
        playFrom = safe(playFrom);
        playUrl = safe(playUrl);
    }

    public String sourceLabel() {
        if (sourceName.length() == 0) return siteName;
        if (siteName.length() == 0 || sourceName.equals(siteName)) return sourceName;
        return sourceName + " · " + siteName;
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
