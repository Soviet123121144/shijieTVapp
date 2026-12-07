package com.github.catvod.crawler;

import okhttp3.OkHttpClient;

import com.shijie.tv.net.HttpClient;

public abstract class Spider extends com.github.catvod.spider.Spider {
    public String action(String action) throws Exception { return ""; }
    public String liveContent(String url) throws Exception { return ""; }
    public static OkHttpClient client() { return HttpClient.okHttpClient(); }
    public static okhttp3.Dns safeDns() { return HttpClient.requestDns(); }
}
