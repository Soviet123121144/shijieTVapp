package com.shijie.tv.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class PlayLine implements Serializable {
    private static final long serialVersionUID = 1L;
    public String name;
    public final List<Episode> episodes = new ArrayList<Episode>();

    public PlayLine(String name) {
        this.name = name;
    }
}

