package com.shijie.tv.model;

import org.json.JSONObject;

public class TVBoxSite {
    public String key = "";
    public String name = "";
    public int type = 0;
    public String api = "";
    public boolean searchable = true;
    public boolean quickSearch = false;
    public boolean filterable = false;
    public Object ext;

    public String extString() {
        if (ext == null || ext == JSONObject.NULL) return "";
        return String.valueOf(ext);
    }
}

