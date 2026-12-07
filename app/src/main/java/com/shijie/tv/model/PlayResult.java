package com.shijie.tv.model;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

public class PlayResult implements Serializable {
    private static final long serialVersionUID = 1L;
    public String url = "";
    public int parse = 0;
    public final Map<String, String> headers = new HashMap<String, String>();
}

