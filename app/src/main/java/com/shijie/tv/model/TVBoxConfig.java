package com.shijie.tv.model;

import java.util.ArrayList;
import java.util.List;

public class TVBoxConfig {
    public String sourceId = "";
    public String sourceName = "";
    public String sourceUrl = "";
    public String suggestedName = "";
    public long sourceRevision;
    public String spider = "";
    public final List<TVBoxSite> sites = new ArrayList<TVBoxSite>();
    public final List<String> lives = new ArrayList<String>();
    public final List<String> parses = new ArrayList<String>();
    public final List<String> flags = new ArrayList<String>();
    public int ijkCount;

    public TVBoxSite findSite(String key) {
        for (TVBoxSite site : sites) if (site.key.equals(key)) return site;
        return null;
    }
}
