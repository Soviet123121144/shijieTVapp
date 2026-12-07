package com.shijie.tv.model;

import java.io.Serializable;

public class Episode implements Serializable {
    private static final long serialVersionUID = 1L;
    public final String name;
    public final String id;

    public Episode(String name, String id) {
        this.name = name;
        this.id = id;
    }
}

