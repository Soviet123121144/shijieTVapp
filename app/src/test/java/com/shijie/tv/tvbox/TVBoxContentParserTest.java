package com.shijie.tv.tvbox;

import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayLine;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class TVBoxContentParserTest {

    @Test
    public void prefersDirectMediaLineOverAnEarlierParserPage() {
        MediaEntry entry = new MediaEntry();
        entry.playFrom = "liangzi$$$lzm3u8";
        entry.playUrl = "国语中字$https://example.com/play?id=1$$$国语中字$https://cdn.example.com/video.m3u8";

        PlayLine preferred = TVBoxContentParser.preferredLine(TVBoxContentParser.parseLines(entry));

        assertEquals("lzm3u8", preferred.name);
    }
    @Test
    public void parsesJsonDetailAndEpisodes() throws Exception {
        String json = "{\"list\":[{\"vod_id\":\"1\",\"vod_name\":\"夜色回声\",\"vod_play_from\":\"线路1$$$线路2\",\"vod_play_url\":\"第1集$https://a/1.m3u8#第2集$https://a/2.m3u8$$$正片$https://b/movie.mp4\"}]}";
        MediaEntry entry = TVBoxContentParser.parseDetail(json, "demo", "演示");
        List<PlayLine> lines = TVBoxContentParser.parseLines(entry);
        assertEquals("夜色回声", entry.name);
        assertEquals(2, lines.size());
        assertEquals(2, lines.get(0).episodes.size());
        assertEquals("https://a/1.m3u8", lines.get(0).episodes.get(0).id);
    }

    @Test
    public void parsesLegacyXmlCms() throws Exception {
        String xml = "<rss><class><ty id=\"1\">电影</ty></class><list><video><id>7</id><name>测试影片</name><pic>http://img/p.jpg</pic><note>HD</note><dl><dd flag=\"线路A\">正片$http://media/a.mp4</dd></dl></video></list></rss>";
        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(xml, "xml", "XML源");
        assertEquals(1, page.categories.size());
        assertEquals(1, page.items.size());
        assertEquals("测试影片", page.items.get(0).name);
        assertEquals("线路A", TVBoxContentParser.parseLines(page.items.get(0)).get(0).name);
    }

    @Test
    public void parsesCdataPlayListFromXmlCms() throws Exception {
        String xml = "<rss><list><video><id>8</id><name><![CDATA[测试]]></name><dl><dd flag=\"线路B\"><![CDATA[第1集$https://media.example/1.m3u8]]></dd></dl></video></list></rss>";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(xml, "xml", "XML源");

        assertEquals(1, page.items.size());
        assertEquals("https://media.example/1.m3u8", TVBoxContentParser.parseLines(page.items.get(0)).get(0).episodes.get(0).id);
    }

    @Test
    public void parsesSearchResultsFromDataArray() throws Exception {
        String json = "{\"data\":[{\"vod_id\":\"9\",\"vod_name\":\"数据结果\"}]}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "data", "数据源");

        assertEquals(1, page.items.size());
        assertEquals("数据结果", page.items.get(0).name);
    }

    @Test
    public void parsesLanguageMetadataForGeneratedFilters() throws Exception {
        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(
                "{\"list\":[{\"vod_id\":\"9\",\"vod_name\":\"Movie\",\"vod_lang\":\"English\"}]}",
                "data", "Demo");

        assertEquals("English", page.items.get(0).language);
    }

    @Test
    public void parsesCategoryFiltersFromHomeConfiguration() throws Exception {
        String json = "{\"class\":[{\"type_id\":\"1\",\"type_name\":\"Movies\"}],"
                + "\"filters\":{\"1\":[{\"key\":\"area\",\"name\":\"Area\",\"value\":["
                + "{\"n\":\"All\",\"v\":\"\"},{\"n\":\"US\",\"v\":\"US\"}]}]}}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "demo", "Demo");

        assertEquals(1, page.filters.get("1").size());
        assertEquals("area", page.filters.get("1").get(0).key);
        assertEquals("US", page.filters.get("1").get(0).options.get(1).value);
    }

    @Test
    public void derivesMissingCategoriesFromVodTypeMetadata() throws Exception {
        String json = "{\"list\":["
                + "{\"vod_id\":\"1\",\"vod_name\":\"A\",\"type_id\":35,\"type_name\":\"激情中字\"},"
                + "{\"vod_id\":\"2\",\"vod_name\":\"B\",\"type_id\":32,\"type_name\":\"剧情故事\"},"
                + "{\"vod_id\":\"3\",\"vod_name\":\"C\",\"type_id\":35,\"type_name\":\"激情中字\"}]}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "demo", "Demo");

        assertEquals(2, page.categories.size());
        assertEquals("35", page.categories.get(0).id);
        assertEquals("激情中字", page.categories.get(0).name);
        assertEquals("32", page.categories.get(1).id);
    }

    @Test
    public void parsesClassesNestedInsideDataObject() throws Exception {
        String json = "{\"data\":{\"class\":[{\"type_id\":\"7\",\"type_name\":\"纪录片\"}],\"list\":[]}}";

        TVBoxContentParser.Page page = TVBoxContentParser.parsePage(json, "demo", "Demo");

        assertEquals(1, page.categories.size());
        assertEquals("纪录片", page.categories.get(0).name);
    }
}
