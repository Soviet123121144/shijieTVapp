package com.shijie.tv.net;

import org.junit.Test;

import java.net.URL;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HttpClientUrlTest {
    @Test
    public void convertsUnicodeHostToAsciiWithoutLosingPath() throws Exception {
        URL url = HttpClient.networkUrl("http://\u996d\u592a\u786c.net/tv/\u63a5\u53e3?x=1");

        assertTrue(url.getHost().startsWith("xn--"));
        assertEquals("/tv/%E6%8E%A5%E5%8F%A3", url.getPath());
        assertEquals("x=1", url.getQuery());
    }

    @Test
    public void encodesUnicodeGithubRawFileNames() throws Exception {
        URL url = HttpClient.networkUrl(
                "https://raw.githubusercontent.com/fish2018/lib/main/txt/"
                        + "\u5929\u7f8e\u4f20\u5a92816.txt");

        assertTrue(url.toString().contains("%E5%A4%A9%E7%BE%8E%E4%BC%A0%E5%AA%92816.txt"));
    }
}
