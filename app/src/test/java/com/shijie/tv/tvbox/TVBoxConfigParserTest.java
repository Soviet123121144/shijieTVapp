package com.shijie.tv.tvbox;

import com.shijie.tv.model.TVBoxConfig;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TVBoxConfigParserTest {
    @Test
    public void parsesStandardTvBoxFieldsAndRelativeSpider() throws Exception {
        String json = "{\"spider\":\"./jar/spider.jar;md5;abc\",\"sites\":[{\"key\":\"demo\",\"name\":\"演示\",\"type\":3,\"api\":\"csp_Demo\",\"ext\":\"./ext.json\"}],\"lives\":[{\"name\":\"直播\"}],\"parses\":[{\"name\":\"解析\",\"url\":\"https://parse/?url=\"}],\"flags\":[\"qq\"],\"ijk\":[{}]}";
        TVBoxConfig config = TVBoxConfigParser.parse("https://example.com/config/config.json", json);
        assertEquals("https://example.com/config/jar/spider.jar", config.spider);
        assertEquals(1, config.sites.size());
        assertEquals("csp_Demo", config.sites.get(0).api);
        assertEquals(1, config.lives.size());
        assertEquals(1, config.parses.size());
        assertEquals(1, config.flags.size());
        assertEquals(1, config.ijkCount);
    }

    @Test
    public void resolvesRelativeCmsApi() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse("http://192.168.1.8/tvbox/config.json", "{\"sites\":[{\"key\":\"cms\",\"api\":\"./api.php\"}]}");
        assertTrue(config.sites.get(0).api.endsWith("/tvbox/api.php"));
    }

    @Test
    public void keepsChineseSourceAndRelativeResourcePaths() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse(
                "http://饭太硬.net/配置/入口",
                "{\"name\":\"家庭配置\",\"spider\":\"./扩展.jar\",\"sites\":[{\"key\":\"cms\",\"api\":\"./接口\"}]}");

        assertEquals("家庭配置", config.suggestedName);
        assertTrue(config.spider.endsWith("/配置/扩展.jar"));
        assertTrue(config.sites.get(0).api.endsWith("/配置/接口"));
    }

    @Test
    public void acceptsBomAndAnEndpointWithoutJsonSuffix() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse(
                "https://example.com/config/sync.php?token=abc",
                "\ufeff  {\"spider\":\"./spider.jar\",\"sites\":[{\"key\":\"cms\",\"api\":\"./api\"}]}  ");
        assertEquals("https://example.com/config/spider.jar", config.spider);
        assertEquals("https://example.com/config/api", config.sites.get(0).api);
    }

    @Test
    public void acceptsRelaxedAndBase64ConfigBodies() throws Exception {
        TVBoxConfig relaxed = TVBoxConfigParser.parse(
                "https://example.com/config",
                "{// config\n\"sites\":[{\"key\":\"cms\",\"api\":\"./api\",},],}");
        TVBoxConfig base64 = TVBoxConfigParser.parse(
                "https://example.com/config",
                "eyJzaXRlcyI6W3sia2V5IjoiZGVtbyIsImFwaSI6Imh0dHBzOi8vZXhhbXBsZS5jb20vYXBpIn1dfQ==");

        assertEquals("https://example.com/api", relaxed.sites.get(0).api);
        assertEquals("demo", base64.sites.get(0).key);
    }

    @Test
    public void extractsAndCleansRootSuggestedNameByPriority() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse(
                "https://example.com/config.json",
                "{\"name\":\"  世界\\n  电视 \\u200B 配置  \",\"title\":\"备用名称\",\"sites\":[]}");

        assertEquals("世界 电视 配置", config.suggestedName);
    }

    @Test
    public void usesTitleThenConfigNameWhenEarlierNamesAreBlank() throws Exception {
        TVBoxConfig titleConfig = TVBoxConfigParser.parse(
                "https://example.com/a",
                "{\"name\":\" \",\"title\":\"家庭电视\",\"configName\":\"备用\"}");
        TVBoxConfig configNameConfig = TVBoxConfigParser.parse(
                "https://example.com/b",
                "{\"name\":null,\"title\":{},\"configName\":\"客厅配置\"}");

        assertEquals("家庭电视", titleConfig.suggestedName);
        assertEquals("客厅配置", configNameConfig.suggestedName);
    }

    @Test
    public void fallsBackToFirstSiteNameBeforeUsingTheEndpointAddress() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse(
                "https://api.example.com/config",
                "{\"sites\":[{\"name\":\"家庭影视\",\"api\":\"https://api.example.com/vod\"}]}");

        assertEquals("家庭影视", config.suggestedName);
    }

    @Test
    public void fallsBackToFinalUrlHostPortAndLastPathWithoutQuery() throws Exception {
        TVBoxConfig config = TVBoxConfigParser.parse(
                "https://EXAMPLE.com:8443/config/profiles/living-room.conf?token=secret#ignored",
                "{\"sites\":[]}");

        assertEquals("example.com:8443/living-room.conf", config.suggestedName);
    }

    @Test
    public void usesStableDefaultWhenUrlHasNoUsableHostOrPath() {
        assertEquals("TVBox 配置", TVBoxConfigParser.suggestName("?token=secret"));
        assertEquals("TVBox 配置", TVBoxConfigParser.suggestName(null));
    }
}
