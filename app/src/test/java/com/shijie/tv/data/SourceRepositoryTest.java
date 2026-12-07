package com.shijie.tv.data;

import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.model.TVBoxConfig;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SourceRepositoryTest {
    @Test
    public void successfulFetchAppliesParsedSuggestedName() {
        SourceRecord record = new SourceRecord();
        record.name = "手工名称";
        TVBoxConfig config = new TVBoxConfig();
        config.suggestedName = "接口同步名称";

        SourceRepository.applyFetchedName(record, "https://example.com/config.json", config);

        assertEquals("接口同步名称", record.name);
    }

    @Test
    public void successfulFetchFallsBackToResolvedUrlName() {
        SourceRecord record = new SourceRecord();
        TVBoxConfig config = new TVBoxConfig();

        SourceRepository.applyFetchedName(record, "https://example.com/path/config.txt?token=secret", config);

        assertEquals("example.com/config.txt", record.name);
    }

    @Test
    public void parsedConfigIsSyncedUntilContentSucceeds() {
        TVBoxConfig config = new TVBoxConfig();
        config.sites.add(new com.shijie.tv.model.TVBoxSite());

        assertEquals("已同步", SourceRepository.fetchedState(config));
    }

    @Test
    public void liveOnlyConfigDoesNotClaimVodAvailability() {
        TVBoxConfig config = new TVBoxConfig();
        config.lives.add("{}");

        assertEquals("仅直播", SourceRepository.fetchedState(config));
    }

    @Test
    public void defaultSourcesAreMergedOnceWithoutReplacingTheActiveSource() {
        List<SourceRecord> records = new ArrayList<SourceRecord>();
        SourceRecord custom = new SourceRecord();
        custom.url = "https://example.com/custom.json";
        custom.active = true;
        records.add(custom);

        assertTrue(SourceRepository.mergeDefaultSources(records));
        assertEquals(7, records.size());
        assertTrue(custom.active);
        assertFalse(records.get(1).active);
        assertEquals("VBox 自用", records.get(1).name);
        assertFalse(SourceRepository.mergeDefaultSources(records));
        assertEquals(7, records.size());
    }

    @Test
    public void presetNameSurvivesAConfigWithoutRootName() {
        SourceRecord record = new SourceRecord();
        record.presetName = "TVBox OK";
        record.name = "old";
        TVBoxConfig config = new TVBoxConfig();
        config.suggestedName = "clun.top/ok.json";

        SourceRepository.applyFetchedName(record, "https://clun.top/ok.json", config);

        assertEquals("TVBox OK", record.name);
    }

    @Test
    public void retiredPresetIsRemovedButTheSameUserAddedUrlIsKept() {
        List<SourceRecord> records = new ArrayList<SourceRecord>();
        SourceRecord retiredPreset = new SourceRecord();
        retiredPreset.url = "https://clun.top/ok.json";
        retiredPreset.presetName = "TVBox OK";
        SourceRecord userRecord = new SourceRecord();
        userRecord.url = "https://clun.top/ok.json";
        records.add(retiredPreset);
        records.add(userRecord);

        assertTrue(SourceRepository.removeRetiredDefaultSources(records));
        assertEquals(1, records.size());
        assertEquals(userRecord, records.get(0));
    }

    @Test
    public void splitsMultiSourceInputByLineAndKeepsChineseUrls() {
        assertEquals(Arrays.asList(
                        "https://example.com/config",
                        "http://饭太硬.net/配置/入口"),
                SourceRepository.splitConfigAddresses("\nhttps://example.com/config\nhttp://饭太硬.net/配置/入口\nhttps://example.com/config\n"));
    }

    @Test
    public void parsesTvBoxMultiRepositoryEntriesAndRelativeUrls() throws Exception {
        List<SourceRepository.MultiSourceEntry> entries = SourceRepository.parseMultiSourceLinks(
                "https://example.com/repositories/tvboxmuti.json",
                "{\"urls\":[{\"url\":\"./one.json\",\"name\":\"one\"},{\"url\":\"https://example.com/two\",\"name\":\"two\"},{\"url\":\"./one.json\"}]}");

        assertEquals(2, entries.size());
        assertEquals("one", entries.get(0).name);
        assertEquals("https://example.com/repositories/one.json", entries.get(0).url);
        assertEquals("two", entries.get(1).name);
    }

    @Test
    public void deduplicatesSameSourceAndKeepsTheNewestRecord() {
        List<SourceRecord> records = new ArrayList<SourceRecord>();
        SourceRecord oldRecord = new SourceRecord();
        oldRecord.url = "https://example.com/source.json";
        oldRecord.rawConfig = "old";
        oldRecord.updatedAt = 10L;
        SourceRecord newRecord = new SourceRecord();
        newRecord.url = "HTTPS://EXAMPLE.COM/source.json";
        newRecord.rawConfig = "new";
        newRecord.updatedAt = 20L;
        newRecord.active = true;
        records.add(oldRecord);
        records.add(newRecord);

        assertTrue(SourceRepository.deduplicateRecords(records));
        assertEquals(1, records.size());
        assertEquals("new", records.get(0).rawConfig);
        assertTrue(records.get(0).active);
    }

    @Test
    public void missingSourceIdIsAddedOnlyOnce() {
        SourceRecord record = new SourceRecord();

        assertTrue(SourceRepository.ensureId(record));
        String id = record.id;
        assertTrue(id.length() > 0);
        assertFalse(SourceRepository.ensureId(record));
        assertEquals(id, record.id);
    }

    @Test
    public void activatingSavedSourceReplacesThePreviouslyActivePreset() {
        List<SourceRecord> records = new ArrayList<SourceRecord>();
        SourceRecord preset = new SourceRecord();
        preset.active = true;
        SourceRecord saved = new SourceRecord();
        records.add(preset);
        records.add(saved);

        assertTrue(SourceRepository.activateRecord(records, saved));
        assertFalse(preset.active);
        assertTrue(saved.active);
        assertFalse(SourceRepository.activateRecord(records, saved));
    }

    @Test
    public void autoRefreshBecomesDueTwelveHoursAfterLatestSuccessOrAttempt() {
        SourceRecord record = new SourceRecord();
        record.url = "https://example.com/config.json";
        long now = 20L * SourceRepository.AUTO_REFRESH_INTERVAL_MS;
        record.updatedAt = now - SourceRepository.AUTO_REFRESH_INTERVAL_MS + 1L;

        assertFalse(SourceRepository.needsAutoRefresh(record, now));

        record.updatedAt = now - SourceRepository.AUTO_REFRESH_INTERVAL_MS;
        assertTrue(SourceRepository.needsAutoRefresh(record, now));

        record.autoRefreshAttemptAt = now - 1000L;
        assertFalse(SourceRepository.needsAutoRefresh(record, now));
    }
}
