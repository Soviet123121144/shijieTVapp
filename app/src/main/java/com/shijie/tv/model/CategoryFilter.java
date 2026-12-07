package com.shijie.tv.model;

import java.util.ArrayList;
import java.util.List;

public class CategoryFilter {
    public String key = "";
    public String name = "";
    public final List<Option> options = new ArrayList<Option>();

    public static class Option {
        public String name = "";
        public String value = "";
    }
}
