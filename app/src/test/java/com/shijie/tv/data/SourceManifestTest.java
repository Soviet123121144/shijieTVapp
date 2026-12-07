package com.shijie.tv.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SourceManifestTest {
    private static final String BASE = "https://example.com/tv/sources.json";

    @Test
    public void parsesSourcesArray() throws Exception {
        String json = "{"
                + "\"version\": 7,"
                + "\"updatedAt\": 1796054400000,"
                + "\"sources\": ["
                + "  {\"name\": \"A\", \"url\": \"https://a.example.com/config.json\", \"minApi\": 16},"
                + "  {\"name\": \"B\", \"url\": \"./b.json\"}"
                + "]"
                + "}";

        SourceManifest.Model model = SourceManifest.parse(json, BASE, 16);

        assertEquals(7, model.version);
        assertEquals(1796054400000L, model.updatedAt);
        assertEquals(2, model.entries.size());
        assertEquals("A", model.entries.get(0).name);
        assertEquals("https://a.example.com/config.json", model.entries.get(0).url);
        assertEquals("https://example.com/tv/b.json", model.entries.get(1).url);
    }

    @Test
    public void filtersEntriesNewerThanDeviceApi() throws Exception {
        String json = "{\"sources\": ["
                + "{\"name\": \"旧\", \"url\": \"https://old.example.com/c.json\", \"minApi\": 16},"
                + "{\"name\": \"新\", \"url\": \"https://new.example.com/c.json\", \"minApi\": 26}"
                + "]}";

        SourceManifest.Model model = SourceManifest.parse(json, BASE, 16);

        assertEquals(1, model.entries.size());
        assertEquals("旧", model.entries.get(0).name);
    }

    @Test
    public void deduplicatesAndSkipsInvalidUrls() throws Exception {
        String json = "{\"sources\": ["
                + "{\"name\": \"A\", \"url\": \"https://same.example.com/c.json\"},"
                + "{\"name\": \"A2\", \"url\": \"https://same.example.com/c.json\"},"
                + "{\"name\": \"坏\", \"url\": \"ftp://bad.example.com/c.json\"},"
                + "{\"name\": \"空\", \"url\": \"\"}"
                + "]}";

        SourceManifest.Model model = SourceManifest.parse(json, BASE, 16);

        assertEquals(1, model.entries.size());
        assertEquals("A", model.entries.get(0).name);
    }

    @Test
    public void acceptsLegacyUrlsArray() throws Exception {
        String json = "{\"urls\": [{\"name\": \"旧格式\", \"url\": \"https://legacy.example.com/c.json\"}]}";

        SourceManifest.Model model = SourceManifest.parse(json, BASE, 16);

        assertEquals(1, model.entries.size());
        assertEquals("https://legacy.example.com/c.json", model.entries.get(0).url);
    }

    @Test
    public void nameFallsBackToHostWhenMissing() throws Exception {
        String json = "{\"sources\": [{\"url\": \"https://named.example.com/path/config.txt\"}]}";

        SourceManifest.Model model = SourceManifest.parse(json, BASE, 16);

        assertEquals("named.example.com/config.txt", model.entries.get(0).name);
    }

    @Test
    public void emptySourcesProducesEmptyModel() throws Exception {
        SourceManifest.Model model = SourceManifest.parse("{\"sources\": []}", BASE, 16);

        assertTrue(model.isEmpty());
    }

    @Test
    public void healthScoreRewardsItemsAndLatency() {
        assertEquals(96, SourceHealthProbe.score(120, 800));
        assertEquals(62, SourceHealthProbe.score(1, 900));
        assertEquals(72 - 8, SourceHealthProbe.score(6, 5000));
        assertEquals(82 - 15, SourceHealthProbe.score(20, 9000));
        assertEquals(25, SourceHealthProbe.score(0, 100));
    }

    @Test
    public void unhealthySourcesAreNotCandidates() {
        com.shijie.tv.model.SourceRecord record = new com.shijie.tv.model.SourceRecord();
        record.rawConfig = "{}";
        record.healthScore = 39;
        assertFalse(SourceRepository.isHealthyCandidate(record));

        record.healthScore = 40;
        assertTrue(SourceRepository.isHealthyCandidate(record));

        record.rawConfig = "";
        assertFalse(SourceRepository.isHealthyCandidate(record));
    }
}