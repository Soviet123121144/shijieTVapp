package com.shijie.tv.model;

import java.util.LinkedHashMap;
import java.util.Map;

public class LiveChannel {
    public String name = "";
    public String url = "";
    public String group = "";
    public String logo = "";
    public final Map<String, String> headers = new LinkedHashMap<String, String>();
}
