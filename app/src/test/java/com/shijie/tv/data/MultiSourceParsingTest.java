package com.shijie.tv.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** 多仓解析：导航页（HTML）、storeHouse、纯文本三种形态。 */
public class MultiSourceParsingTest {

    private static final String NAV_PAGE =
            "<!DOCTYPE html><html><body>\n"
            + " <ul>\n"
            + "  <li>频道 <a href=\"https://t.me/clun_tz\" target=\"_blank\">频道</a> / TVBox 接口 GitHub "
            + "<a href=\"https://github.com/cluntop/tvbox\" target=\"_blank\">链接</a> </li>\n"
            + "  <li>自用 <a href=\"https://clun.top/box.json\" target=\"_blank\">https://clun.top/box.json</a></li>\n"
            + "  <li>张佬 <a href=\"https://clun.top/aa.json\" target=\"_blank\">https://clun.top/aa.json</a></li>\n"
            + "  <li>PG <a href=\"https://clun.top/jsm.json\" target=\"_blank\">PG 线路</a></li>\n"
            + "  <li>样式 <a href=\"./js/index.css\">css</a> 图标 <a href=\"./img/logo.png\">png</a></li>\n"
            + " </ul></body></html>";

    @Test
    public void parsesNavigationPageLinks() {
        List<SourceRepository.MultiSourceEntry> entries =
                SourceRepository.parseHtmlMultiSource("https://clun.top/", NAV_PAGE);
        assertEquals(3, entries.size());
        assertEquals("https://clun.top/box.json", entries.get(0).url);
        assertEquals("https://clun.top/aa.json", entries.get(1).url);
        // 锚文本是 URL 时退回按地址推断的短名字，而不是把整条 URL 当名字
        assertTrue(!entries.get(2).name.contains("http"));
    }

    @Test
    public void resolvesRelativeLinks() {
        String page = "<html><body><a href=\"/tv/a.json\">甲仓</a><a href=\"tv/b.json\">乙仓</a></body></html>";
        List<SourceRepository.MultiSourceEntry> entries =
                SourceRepository.parseHtmlMultiSource("https://example.com/nav/index.html", page);
        assertEquals(2, entries.size());
        assertEquals("https://example.com/tv/a.json", entries.get(0).url);
        assertEquals("https://example.com/nav/tv/b.json", entries.get(1).url);
        assertEquals("甲仓", entries.get(0).name);
    }

    @Test
    public void ignoresNonConfigPages() {
        String page = "<html><body><a href=\"/about\">关于</a><a href=\"/style.css\">样式</a></body></html>";
        assertTrue(SourceRepository.parseHtmlMultiSource("https://example.com/", page).isEmpty());
        // 普通 JSON 配置不应被当成多仓
        assertTrue(SourceRepository.parseHtmlMultiSource("https://example.com/a.json", "{\"sites\":[]}").isEmpty());
    }

    @Test
    public void parsesStoreHouse() {
        String json = "{\"storeHouse\":[{\"sourceName\":\"甲仓\",\"sourceUrl\":\"https://a.com/a.json\"},"
                + "{\"sourceName\":\"乙仓\",\"sourceUrl\":\"./b.json\"}]}";
        List<SourceRepository.MultiSourceEntry> entries =
                SourceRepository.parseMultiSourceContent("https://a.com/tv/index.json", json);
        assertEquals(2, entries.size());
        assertEquals("https://a.com/a.json", entries.get(0).url);
        assertEquals("https://a.com/tv/b.json", entries.get(1).url);
    }

    @Test
    public void parsesPlainTextList() {
        String text = "# 备注\n甲仓 https://a.com/a.json\n乙仓 https://b.com/b.json\n";
        List<SourceRepository.MultiSourceEntry> entries =
                SourceRepository.parseMultiSourceContent("https://a.com/list.txt", text);
        assertEquals(2, entries.size());
        assertEquals("甲仓", entries.get(0).name);
        assertEquals("https://b.com/b.json", entries.get(1).url);
    }
}