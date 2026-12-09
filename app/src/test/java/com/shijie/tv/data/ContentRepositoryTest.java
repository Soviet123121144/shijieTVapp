package com.shijie.tv.data;

import com.shijie.tv.model.CategoryFilter;
import com.shijie.tv.model.LiveChannel;
import com.shijie.tv.model.LiveGroup;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.tvbox.LivePlaylistParser;
import com.shijie.tv.tvbox.TVBoxContentParser;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ContentRepositoryTest {
    @Test
    public void directCmsIsTriedBeforeTheSpiderCandidateLimit() {
        TVBoxConfig config = new TVBoxConfig();
        for (int i = 0; i < 20; i++) {
            TVBoxSite spider = new TVBoxSite();
            spider.key = "spider_" + i;
            spider.api = "csp_Test" + i;
            spider.type = 3;
            spider.ext = "https://example.com/ext/" + i;
            config.sites.add(spider);
        }
        TVBoxSite direct = new TVBoxSite();
        direct.key = "direct";
        direct.api = "https://example.com/api.php/provide/vod/";
        direct.type = 1;
        config.sites.add(direct);

        List<TVBoxSite> candidates = ContentRepository.prioritizeHomeCandidates(config, "");

        assertEquals("direct", candidates.get(0).key);
        assertTrue(candidates.size() <= 12);
    }

    @Test
    public void localProxyIsNotTreatedAsDirectCms() {
        TVBoxSite site = new TVBoxSite();
        site.type = 1;
        site.api = "http://127.0.0.1:10079/p/0/proxy/https://example.com/api";

        assertTrue(!ContentRepository.isDirectCms(site));
    }

    @Test
    public void directCmsHomeRequestsDetailedItemsForPosterUrls() {
        TVBoxSite site = site("direct", "https://example.com/api.php/provide/vod/", 1);

        assertEquals("https://example.com/api.php/provide/vod/?ac=detail",
                ContentRepository.homeCmsUrl(site));
    }

    @Test
    public void directCmsHomePreservesAnExistingAction() {
        TVBoxSite site = site("direct", "https://example.com/api?ac=list&key=value", 1);

        assertEquals(site.api, ContentRepository.homeCmsUrl(site));
    }

    @Test
    public void bundledSourceUsesItsVerifiedDirectFallbackFirst() {
        TVBoxConfig config = new TVBoxConfig();
        config.sourceUrl = "https://clun.top/fun.json";
        TVBoxSite unverified = new TVBoxSite();
        unverified.key = "first";
        unverified.type = 1;
        unverified.api = "https://example.com/api";
        config.sites.add(unverified);
        TVBoxSite verified = new TVBoxSite();
        verified.key = "verified";
        verified.type = 1;
        verified.api = "https://apidanaizi.com/api.php/provide/vod";
        config.sites.add(verified);

        List<TVBoxSite> candidates = ContentRepository.prioritizeHomeCandidates(config, "");

        assertEquals("verified", candidates.get(0).key);
    }

    @Test
    public void searchUsesEverySearchableCandidateInPriorityOrder() {
        TVBoxConfig config = new TVBoxConfig();
        TVBoxSite disabled = site("disabled", "https://example.com/disabled", 1);
        disabled.searchable = false;
        TVBoxSite preferred = site("preferred", "csp_Preferred", 3);
        TVBoxSite direct = site("direct", "https://example.com/direct", 1);
        TVBoxSite quick = site("quick", "csp_Quick", 3);
        quick.quickSearch = true;
        config.sites.add(disabled);
        config.sites.add(preferred);
        config.sites.add(direct);
        config.sites.add(quick);

        List<TVBoxSite> candidates = ContentRepository.searchCandidates(config, "preferred");

        assertEquals(3, candidates.size());
        assertEquals("preferred", candidates.get(0).key);
        assertEquals("direct", candidates.get(1).key);
        assertEquals("quick", candidates.get(2).key);
    }

    @Test
    public void bundledBoxSearchPrefersTheVerifiedSearchEndpoint() {
        TVBoxConfig config = new TVBoxConfig();
        config.sourceUrl = "https://clun.top/box.json";
        config.sites.add(site("home", "https://360zy.com/api.php/provide/vod/", 1));
        config.sites.add(site("search", "https://cj.lziapi.com/api.php/provide/vod/", 1));

        List<TVBoxSite> candidates = ContentRepository.searchCandidates(config, "");

        assertEquals("search", candidates.get(0).key);
        assertEquals("home", candidates.get(1).key);
    }

    @Test
    public void searchMergeDeduplicatesWithinOneSourceButPreservesOtherSources() {
        TVBoxContentParser.Page first = new TVBoxContentParser.Page();
        first.items.add(media("source-a", "site", "42"));
        first.items.add(media("source-a", "site", "42"));
        TVBoxContentParser.Page second = new TVBoxContentParser.Page();
        second.items.add(media("source-b", "site", "42"));
        ArrayList<TVBoxContentParser.Page> pages = new ArrayList<TVBoxContentParser.Page>();
        pages.add(first);
        pages.add(second);

        TVBoxContentParser.Page merged = ContentRepository.mergeSearchPages(pages);

        assertEquals(2, merged.items.size());
        assertEquals("source-a", merged.items.get(0).sourceId);
        assertEquals("source-b", merged.items.get(1).sourceId);
    }

    @Test
    public void categoryPaginationContinuesUntilDeclaredLastPage() {
        TVBoxContentParser.Page middle = new TVBoxContentParser.Page();
        middle.page = 2;
        middle.pageCount = 3;
        middle.pageSize = 20;
        middle.items.add(media("source", "site", "21"));

        assertTrue(ContentRepository.shouldLoadNextCategoryPage(middle, 2, 21, 1));

        middle.page = 3;
        assertTrue(!ContentRepository.shouldLoadNextCategoryPage(middle, 3, 41, 1));
    }

    @Test
    public void categoryPaginationStopsWhenAnUnpagedSourceRepeatsItems() {
        TVBoxContentParser.Page repeated = new TVBoxContentParser.Page();
        repeated.items.add(media("source", "site", "1"));

        assertTrue(!ContentRepository.shouldLoadNextCategoryPage(repeated, 2, 20, 0));
    }

    @Test
    public void categoryPageMergeDeduplicatesOverlappingPages() {
        TVBoxContentParser.Page merged = new TVBoxContentParser.Page();
        TVBoxContentParser.Page first = new TVBoxContentParser.Page();
        first.items.add(media("source", "site", "1"));
        first.items.add(media("source", "site", "2"));
        TVBoxContentParser.Page second = new TVBoxContentParser.Page();
        second.items.add(media("source", "site", "2"));
        second.items.add(media("source", "site", "3"));
        java.util.HashSet<String> seen = new java.util.HashSet<String>();

        assertEquals(2, ContentRepository.appendCategoryPage(merged, first, seen));
        assertEquals(1, ContentRepository.appendCategoryPage(merged, second, seen));
        assertEquals(3, merged.items.size());
    }

    @Test
    public void categoryFilterMergeAddsAFilterForAnotherCategory() {
        TVBoxContentParser.Page catalog = new TVBoxContentParser.Page();
        catalog.filters.put("1", filters("type"));
        TVBoxContentParser.Page series = new TVBoxContentParser.Page();
        series.filters.put("2", filters("area"));

        assertTrue(ContentRepository.mergeFilters(catalog, series));
        assertEquals("type", catalog.filters.get("1").get(0).key);
        assertEquals("area", catalog.filters.get("2").get(0).key);
        assertTrue(!ContentRepository.mergeFilters(catalog, series));
    }

    @Test
    public void sourceFiltersReplacePreviouslySavedFallbackDefinitions() {
        TVBoxContentParser.Page catalog = new TVBoxContentParser.Page();
        catalog.filters.put("1", filters("class"));
        TVBoxContentParser.Page refreshed = new TVBoxContentParser.Page();
        refreshed.filters.put("1", filters("source_filter"));

        assertTrue(ContentRepository.mergeFilters(catalog, refreshed));
        assertEquals("source_filter", catalog.filters.get("1").get(0).key);
        assertTrue(!ContentRepository.mergeFilters(catalog, refreshed));
    }

    @Test
    public void categoryCmsUrlIncludesSelectedFilters() {
        TVBoxSite site = site("direct", "https://example.com/api.php/provide/vod/", 1);
        Map<String, String> filters = new LinkedHashMap<String, String>();
        filters.put("area", "Hong Kong");
        filters.put("year", "2026");

        String url = ContentRepository.categoryCmsUrl(site, "1", 2, filters);

        assertEquals("https://example.com/api.php/provide/vod/?ac=detail&t=1&pg=2"
                + "&area=Hong+Kong&year=2026", url);
    }

    @Test
    public void missingSourceFiltersReceiveCmsCompatibleDefinitions() {
        TVBoxContentParser.Page page = new TVBoxContentParser.Page();
        MediaEntry item = media("source", "site", "1");
        item.type = "Action/Comedy";
        item.area = "US";
        item.language = "English";
        item.year = "2026";
        page.items.add(item);

        assertTrue(ContentRepository.ensureCategoryFilters(page, "movies"));

        List<CategoryFilter> definitions = page.filters.get("movies");
        assertEquals("class", definitions.get(0).key);
        assertEquals("Action", definitions.get(0).options.get(0).value);
        assertEquals("area", definitions.get(1).key);
        assertEquals("lang", definitions.get(2).key);
        assertEquals("year", definitions.get(3).key);
        assertEquals("by", definitions.get(4).key);
    }

    @Test
    public void sourceProvidedFiltersAreNotReplacedByFallbacks() {
        TVBoxContentParser.Page page = new TVBoxContentParser.Page();
        page.filters.put("movies", filters("source_filter"));

        assertTrue(!ContentRepository.ensureCategoryFilters(page, "movies"));
        assertEquals(1, page.filters.get("movies").size());
        assertEquals("source_filter", page.filters.get("movies").get(0).key);
    }

    @Test
    public void vodLiveSourcesAreAddedAsCategoryEntries() {
        TVBoxConfig config = new TVBoxConfig();
        config.sourceUrl = "https://config.example/fun.json";
        config.lives.add("{\"name\":\"大秀直播\",\"url\":\"live.m3u\"}");
        config.lives.add("{\"name\":\"麻豆视频\",\"url\":\"madou.m3u\"}");
        TVBoxContentParser.Page page = new TVBoxContentParser.Page();

        ContentRepository.appendPlaylistVodCategories(config, page);

        assertEquals(1, page.categories.size());
        assertEquals("麻豆视频", page.categories.get(0).name);
        assertEquals("playlist-vod:0", page.categories.get(0).id);
    }

    @Test
    public void playlistVodItemsKeepPlaybackMetadataAndHeaders() {
        TVBoxConfig config = new TVBoxConfig();
        config.sourceId = "source";
        config.sourceName = "TVBox 18+";
        LivePlaylistParser.Source source = new LivePlaylistParser.Source();
        source.name = "麻豆视频";
        source.headers.put("User-Agent", "Vod-UA");
        LiveGroup group = new LiveGroup();
        group.name = "麻豆";
        LiveChannel channel = new LiveChannel();
        channel.name = "测试影片";
        channel.url = "https://media.example/video.m3u8";
        channel.logo = "https://media.example/poster.jpg";
        group.channels.add(channel);

        List<MediaEntry> items = ContentRepository.playlistVodItems(
                config, source, java.util.Collections.singletonList(group));

        assertEquals(1, items.size());
        assertEquals("直连", items.get(0).playFrom);
        assertEquals("测试影片$https://media.example/video.m3u8", items.get(0).playUrl);
        assertEquals("Vod-UA", items.get(0).headers.get("User-Agent"));
        assertEquals("麻豆", items.get(0).type);
    }

    @Test
    public void playlistVodContentUsesFixedSizePagination() {
        ArrayList<MediaEntry> items = new ArrayList<MediaEntry>();
        for (int i = 0; i < 100; i++) items.add(media("source", "playlist-vod", String.valueOf(i)));

        TVBoxContentParser.Page first = ContentRepository.playlistVodPage(items, 1);
        TVBoxContentParser.Page last = ContentRepository.playlistVodPage(items, 3);

        assertEquals(48, first.items.size());
        assertEquals(3, first.pageCount);
        assertEquals(100, first.total);
        assertEquals(4, last.items.size());
    }

    @Test
    public void detectsPlayableDetailsBeforeTryingAutomaticSourceFallback() {
        MediaEntry empty = media("source", "site", "1");
        assertTrue(!ContentRepository.hasPlayableEpisodes(empty));

        empty.playFrom = "线路1";
        empty.playUrl = "第一集$https://media.example/movie.m3u8";
        assertTrue(ContentRepository.hasPlayableEpisodes(empty));

        empty.playUrl = "$$$";
        assertTrue(!ContentRepository.hasPlayableEpisodes(empty));
    }

    @Test
    public void matchesAutomaticSourceCandidatesByNormalizedTitle() {
        MediaEntry first = media("source", "site-a", "1");
        first.name = "  测试 影片  ";
        MediaEntry same = media("source", "site-b", "2");
        same.name = "测试影片";
        MediaEntry different = media("source", "site-c", "3");
        different.name = "另一部影片";

        assertTrue(ContentRepository.isAutomaticSourceMatch(first, same));
        assertTrue(!ContentRepository.isAutomaticSourceMatch(first, different));
    }

    @Test
    public void githubVodPlaylistsHaveAReachableMirrorFallback() {
        String raw = "https://raw.githubusercontent.com/fish2018/lib/main/txt/天美传媒816.txt";

        assertEquals("https://ghfast.top/" + raw, ContentRepository.playlistMirrorUrl(raw));
        assertEquals("", ContentRepository.playlistMirrorUrl("https://clun.top/lib/mdsp.m3u"));
    }

    @Test
    public void panLinksAreNotDirectStreamUrls() {
        assertTrue(ContentRepository.isDirectStreamUrl("https://cdn.example.com/a/index.m3u8"));
        assertTrue(ContentRepository.isDirectStreamUrl("http://1.2.3.4/live/1.mp4"));
        assertTrue(ContentRepository.isDirectStreamUrl("rtsp://1.2.3.4/1"));
        assertTrue(!ContentRepository.isDirectStreamUrl("PAN1-LquQW8PmKXbz-BYJiGbf2"));
        assertTrue(!ContentRepository.isDirectStreamUrl("迅雷-abcdef"));
        assertTrue(!ContentRepository.isDirectStreamUrl(""));
        assertTrue(!ContentRepository.isDirectStreamUrl(null));
    }

    private static TVBoxSite site(String key, String api, int type) {
        TVBoxSite site = new TVBoxSite();
        site.key = key;
        site.api = api;
        site.type = type;
        return site;
    }

    private static MediaEntry media(String sourceId, String siteKey, String id) {
        MediaEntry item = new MediaEntry();
        item.sourceId = sourceId;
        item.siteKey = siteKey;
        item.id = id;
        item.name = "测试";
        return item;
    }

    private static List<CategoryFilter> filters(String key) {
        CategoryFilter filter = new CategoryFilter();
        filter.key = key;
        ArrayList<CategoryFilter> result = new ArrayList<CategoryFilter>();
        result.add(filter);
        return result;
    }
}
