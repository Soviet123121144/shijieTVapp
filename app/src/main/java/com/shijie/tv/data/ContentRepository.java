package com.shijie.tv.data;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.shijie.tv.model.Category;
import com.shijie.tv.model.CategoryFilter;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.LiveChannel;
import com.shijie.tv.model.LiveGroup;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayLine;
import com.shijie.tv.model.PlayResult;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.net.HttpClient;
import com.shijie.tv.tvbox.SpiderEngine;
import com.shijie.tv.tvbox.LegacyBilibili;
import com.shijie.tv.tvbox.LivePlaylistParser;
import com.shijie.tv.tvbox.TVBoxContentParser;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ContentRepository {
    private static final int MAX_SEARCH_ITEMS_PER_SOURCE = 20;
    private static final int MAX_SEARCH_ITEMS = 100;
    private static final int MAX_RECOMMENDATION_ITEMS = 20;
    private static final int MAX_RECOMMENDATION_SPIDER_SOURCES = 4;
    private static final int MAX_RECOMMENDATION_SPIDER_CANDIDATES = 3;
    private static final long RECOMMENDATION_CACHE_TTL_MS = 3 * 60 * 1000L;
    private static final int MAX_SEARCH_CANDIDATES_PER_CONFIG = 2;
    private static final long SEARCH_SITE_TIMEOUT_MS = 8000;
    private static final long SEARCH_TOTAL_TIMEOUT_MS = 15000;
    private static final long CONTENT_CACHE_TTL_MS = 3 * 60 * 1000L;
    private static final int MAX_CACHED_HOMES = 8;
    private static final int MAX_CACHED_PAGES = 24;
    private static final int PLAYLIST_VOD_PAGE_SIZE = 48;
    private static final int MAX_CACHED_VOD_PLAYLISTS = 4;
    private static final int MAX_AUTOMATIC_SOURCE_SITES = 10;
    /** 实测速度至少是码率的 1.3 倍才不容易卡；低于这个值就继续找别的站。 */
    private static final int AUTOMATIC_MIN_HEADROOM = 130;
    /** 已知播放地址是网盘/解析标识（非 http 流）的站点，本轮进程内记住，下次直接换源。 */
    private static final Set<String> panSiteKeys = Collections.synchronizedSet(new HashSet<String>());
    /** 记住每个配置里上次换源成功的站点，下次优先试它，避免每次都从头试到一片死站。 */
    private static final Map<String, String> autoSwitchSiteKeys = Collections.synchronizedMap(new HashMap<String, String>());
    private static final String PLAYLIST_VOD_CATEGORY_PREFIX = "playlist-vod:";
    private static final String PLAYLIST_VOD_SITE_KEY = "playlist-vod";

    public interface Callback<T> {
        void onSuccess(T value);
        void onError(Exception error);
    }

    public interface SearchHandle {
        void cancel();
    }

    private static ContentRepository instance;
    private final Context context;
    private final SourceRepository sources;
    private final CategoryFilterStore filterStore;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    /** 线路体检单独一个池，免得几个候选线路排队等同一个线程。 */
    private final ExecutorService probeExecutor = Executors.newFixedThreadPool(3);
    private ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Runnable> spiderSearchQueue = new ArrayDeque<Runnable>();
    private boolean spiderSearchRunning;
    private SpiderEngine spiderEngine;
    private String spiderUrl = "";
    private String spiderSourceUrl = "";
    private long spiderRevision = -1;
    private long spiderPrepareGeneration;
    private String preferredHomeSourceId = "";
    private String preferredHomeSiteKey = "";
    /** 手选影源加载失败后这段时间内先不重试它，免得每次进首页都白等一轮。 */
    private static final long CHOSEN_SITE_RETRY_MS = 10 * 60 * 1000L;
    private String chosenSiteFailedKey = "";
    private long chosenSiteFailedAt;
    private final LinkedHashMap<String, CachedPage> homeCache = new LinkedHashMap<String, CachedPage>();
    private final LinkedHashMap<String, CachedPage> categoryCache = new LinkedHashMap<String, CachedPage>();
    private final LinkedHashMap<String, CachedVodPlaylist> playlistVodCache =
            new LinkedHashMap<String, CachedVodPlaylist>();
    private CachedRecommendations recommendationCache;
    private final Map<String, List<Callback<TVBoxContentParser.Page>>> pendingHome =
            new HashMap<String, List<Callback<TVBoxContentParser.Page>>>();
    private final Map<String, List<Callback<TVBoxContentParser.Page>>> pendingCategories =
            new HashMap<String, List<Callback<TVBoxContentParser.Page>>>();

    public static synchronized ContentRepository get(Context context) {
        if (instance == null) instance = new ContentRepository(context.getApplicationContext());
        return instance;
    }

    private ContentRepository(Context context) {
        this.context = context;
        this.sources = SourceRepository.get(context);
        this.filterStore = new CategoryFilterStore(context);
    }

    public void clearMemoryCache() {
        homeCache.clear();
        categoryCache.clear();
        playlistVodCache.clear();
        recommendationCache = null;
        preferredHomeSourceId = "";
        preferredHomeSiteKey = "";
    }

    public void loadHome(final Callback<TVBoxContentParser.Page> callback) {
        loadHome(false, callback);
    }

    public void loadHomeFresh(final Callback<TVBoxContentParser.Page> callback) {
        loadHome(true, callback);
    }

    /** 这台机器上真能出内容的源：排除 Spider 插件源和没有直连接口的条目。 */
    public static boolean isPlayableSite(TVBoxSite site) {
        if (site == null || site.type == 3) return false;
        String api = site.api == null ? "" : site.api.trim();
        if (api.length() == 0) return false;
        return api.startsWith("http://") || api.startsWith("https://");
    }

    /** 用户手动选过就听用户的，否则用上次实际跑通的站点。 */
    private String resolvePreferredSite(String sourceId) {
        String chosen = sources.chosenSite(sourceId);
        if (chosen.length() > 0) {
            boolean recentFailure = chosen.equals(chosenSiteFailedKey)
                    && System.currentTimeMillis() - chosenSiteFailedAt < CHOSEN_SITE_RETRY_MS;
            if (!recentFailure) return chosen;
        }
        return sources.preferredSite(sourceId);
    }

    /** 首页这次实际会用的影源（用于设置页提示手选影源是否可用）。 */
    public String effectiveHomeSite(String sourceId) {
        return resolvePreferredSite(sourceId);
    }

    /** 手动切换影源：记住选择并让首页按新影源重新加载。 */
    public void selectHomeSite(String sourceId, String siteKey) {
        sources.setChosenSite(sourceId, siteKey);
        sources.setPreferredSite(sourceId, siteKey);
        clearMemoryCache();
        preferredHomeSourceId = sourceId == null ? "" : sourceId;
        preferredHomeSiteKey = siteKey == null ? "" : siteKey;
    }

    private void loadHome(boolean forceRefresh, final Callback<TVBoxContentParser.Page> callback) {
        try {
            final TVBoxConfig config = requireConfig();
            final String cacheKey = homeCacheKey(config);
            // 优先用这条配置上次选中的影源，没选过再走自动挑选
            preferredHomeSourceId = config.sourceId;
            // 手选过插件源（本机跑不起来）就作废，按自动挑源走
            String chosenSite = sources.chosenSite(config.sourceId);
            if (chosenSite.length() > 0 && !isPlayableSite(config.findSite(chosenSite))) {
                sources.setChosenSite(config.sourceId, "");
            }
            preferredHomeSiteKey = resolvePreferredSite(config.sourceId);
            if (forceRefresh) invalidateContentCache(cacheKey);
            CachedPage cached = homeCache.get(cacheKey);
            if (!forceRefresh && isFresh(cached)) {
                callback.onSuccess(cached.page);
                return;
            }
            List<Callback<TVBoxContentParser.Page>> callbacks = pendingHome.get(cacheKey);
            if (callbacks != null) {
                callbacks.add(callback);
                return;
            }
            callbacks = new ArrayList<Callback<TVBoxContentParser.Page>>();
            callbacks.add(callback);
            pendingHome.put(cacheKey, callbacks);
            loadHomeCandidate(config, homeCandidates(config), 0, null, new Callback<TVBoxContentParser.Page>() {
                public void onSuccess(TVBoxContentParser.Page page) {
                    restoreCatalogFilters(config, preferredHomeSiteKey, page);
                    saveFilters(config, preferredHomeSiteKey, page);
                    putHomeCache(cacheKey, page);
                    completePending(pendingHome, cacheKey, page, null);
                }

                public void onError(Exception error) {
                    completePending(pendingHome, cacheKey, null, error);
                }
            });
        } catch (Exception error) { callback.onError(error); }
    }

    private void loadHomeCandidate(final TVBoxConfig config, final List<TVBoxSite> candidates, final int index,
                                   final Exception previous, final Callback<TVBoxContentParser.Page> callback) {
        if (index >= candidates.size()) {
            String detail = previous == null ? "没有可用站点" : previous.getMessage();
            String state = SpiderEngine.isLegacyCompatibilityError(previous) ? "Spider 不兼容" : "内容不可用";
            sources.markRuntimeState(config, state);
            callback.onError(new IllegalStateException("配置站点均无法在当前电视上加载：" + detail, previous));
            return;
        }
        final TVBoxSite site = candidates.get(index);
        requestSite(config, site, new SpiderRequest() {
            public String run(SpiderEngine engine) throws Exception { return engine.home(site); }
            public String runLegacy() throws Exception { return LegacyBilibili.home(site); }
        }, homeCmsUrl(site), new Callback<String>() {
            public void onSuccess(String value) {
                try {
                    TVBoxContentParser.Page page = stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config);
                    if (!page.items.isEmpty()) {
                        finishHomeWithCatalog(config, candidates, index, site, previous, page, callback);
                    } else {
                        Category category = firstCategory(page);
                        if (category == null) throw new IllegalStateException("首页列表为空");
                        loadFirstCategory(config, candidates, index, site, previous, page, category, callback);
                    }
                } catch (Exception error) {
                    tryNextHome(config, candidates, index, site, previous, error, callback);
                }
            }
            public void onError(Exception error) {
                tryNextHome(config, candidates, index, site, previous, error, callback);
            }
        });
    }

    private void loadFirstCategory(final TVBoxConfig config, final List<TVBoxSite> candidates, final int index,
                                   final TVBoxSite site, final Exception previous,
                                   final TVBoxContentParser.Page home, final Category category,
                                   final Callback<TVBoxContentParser.Page> callback) {
        String url = cmsUrl(site.api, "ac=" + cmsAction(site) + "&t=" + encode(category.id) + "&pg=1");
        requestSite(config, site, new SpiderRequest() {
            public String run(SpiderEngine engine) throws Exception { return engine.category(site, category.id, 1); }
            public String runLegacy() throws Exception { return LegacyBilibili.category(site, category.id, 1); }
        }, url, new Callback<String>() {
            public void onSuccess(String value) {
                try {
                    TVBoxContentParser.Page page = stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config);
                    if (page.items.isEmpty()) throw new IllegalStateException(category.name + " 分类为空");
                    copyCatalog(page, home);
                    putCategoryCache(categoryCacheKey(config, site.key, category.id, 1), page);
                    finishHome(config, site, page, callback);
                } catch (Exception error) {
                    tryNextHome(config, candidates, index, site, previous, error, callback);
                }
            }

            public void onError(Exception error) {
                tryNextHome(config, candidates, index, site, previous, error, callback);
            }
        });
    }

    private void finishHome(TVBoxConfig config, TVBoxSite site, TVBoxContentParser.Page page,
                            Callback<TVBoxContentParser.Page> callback) {
        appendPlaylistVodCategories(config, page);
        preferredHomeSourceId = config.sourceId;
        preferredHomeSiteKey = site.key;
        sources.setPreferredSite(config.sourceId, site.key);
        sources.markRuntimeState(config, "内容可用");
        callback.onSuccess(page);
        prefetchFirstCategory(site, page);
    }

    private void finishHomeWithCatalog(final TVBoxConfig config, final List<TVBoxSite> candidates,
                                       final int index, final TVBoxSite site, final Exception previous,
                                       final TVBoxContentParser.Page page,
                                       final Callback<TVBoxContentParser.Page> callback) {
        if (!page.categories.isEmpty() || !isDirectCms(site) || homeCmsUrl(site).equals(site.api)) {
            validateHomeCategory(config, candidates, index, site, previous, page, callback);
            return;
        }
        HttpClient.getString(site.api, Collections.<String, String>emptyMap(), new HttpClient.Callback<String>() {
            public void onSuccess(String value) {
                try {
                    TVBoxContentParser.Page catalog = TVBoxContentParser.parsePage(value, site.key, site.name);
                    page.categories.addAll(catalog.categories);
                    page.filters.putAll(catalog.filters);
                } catch (Exception error) {
                    Log.w("ShijieTV", "Home catalog parse failed", error);
                }
                validateHomeCategory(config, candidates, index, site, previous, page, callback);
            }

            public void onError(Exception error) {
                Log.w("ShijieTV", "Home catalog request failed", error);
                validateHomeCategory(config, candidates, index, site, previous, page, callback);
            }
        });
    }

    private void validateHomeCategory(final TVBoxConfig config, final List<TVBoxSite> candidates,
                                      final int index, final TVBoxSite site, final Exception previous,
                                      final TVBoxContentParser.Page home,
                                      final Callback<TVBoxContentParser.Page> callback) {
        final Category category = firstCategory(home);
        if (category == null) {
            finishHome(config, site, home, callback);
            return;
        }
        final String cacheKey = categoryCacheKey(config, site.key, category.id, 1);
        CachedPage cached = categoryCache.get(cacheKey);
        if (isFresh(cached) && !cached.page.items.isEmpty()) {
            finishHome(config, site, home, callback);
            return;
        }
        String url = cmsUrl(site.api, "ac=" + cmsAction(site) + "&t=" + encode(category.id) + "&pg=1");
        requestSite(config, site, new SpiderRequest() {
            public String run(SpiderEngine engine) throws Exception { return engine.category(site, category.id, 1); }
            public String runLegacy() throws Exception { return LegacyBilibili.category(site, category.id, 1); }
        }, url, new Callback<String>() {
            public void onSuccess(String value) {
                try {
                    TVBoxContentParser.Page page = stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config);
                    if (page.items.isEmpty()) throw new IllegalStateException(category.name + " 分类为空");
                    copyCatalog(page, home);
                    putCategoryCache(cacheKey, page);
                    finishHome(config, site, home, callback);
                } catch (Exception error) {
                    tryNextHome(config, candidates, index, site, previous, error, callback);
                }
            }

            public void onError(Exception error) {
                tryNextHome(config, candidates, index, site, previous, error, callback);
            }
        });
    }

    private static Category firstCategory(TVBoxContentParser.Page page) {
        for (Category category : page.categories) {
            if (category != null && category.id != null && category.id.trim().length() > 0) return category;
        }
        return null;
    }

    private void tryNextHome(TVBoxConfig config, List<TVBoxSite> candidates, int index, TVBoxSite site,
                             Exception previous, Exception error, Callback<TVBoxContentParser.Page> callback) {
        Log.w("ShijieTV", "跳过不可用首页站点 " + site.name + "：" + error.getMessage());
        if (site.key != null && site.key.equals(sources.chosenSite(config.sourceId))) {
            // 手选影源挂了：先临时换用其他站点，免得每次进首页都白等一轮
            chosenSiteFailedKey = site.key;
            chosenSiteFailedAt = System.currentTimeMillis();
        }
        Exception retained = SpiderEngine.isLegacyCompatibilityError(previous) ? previous : error;
        loadHomeCandidate(config, candidates, index + 1, retained, callback);
    }

    private List<TVBoxSite> homeCandidates(TVBoxConfig config) {
        return prioritizeHomeCandidates(config, preferredHomeSiteKey);
    }

    static List<TVBoxSite> prioritizeHomeCandidates(TVBoxConfig config, String preferredHomeSiteKey) {
        ArrayList<TVBoxSite> result = new ArrayList<TVBoxSite>();
        Set<String> signatures = new HashSet<String>();
        TVBoxSite preferred = config.findSite(preferredHomeSiteKey);
        addHomeCandidate(result, signatures, preferred);
        for (TVBoxSite site : config.sites) {
            if (LegacyBilibili.supports(config, site)) addHomeCandidate(result, signatures, site);
        }
        addHomeCandidate(result, signatures, findSiteByApi(config, verifiedDirectApi(config.sourceUrl)));
        for (TVBoxSite site : config.sites) {
            if (isDirectCms(site)) addHomeCandidate(result, signatures, site);
        }
        if (!config.sites.isEmpty()) addHomeCandidate(result, signatures, config.sites.get(0));
        for (TVBoxSite site : config.sites) {
            if (site.searchable && site.extString().length() > 0) addHomeCandidate(result, signatures, site);
        }
        for (TVBoxSite site : config.sites) if (site.searchable) addHomeCandidate(result, signatures, site);
        for (TVBoxSite site : config.sites) addHomeCandidate(result, signatures, site);
        if (result.size() > 12) return new ArrayList<TVBoxSite>(result.subList(0, 12));
        return result;
    }

    private static TVBoxSite findSiteByApi(TVBoxConfig config, String api) {
        if (api.length() == 0) return null;
        for (TVBoxSite site : config.sites) if (api.equals(site.api)) return site;
        return null;
    }

    // These direct fallbacks are exercised by tools/verify-tvbox-sources.mjs.
    private static String verifiedDirectApi(String sourceUrl) {
        if (sourceUrl == null) return "";
        if (sourceUrl.endsWith("/box.json")) return "https://360zy.com/api.php/provide/vod/";
        if (sourceUrl.endsWith("/jsm.json")) return "https://suoniapi.com/api.php/provide/vod/from/snm3u8/";
        if (sourceUrl.endsWith("/fun.json")) return "https://apidanaizi.com/api.php/provide/vod";
        if (sourceUrl.endsWith("/aa.json")) return "http://zhangqun19.serv00.net/cctv.php";
        if (sourceUrl.endsWith("/ok.json")) return "https://cj.lziapi.com/api.php/provide/vod/at/xml/";
        return "";
    }

    private static String verifiedSearchApi(String sourceUrl) {
        if (sourceUrl == null) return "";
        if (sourceUrl.endsWith("/box.json") || sourceUrl.endsWith("/ok.json")) {
            return "https://cj.lziapi.com/api.php/provide/vod/";
        }
        return verifiedDirectApi(sourceUrl);
    }

    static boolean isDirectCms(TVBoxSite site) {
        if (site == null || site.type == 3 || site.api == null || site.api.startsWith("csp_")) return false;
        String api = site.api.toLowerCase();
        if (!api.startsWith("http://") && !api.startsWith("https://")) return false;
        return !api.startsWith("http://127.0.0.1") && !api.startsWith("https://127.0.0.1")
                && !api.startsWith("http://localhost") && !api.startsWith("https://localhost");
    }

    static String homeCmsUrl(TVBoxSite site) {
        if (!isDirectCms(site) || hasQueryParameter(site.api, "ac")) return site.api;
        return cmsUrl(site.api, "ac=" + cmsAction(site));
    }

    private static boolean hasQueryParameter(String url, String name) {
        int queryStart = url.indexOf('?');
        if (queryStart < 0 || queryStart == url.length() - 1) return false;
        String[] parameters = url.substring(queryStart + 1).split("&");
        for (String parameter : parameters) {
            int separator = parameter.indexOf('=');
            String key = separator < 0 ? parameter : parameter.substring(0, separator);
            if (name.equalsIgnoreCase(key)) return true;
        }
        return false;
    }

    private static void addHomeCandidate(List<TVBoxSite> result, Set<String> signatures, TVBoxSite site) {
        if (site == null || site.api.length() == 0) return;
        String signature = site.api + "\n" + site.extString();
        if (signatures.add(signature)) result.add(site);
    }

    public void loadCategory(final String siteKey, final String category, final int page,
                             final Callback<TVBoxContentParser.Page> callback) {
        loadCategory(siteKey, category, page, Collections.<String, String>emptyMap(), callback);
    }

    public void loadCategory(final String siteKey, final String category, final int page,
                             Map<String, String> selectedFilters,
                             final Callback<TVBoxContentParser.Page> callback) {
        try {
            final TVBoxConfig config = requireConfig();
            if (isPlaylistVodCategory(category)) {
                loadPlaylistVodCategory(config, category, page, callback);
                return;
            }
            final TVBoxSite site = requireSite(config, siteKey);
            final Map<String, String> filters = normalizeFilters(selectedFilters);
            final String cacheKey = categoryCacheKey(config, site.key, category, page, filters);
            CachedPage cached = categoryCache.get(cacheKey);
            if (isFresh(cached)) {
                prepareCategoryFilters(config, site, category, cached.page);
                callback.onSuccess(cached.page);
                return;
            }
            List<Callback<TVBoxContentParser.Page>> callbacks = pendingCategories.get(cacheKey);
            if (callbacks != null) {
                callbacks.add(callback);
                return;
            }
            callbacks = new ArrayList<Callback<TVBoxContentParser.Page>>();
            callbacks.add(callback);
            pendingCategories.put(cacheKey, callbacks);
            String url = categoryCmsUrl(site, category, page, filters);
            requestSite(config, site, new SpiderRequest() {
                public String run(SpiderEngine engine) throws Exception {
                    return engine.category(site, category, page, filters);
                }
                public String runLegacy() throws Exception { return LegacyBilibili.category(site, category, page); }
            }, url, new Callback<String>() {
                public void onSuccess(String value) {
                    try {
                        TVBoxContentParser.Page parsed = stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config);
                        prepareCategoryFilters(config, site, category, parsed);
                        putCategoryCache(cacheKey, parsed);
                        completePending(pendingCategories, cacheKey, parsed, null);
                    } catch (Exception error) {
                        completePending(pendingCategories, cacheKey, null, error);
                    }
                }

                public void onError(Exception error) {
                    completePending(pendingCategories, cacheKey, null, error);
                }
            });
        } catch (Exception error) { callback.onError(error); }
    }

    private void loadPlaylistVodCategory(final TVBoxConfig config, final String category, final int page,
                                         final Callback<TVBoxContentParser.Page> callback) {
        final List<LivePlaylistParser.Source> candidates = playlistVodSources(config);
        final int sourceIndex = playlistVodSourceIndex(category);
        if (sourceIndex < 0 || sourceIndex >= candidates.size()) {
            callback.onError(new IllegalStateException("点播分类已更新，请重新进入分类页"));
            return;
        }
        final LivePlaylistParser.Source source = candidates.get(sourceIndex);
        final String pageCacheKey = categoryCacheKey(config, PLAYLIST_VOD_SITE_KEY, category, page);
        CachedPage cachedPage = categoryCache.get(pageCacheKey);
        if (isFresh(cachedPage)) {
            callback.onSuccess(cachedPage.page);
            return;
        }
        List<Callback<TVBoxContentParser.Page>> callbacks = pendingCategories.get(pageCacheKey);
        if (callbacks != null) {
            callbacks.add(callback);
            return;
        }
        callbacks = new ArrayList<Callback<TVBoxContentParser.Page>>();
        callbacks.add(callback);
        pendingCategories.put(pageCacheKey, callbacks);

        final String playlistCacheKey = playlistVodCacheKey(config, source);
        CachedVodPlaylist cachedPlaylist = playlistVodCache.get(playlistCacheKey);
        if (isFresh(cachedPlaylist)) {
            finishPlaylistVodPage(pageCacheKey, cachedPlaylist.items, page);
            return;
        }
        requestPlaylistVod(config, source, playlistCacheKey, pageCacheKey, page, source.url, false);
    }

    private void requestPlaylistVod(final TVBoxConfig config, final LivePlaylistParser.Source source,
                                    final String playlistCacheKey, final String pageCacheKey,
                                    final int page, final String requestUrl, final boolean mirrored) {
        HttpClient.getTextResponse(requestUrl, source.headers,
                new HttpClient.Callback<HttpClient.TextResponse>() {
            public void onSuccess(HttpClient.TextResponse response) {
                try {
                    List<LiveGroup> groups = LivePlaylistParser.parseVodPlaylist(
                            response.finalUrl, response.body, source.name);
                    List<MediaEntry> items = playlistVodItems(config, source, groups);
                    if (items.isEmpty()) throw new IllegalStateException("该点播列表没有可播放内容");
                    putPlaylistVodCache(playlistCacheKey, items);
                    finishPlaylistVodPage(pageCacheKey, items, page);
                } catch (Exception error) {
                    completePending(pendingCategories, pageCacheKey, null, error);
                }
            }

            public void onError(Exception error) {
                String fallback = mirrored ? "" : playlistMirrorUrl(source.url);
                if (fallback.length() > 0) {
                    requestPlaylistVod(config, source, playlistCacheKey, pageCacheKey, page, fallback, true);
                    return;
                }
                completePending(pendingCategories, pageCacheKey, null, error);
            }
        });
    }

    static String playlistMirrorUrl(String url) {
        if (url == null || !url.startsWith("https://raw.githubusercontent.com/")) return "";
        return "https://ghfast.top/" + url;
    }

    private void finishPlaylistVodPage(String cacheKey, List<MediaEntry> items, int page) {
        TVBoxContentParser.Page result = playlistVodPage(items, page);
        putCategoryCache(cacheKey, result);
        completePending(pendingCategories, cacheKey, result, null);
    }

    static void appendPlaylistVodCategories(TVBoxConfig config, TVBoxContentParser.Page page) {
        List<LivePlaylistParser.Source> sources = playlistVodSources(config);
        Set<String> existing = new HashSet<String>();
        for (Category category : page.categories) if (category != null) existing.add(category.id);
        for (int i = 0; i < sources.size(); i++) {
            Category category = new Category();
            category.id = PLAYLIST_VOD_CATEGORY_PREFIX + i;
            category.name = sources.get(i).name;
            if (existing.add(category.id)) page.categories.add(category);
        }
    }

    static List<LivePlaylistParser.Source> playlistVodSources(TVBoxConfig config) {
        ArrayList<LivePlaylistParser.Source> result = new ArrayList<LivePlaylistParser.Source>();
        if (config == null) return result;
        List<LivePlaylistParser.Source> parsed = LivePlaylistParser.parseRawSources(config.sourceUrl, config.lives);
        for (LivePlaylistParser.Source source : parsed) {
            if (LivePlaylistParser.isLikelyVodSource(source)) result.add(source);
        }
        return result;
    }

    static List<MediaEntry> playlistVodItems(TVBoxConfig config, LivePlaylistParser.Source source,
                                             List<LiveGroup> groups) {
        ArrayList<MediaEntry> result = new ArrayList<MediaEntry>();
        int index = 0;
        for (LiveGroup group : groups) {
            for (LiveChannel channel : group.channels) {
                MediaEntry item = new MediaEntry();
                item.id = "playlist-" + index + "-" + channel.url;
                item.name = channel.name;
                item.pic = channel.logo;
                item.remarks = "点播";
                item.type = group.name;
                item.content = "来自 " + source.name + " 点播列表";
                item.sourceId = config.sourceId;
                item.sourceName = config.sourceName;
                item.siteKey = PLAYLIST_VOD_SITE_KEY;
                item.siteName = source.name;
                item.playFrom = "直连";
                item.playUrl = safeEpisodeName(channel.name) + "$" + channel.url;
                item.headers.putAll(source.headers);
                item.headers.putAll(channel.headers);
                result.add(item);
                index++;
            }
        }
        return result;
    }

    static TVBoxContentParser.Page playlistVodPage(List<MediaEntry> items, int requestedPage) {
        TVBoxContentParser.Page page = new TVBoxContentParser.Page();
        int total = items == null ? 0 : items.size();
        int pageNumber = Math.max(1, requestedPage);
        int from = Math.min(total, (pageNumber - 1) * PLAYLIST_VOD_PAGE_SIZE);
        int to = Math.min(total, from + PLAYLIST_VOD_PAGE_SIZE);
        if (items != null) page.items.addAll(items.subList(from, to));
        page.page = pageNumber;
        page.pageSize = PLAYLIST_VOD_PAGE_SIZE;
        page.total = total;
        page.pageCount = total == 0 ? 1 : (total + PLAYLIST_VOD_PAGE_SIZE - 1) / PLAYLIST_VOD_PAGE_SIZE;
        return page;
    }

    private static boolean isPlaylistVodCategory(String category) {
        return category != null && category.startsWith(PLAYLIST_VOD_CATEGORY_PREFIX);
    }

    private static int playlistVodSourceIndex(String category) {
        try { return Integer.parseInt(category.substring(PLAYLIST_VOD_CATEGORY_PREFIX.length())); }
        catch (Exception ignored) { return -1; }
    }

    private static String safeEpisodeName(String value) {
        String cleaned = value == null ? "" : value.replace('#', ' ').replace('$', ' ').trim();
        return cleaned.length() == 0 ? "播放" : cleaned;
    }

    private static String playlistVodCacheKey(TVBoxConfig config, LivePlaylistParser.Source source) {
        return config.sourceId + ":" + config.sourceRevision + ":" + source.url;
    }

    public static int appendCategoryPage(TVBoxContentParser.Page merged, TVBoxContentParser.Page page,
                                         Set<String> seenItems) {
        if (merged.categories.isEmpty()) merged.categories.addAll(page.categories);
        mergeFilters(merged, page);
        merged.page = page.page;
        merged.pageCount = page.pageCount;
        merged.pageSize = page.pageSize;
        merged.total = page.total;
        int added = 0;
        for (MediaEntry item : page.items) {
            if (seenItems.add(categoryItemKey(item))) {
                merged.items.add(item);
                added++;
            }
        }
        return added;
    }

    public static boolean mergeFilters(TVBoxContentParser.Page target, TVBoxContentParser.Page source) {
        boolean changed = false;
        for (Map.Entry<String, List<CategoryFilter>> entry : source.filters.entrySet()) {
            List<CategoryFilter> existing = target.filters.get(entry.getKey());
            if (entry.getValue() != null && !entry.getValue().isEmpty()
                    && !sameFilters(existing, entry.getValue())) {
                target.filters.put(entry.getKey(), entry.getValue());
                changed = true;
            }
        }
        return changed;
    }

    private static boolean sameFilters(List<CategoryFilter> left, List<CategoryFilter> right) {
        if (left == right) return true;
        if (left == null || right == null || left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            CategoryFilter a = left.get(i);
            CategoryFilter b = right.get(i);
            if (!a.key.equals(b.key) || !a.name.equals(b.name) || a.options.size() != b.options.size()) return false;
            for (int j = 0; j < a.options.size(); j++) {
                CategoryFilter.Option x = a.options.get(j);
                CategoryFilter.Option y = b.options.get(j);
                if (!x.name.equals(y.name) || !x.value.equals(y.value)) return false;
            }
        }
        return true;
    }

    private void restoreCatalogFilters(TVBoxConfig config, String siteKey, TVBoxContentParser.Page page) {
        if (page == null) return;
        for (Category category : page.categories) {
            restoreCategoryFilters(config, siteKey, category.id, page);
        }
    }

    private void restoreCategoryFilters(TVBoxConfig config, String siteKey, String categoryId,
                                        TVBoxContentParser.Page page) {
        List<CategoryFilter> current = page.filters.get(categoryId);
        if (current != null && !current.isEmpty()) return;
        List<CategoryFilter> saved = filterStore.load(
                config.sourceId, config.sourceRevision, siteKey, categoryId);
        if (saved != null && !saved.isEmpty()) page.filters.put(categoryId, saved);
    }

    private void prepareCategoryFilters(TVBoxConfig config, TVBoxSite site, String categoryId,
                                        TVBoxContentParser.Page page) {
        restoreCategoryFilters(config, site.key, categoryId, page);
        List<CategoryFilter> filters = page.filters.get(categoryId);
        if ((filters == null || filters.isEmpty()) && isDirectCms(site) && !page.items.isEmpty()) {
            ensureCategoryFilters(page, categoryId);
        }
        saveFilters(config, site.key, page);
    }

    private void saveFilters(TVBoxConfig config, String siteKey, TVBoxContentParser.Page page) {
        for (Map.Entry<String, List<CategoryFilter>> entry : page.filters.entrySet()) {
            filterStore.save(config.sourceId, config.sourceRevision, siteKey, entry.getKey(), entry.getValue());
        }
    }

    static boolean ensureCategoryFilters(TVBoxContentParser.Page page, String categoryId) {
        if (page == null || categoryId == null || categoryId.trim().length() == 0) return false;
        List<CategoryFilter> existing = page.filters.get(categoryId);
        if (existing != null && !existing.isEmpty()) return false;

        ArrayList<CategoryFilter> filters = new ArrayList<CategoryFilter>();
        addMetadataFilter(filters, "class", "类型", page.items, MetadataField.TYPE);
        addMetadataFilter(filters, "area", "地区", page.items, MetadataField.AREA);
        addMetadataFilter(filters, "lang", "语言", page.items, MetadataField.LANGUAGE);

        LinkedHashMap<String, String> years = collectMetadata(page.items, MetadataField.YEAR);
        int currentYear = Calendar.getInstance().get(Calendar.YEAR);
        for (int year = currentYear; year >= currentYear - 7; year--) {
            addValue(years, String.valueOf(year));
        }
        filters.add(categoryFilter("year", "年份", years));

        LinkedHashMap<String, String> sorting = new LinkedHashMap<String, String>();
        sorting.put("最新", "time");
        sorting.put("最热", "hits");
        sorting.put("评分", "score");
        filters.add(categoryFilter("by", "排序", sorting));

        page.filters.put(categoryId, filters);
        return true;
    }

    private enum MetadataField { TYPE, AREA, LANGUAGE, YEAR }

    private static void addMetadataFilter(List<CategoryFilter> filters, String key, String name,
                                          List<MediaEntry> items, MetadataField field) {
        LinkedHashMap<String, String> values = collectMetadata(items, field);
        if (field == MetadataField.AREA) {
            addValues(values, "中国大陆", "中国香港", "中国台湾", "美国", "日本", "韩国", "英国", "法国", "德国", "印度", "泰国", "其他");
        } else if (field == MetadataField.LANGUAGE) {
            addValues(values, "国语", "粤语", "英语", "日语", "韩语", "法语", "其他");
        }
        if (!values.isEmpty()) filters.add(categoryFilter(key, name, values));
    }

    private static LinkedHashMap<String, String> collectMetadata(List<MediaEntry> items, MetadataField field) {
        LinkedHashMap<String, String> values = new LinkedHashMap<String, String>();
        if (items == null) return values;
        for (MediaEntry item : items) {
            if (item == null) continue;
            String raw;
            if (field == MetadataField.TYPE) raw = item.type;
            else if (field == MetadataField.AREA) raw = item.area;
            else if (field == MetadataField.LANGUAGE) raw = item.language;
            else raw = item.year;
            if (raw == null) continue;
            for (String part : raw.split("[,/|\\s，、·]+")) {
                addValue(values, part.trim());
                if (values.size() >= 12) return values;
            }
        }
        return values;
    }

    private static void addValues(LinkedHashMap<String, String> target, String... values) {
        for (String value : values) addValue(target, value);
    }

    private static void addValue(LinkedHashMap<String, String> target, String value) {
        if (value != null && value.length() > 0 && !target.containsKey(value)) target.put(value, value);
    }

    private static CategoryFilter categoryFilter(String key, String name,
                                                 LinkedHashMap<String, String> values) {
        CategoryFilter filter = new CategoryFilter();
        filter.key = key;
        filter.name = name;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            CategoryFilter.Option option = new CategoryFilter.Option();
            option.name = entry.getKey();
            option.value = entry.getValue();
            filter.options.add(option);
        }
        return filter;
    }

    public static boolean shouldLoadNextCategoryPage(TVBoxContentParser.Page page, int requestedPage,
                                                     int mergedCount, int addedCount) {
        if (page.items.isEmpty() || addedCount == 0) return false;
        if (page.pageCount > 0) return requestedPage < page.pageCount;
        if (page.total > 0 && mergedCount >= page.total) return false;
        return page.pageSize <= 0 || page.items.size() >= page.pageSize;
    }

    private static String categoryItemKey(MediaEntry item) {
        String identity = item.id.length() > 0 ? item.id : item.name + "\n" + item.pic;
        return item.siteKey + "\n" + identity;
    }

    private void prefetchFirstCategory(TVBoxSite site, TVBoxContentParser.Page page) {
        Category category = firstCategory(page);
        if (category == null || site == null) return;
        loadCategory(site.key, category.id, 1, new Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page ignored) { }
            public void onError(Exception ignored) { }
        });
    }

    private static String homeCacheKey(TVBoxConfig config) {
        return config.sourceId + ":" + config.sourceRevision;
    }

    private static String categoryCacheKey(TVBoxConfig config, String siteKey, String category, int page) {
        return categoryCacheKey(config, siteKey, category, page,
                Collections.<String, String>emptyMap());
    }

    private static String categoryCacheKey(TVBoxConfig config, String siteKey, String category, int page,
                                           Map<String, String> filters) {
        StringBuilder key = new StringBuilder(homeCacheKey(config)).append(':').append(siteKey)
                .append(':').append(category).append(':').append(page);
        for (Map.Entry<String, String> entry : new TreeMap<String, String>(filters).entrySet()) {
            key.append(':').append(entry.getKey()).append('=').append(entry.getValue());
        }
        return key.toString();
    }

    static String categoryCmsUrl(TVBoxSite site, String category, int page,
                                 Map<String, String> filters) {
        StringBuilder query = new StringBuilder("ac=").append(cmsAction(site))
                .append("&t=").append(encode(category)).append("&pg=").append(page);
        for (Map.Entry<String, String> entry : normalizeFilters(filters).entrySet()) {
            query.append('&').append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return cmsUrl(site.api, query.toString());
    }

    private static Map<String, String> normalizeFilters(Map<String, String> filters) {
        LinkedHashMap<String, String> result = new LinkedHashMap<String, String>();
        if (filters == null) return result;
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue();
            if (key.length() > 0 && value.length() > 0) result.put(key, value);
        }
        return result;
    }

    private static void copyCatalog(TVBoxContentParser.Page target,
                                    TVBoxContentParser.Page source) {
        if (target.categories.isEmpty()) target.categories.addAll(source.categories);
        mergeFilters(target, source);
    }

    private static boolean isFresh(CachedPage cached) {
        return cached != null && System.currentTimeMillis() - cached.createdAt < CONTENT_CACHE_TTL_MS;
    }

    private void invalidateContentCache(String homeKey) {
        homeCache.remove(homeKey);
        playlistVodCache.clear();
        ArrayList<String> staleCategories = new ArrayList<String>();
        String prefix = homeKey + ":";
        for (String key : categoryCache.keySet()) {
            if (key.startsWith(prefix)) staleCategories.add(key);
        }
        for (String key : staleCategories) categoryCache.remove(key);
    }

    private void putHomeCache(String key, TVBoxContentParser.Page page) {
        homeCache.put(key, new CachedPage(page));
        while (homeCache.size() > MAX_CACHED_HOMES) {
            String oldest = homeCache.keySet().iterator().next();
            homeCache.remove(oldest);
        }
    }

    private void putCategoryCache(String key, TVBoxContentParser.Page page) {
        categoryCache.put(key, new CachedPage(page));
        while (categoryCache.size() > MAX_CACHED_PAGES) {
            String oldest = categoryCache.keySet().iterator().next();
            categoryCache.remove(oldest);
        }
    }

    private static void completePending(Map<String, List<Callback<TVBoxContentParser.Page>>> pending,
                                        String key, TVBoxContentParser.Page page, Exception error) {
        List<Callback<TVBoxContentParser.Page>> callbacks = pending.remove(key);
        if (callbacks == null) return;
        for (Callback<TVBoxContentParser.Page> callback : callbacks) {
            if (error == null) callback.onSuccess(page);
            else callback.onError(error);
        }
    }

    private static final class CachedPage {
        final TVBoxContentParser.Page page;
        final long createdAt = System.currentTimeMillis();

        CachedPage(TVBoxContentParser.Page page) {
            this.page = page;
        }
    }

    private static boolean isFresh(CachedVodPlaylist cached) {
        return cached != null && System.currentTimeMillis() - cached.createdAt < CONTENT_CACHE_TTL_MS;
    }

    private void putPlaylistVodCache(String key, List<MediaEntry> items) {
        playlistVodCache.put(key, new CachedVodPlaylist(items));
        while (playlistVodCache.size() > MAX_CACHED_VOD_PLAYLISTS) {
            String oldest = playlistVodCache.keySet().iterator().next();
            playlistVodCache.remove(oldest);
        }
    }

    private static final class CachedVodPlaylist {
        final List<MediaEntry> items;
        final long createdAt = System.currentTimeMillis();

        CachedVodPlaylist(List<MediaEntry> items) {
            this.items = items;
        }
    }

    public void loadRecommendations(final Callback<List<MediaEntry>> callback) {
        CachedRecommendations cached = recommendationCache;
        if (cached != null && System.currentTimeMillis() - cached.createdAt < RECOMMENDATION_CACHE_TTL_MS) {
            postSuccess(callback, new ArrayList<MediaEntry>(cached.items));
            return;
        }
        final List<TVBoxConfig> configs = sources.searchConfigs();
        if (configs.isEmpty()) {
            postSuccess(callback, new ArrayList<MediaEntry>());
            return;
        }
        new RecommendationBatch(configs, new Callback<List<MediaEntry>>() {
            public void onSuccess(List<MediaEntry> items) {
                ArrayList<MediaEntry> snapshot = items == null
                        ? new ArrayList<MediaEntry>() : new ArrayList<MediaEntry>(items);
                recommendationCache = new CachedRecommendations(snapshot);
                postSuccess(callback, new ArrayList<MediaEntry>(snapshot));
            }

            public void onError(Exception error) { callback.onError(error); }
        }).start();
    }

    private static final class CachedRecommendations {
        final List<MediaEntry> items;
        final long createdAt = System.currentTimeMillis();

        CachedRecommendations(List<MediaEntry> items) { this.items = items; }
    }

    private final class RecommendationBatch {
        private final List<TVBoxConfig> configs;
        private final Callback<List<MediaEntry>> callback;
        private final ArrayList<List<MediaEntry>> sourceItems = new ArrayList<List<MediaEntry>>();
        private final ArrayList<List<TVBoxSite>> fallbackCandidates =
                new ArrayList<List<TVBoxSite>>();
        private final ArrayDeque<Integer> spiderQueue = new ArrayDeque<Integer>();
        private int directRemaining;
        private int publishedCount;
        private int spiderSourcesScheduled;
        private boolean spiderRunning;

        RecommendationBatch(List<TVBoxConfig> configs, Callback<List<MediaEntry>> callback) {
            this.configs = configs;
            this.callback = callback;
            for (int i = 0; i < configs.size(); i++) {
                sourceItems.add(new ArrayList<MediaEntry>());
                fallbackCandidates.add(new ArrayList<TVBoxSite>());
            }
        }

        void start() {
            for (int i = 0; i < configs.size(); i++) {
                final int sourceIndex = i;
                final TVBoxConfig config = configs.get(i);
                List<TVBoxSite> direct = directRecommendationCandidates(config);
                fallbackCandidates.set(i, spiderRecommendationCandidates(config));
                if (direct.isEmpty()) {
                    fallbackCandidates.set(i, limitedRecommendationCandidates(config));
                    queueSpider(sourceIndex);
                    continue;
                }
                directRemaining++;
                loadRecommendationCandidate(config, direct, 0,
                        new Callback<TVBoxContentParser.Page>() {
                            public void onSuccess(TVBoxContentParser.Page page) {
                                if (page != null) {
                                    sourceItems.set(sourceIndex, page.items);
                                    publish();
                                }
                                completeDirect(sourceIndex);
                            }

                            public void onError(Exception error) {
                                completeDirect(sourceIndex);
                            }
                        });
            }
            runNextSpider();
        }

        private void completeDirect(int sourceIndex) {
            directRemaining--;
            if (sourceItems.get(sourceIndex).isEmpty()
                    && !fallbackCandidates.get(sourceIndex).isEmpty()) {
                queueSpider(sourceIndex);
            }
            runNextSpider();
        }

        private void queueSpider(int sourceIndex) {
            if (spiderSourcesScheduled >= MAX_RECOMMENDATION_SPIDER_SOURCES) return;
            spiderSourcesScheduled++;
            spiderQueue.add(Integer.valueOf(sourceIndex));
        }

        private void runNextSpider() {
            if (publishedCount >= MAX_RECOMMENDATION_ITEMS) {
                spiderQueue.clear();
                return;
            }
            if (spiderRunning || spiderQueue.isEmpty()) return;
            final int index = spiderQueue.remove().intValue();
            if (!sourceItems.get(index).isEmpty() || fallbackCandidates.get(index).isEmpty()) {
                runNextSpider();
                return;
            }
            spiderRunning = true;
            loadRecommendationCandidate(configs.get(index), fallbackCandidates.get(index), 0,
                    new Callback<TVBoxContentParser.Page>() {
                        public void onSuccess(TVBoxContentParser.Page page) {
                            if (page != null) {
                                sourceItems.set(index, page.items);
                                publish();
                            }
                            spiderRunning = false;
                            runNextSpider();
                        }

                        public void onError(Exception error) {
                            spiderRunning = false;
                            runNextSpider();
                        }
                    });
        }

        private void publish() {
            ArrayList<MediaEntry> result = new ArrayList<MediaEntry>();
            Set<String> seen = new HashSet<String>();
            for (int offset = 0; result.size() < MAX_RECOMMENDATION_ITEMS; offset++) {
                boolean added = false;
                for (List<MediaEntry> values : sourceItems) {
                    if (offset >= values.size()) continue;
                    MediaEntry item = values.get(offset);
                    if (item != null && seen.add(recommendationItemKey(item))) {
                        result.add(item);
                        added = true;
                        if (result.size() >= MAX_RECOMMENDATION_ITEMS) break;
                    }
                }
                if (!added) break;
            }
            publishedCount = result.size();
            postSuccess(callback, result);
        }
    }

    private void loadRecommendationSource(final List<TVBoxConfig> configs, final int index,
                                          final ArrayList<List<MediaEntry>> sourceItems,
                                          final Callback<List<MediaEntry>> callback) {
        if (index >= configs.size()) {
            ArrayList<MediaEntry> result = new ArrayList<MediaEntry>();
            Set<String> seen = new HashSet<String>();
            for (int offset = 0; result.size() < MAX_RECOMMENDATION_ITEMS; offset++) {
                boolean added = false;
                for (List<MediaEntry> values : sourceItems) {
                    if (offset >= values.size()) continue;
                    MediaEntry item = values.get(offset);
                    if (item != null && seen.add(recommendationItemKey(item))) {
                        result.add(item);
                        added = true;
                        if (result.size() >= MAX_RECOMMENDATION_ITEMS) break;
                    }
                }
                if (!added) break;
            }
            postSuccess(callback, result);
            return;
        }
        final TVBoxConfig config = configs.get(index);
        loadRecommendationCandidate(config, recommendationCandidates(config), 0,
                new Callback<TVBoxContentParser.Page>() {
                    public void onSuccess(TVBoxContentParser.Page page) {
                        sourceItems.add(page == null
                                ? new ArrayList<MediaEntry>() : page.items);
                        loadRecommendationSource(configs, index + 1, sourceItems, callback);
                    }

                    public void onError(Exception error) {
                        sourceItems.add(new ArrayList<MediaEntry>());
                        loadRecommendationSource(configs, index + 1, sourceItems, callback);
                    }
                });
    }

    private void loadRecommendationCandidate(final TVBoxConfig config,
                                             final List<TVBoxSite> candidates,
                                             final int index,
                                             final Callback<TVBoxContentParser.Page> callback) {
        if (index >= candidates.size()) {
            callback.onError(new IllegalStateException("No usable recommendation site"));
            return;
        }
        final TVBoxSite site = candidates.get(index);
        requestSite(config, site, new SpiderRequest() {
            public String run(SpiderEngine engine) throws Exception { return engine.home(site); }
            public String runLegacy() throws Exception { return LegacyBilibili.home(site); }
        }, homeCmsUrl(site), new Callback<String>() {
            public void onSuccess(String value) {
                try {
                    final TVBoxContentParser.Page page = stampSource(
                            TVBoxContentParser.parsePage(value, site.key, site.name), config);
                    if (!page.items.isEmpty()) {
                        callback.onSuccess(page);
                        return;
                    }
                    final Category category = firstCategory(page);
                    if (category == null) throw new IllegalStateException("Home list is empty");
                    String url = cmsUrl(site.api, "ac=" + cmsAction(site) + "&t="
                            + encode(category.id) + "&pg=1");
                    requestSite(config, site, new SpiderRequest() {
                        public String run(SpiderEngine engine) throws Exception {
                            return engine.category(site, category.id, 1);
                        }
                        public String runLegacy() throws Exception {
                            return LegacyBilibili.category(site, category.id, 1);
                        }
                    }, url, new Callback<String>() {
                        public void onSuccess(String categoryValue) {
                            try {
                                TVBoxContentParser.Page categoryPage = stampSource(
                                        TVBoxContentParser.parsePage(categoryValue, site.key, site.name), config);
                                if (categoryPage.items.isEmpty()) throw new IllegalStateException("Recommendation category is empty");
                                callback.onSuccess(categoryPage);
                            } catch (Exception error) {
                                loadRecommendationCandidate(config, candidates, index + 1, callback);
                            }
                        }

                        public void onError(Exception error) {
                            loadRecommendationCandidate(config, candidates, index + 1, callback);
                        }
                    });
                } catch (Exception error) {
                    loadRecommendationCandidate(config, candidates, index + 1, callback);
                }
            }

            public void onError(Exception error) {
                loadRecommendationCandidate(config, candidates, index + 1, callback);
            }
        });
    }

    private static List<TVBoxSite> recommendationCandidates(TVBoxConfig config) {
        ArrayList<TVBoxSite> result = new ArrayList<TVBoxSite>();
        for (TVBoxSite site : prioritizeHomeCandidates(config, "")) {
            if (Build.VERSION.SDK_INT > 0 && Build.VERSION.SDK_INT <= 16
                    && !LegacyBilibili.supports(config, site) && !isDirectCms(site)) continue;
            result.add(site);
        }
        return result;
    }

    private static List<TVBoxSite> limitedRecommendationCandidates(TVBoxConfig config) {
        List<TVBoxSite> candidates = recommendationCandidates(config);
        if (candidates.size() <= MAX_RECOMMENDATION_SPIDER_CANDIDATES) return candidates;
        return new ArrayList<TVBoxSite>(candidates.subList(0, MAX_RECOMMENDATION_SPIDER_CANDIDATES));
    }

    private static List<TVBoxSite> directRecommendationCandidates(TVBoxConfig config) {
        ArrayList<TVBoxSite> result = new ArrayList<TVBoxSite>();
        for (TVBoxSite site : prioritizeHomeCandidates(config, "")) {
            if (LegacyBilibili.supports(config, site) || isDirectCms(site)) result.add(site);
        }
        return result;
    }

    private static List<TVBoxSite> spiderRecommendationCandidates(TVBoxConfig config) {
        ArrayList<TVBoxSite> result = new ArrayList<TVBoxSite>();
        if (Build.VERSION.SDK_INT > 0 && Build.VERSION.SDK_INT <= 16) return result;
        for (TVBoxSite site : prioritizeHomeCandidates(config, "")) {
            if (!LegacyBilibili.supports(config, site) && !isDirectCms(site)) {
                result.add(site);
                if (result.size() >= MAX_RECOMMENDATION_SPIDER_CANDIDATES) break;
            }
        }
        return result;
    }

    private static String recommendationItemKey(MediaEntry item) {
        item.normalize();
        String identity = item.id.length() > 0
                ? item.id : item.name.trim().toLowerCase() + "\n" + item.pic;
        return item.sourceId + "\n" + item.siteKey + "\n" + identity;
    }

    public SearchHandle search(final String keyword, final Callback<TVBoxContentParser.Page> callback) {
        return search(keyword, "", callback);
    }

    public SearchHandle search(final String keyword, final String sourceId,
                               final Callback<TVBoxContentParser.Page> callback) {
        final SearchSession session = new SearchSession();
        try {
            List<TVBoxConfig> configs;
            if (sourceId == null || sourceId.trim().length() == 0) {
                configs = sources.searchConfigs();
            } else {
                TVBoxConfig config = sources.configById(sourceId);
                configs = config == null
                        ? Collections.<TVBoxConfig>emptyList()
                        : Collections.singletonList(config);
            }
            ArrayList<SearchTarget> targets = new ArrayList<SearchTarget>();
            for (TVBoxConfig config : configs) {
                String preferred = config.sourceId.equals(preferredHomeSourceId) ? preferredHomeSiteKey : "";
                List<TVBoxSite> candidates = searchCandidates(config, preferred);
                if (candidates.size() > MAX_SEARCH_CANDIDATES_PER_CONFIG) {
                    candidates = new ArrayList<TVBoxSite>(candidates.subList(
                            0, MAX_SEARCH_CANDIDATES_PER_CONFIG));
                }
                if (!candidates.isEmpty()) targets.add(new SearchTarget(config, candidates));
            }
            if (targets.isEmpty()) throw new IllegalStateException("请先同步至少一个包含可搜索站点的配置源");
            SearchCollector collector = new SearchCollector(targets.size(), callback, session);
            collector.start();
            for (int i = 0; i < targets.size(); i++) {
                searchTarget(targets.get(i), keyword, i, 0, false,
                        new TVBoxContentParser.Page(), null, collector);
            }
        } catch (Exception error) {
            if (!session.isCancelled()) callback.onError(error);
        }
        return session;
    }

    public void loadDetail(final MediaEntry entry, final Callback<MediaEntry> callback) {
        loadDetail(entry, true, callback);
    }

    private void loadDetail(final MediaEntry entry, final boolean allowAutomaticSource,
                            final Callback<MediaEntry> callback) {
        try {
            final TVBoxConfig config = requireConfig(entry);
            final TVBoxSite site = requireSite(config, entry.siteKey, entry.sourceId.length() > 0);
            if (allowAutomaticSource && panSiteKeys.contains(siteKeySignature(entry.sourceId, entry.siteKey))) {
                Log.i("ShijieTV", "已知网盘影源跳过：" + site.name + "，直接换源");
                loadAutomaticSourceDetail(entry, null, new Callback<MediaEntry>() {
                    public void onSuccess(MediaEntry value) { callback.onSuccess(value); }
                    public void onError(Exception error) { loadDetail(entry, false, callback); }
                });
                return;
            }
            String url = cmsUrl(site.api, "ac=" + cmsAction(site) + "&ids=" + encode(entry.id));
            requestSite(config, site, new SpiderRequest() {
                public String run(SpiderEngine engine) throws Exception { return engine.detail(site, entry.id); }
                public String runLegacy() throws Exception { return LegacyBilibili.detail(site, entry.id); }
            }, url, new Callback<String>() {
                public void onSuccess(String value) {
                    try {
                        MediaEntry detail = stampSource(TVBoxContentParser.parseDetail(value, site.key, site.name), config);
                        detail.legacySource = entry.legacySource;
                        if (!allowAutomaticSource || detailPlayableHere(detail)) {
                            callback.onSuccess(detail);
                        } else {
                            loadAutomaticSourceDetail(entry, detail, callback);
                        }
                    }
                    catch (final Exception error) {
                        if (allowAutomaticSource) {
                            loadAutomaticSourceDetail(entry, null, new Callback<MediaEntry>() {
                                public void onSuccess(MediaEntry value) { callback.onSuccess(value); }
                                public void onError(Exception ignored) { callback.onError(error); }
                            });
                        } else {
                            callback.onError(error);
                        }
                    }
                }
                public void onError(final Exception error) {
                    if (allowAutomaticSource) {
                        loadAutomaticSourceDetail(entry, null, new Callback<MediaEntry>() {
                            public void onSuccess(MediaEntry value) { callback.onSuccess(value); }
                            public void onError(Exception ignored) { callback.onError(error); }
                        });
                    } else {
                        callback.onError(error);
                    }
                }
            });
        } catch (Exception error) { callback.onError(error); }
    }

    private void loadAutomaticSourceDetail(final MediaEntry original, final MediaEntry fallback,
                                           final Callback<MediaEntry> callback) {
        loadAutomaticSourceDetail(original, fallback, AUTOMATIC_MIN_HEADROOM, true, callback);
    }

    private void loadAutomaticSourceDetail(final MediaEntry original, final MediaEntry fallback,
                                           int requiredHeadroom, boolean allowSlowFallback,
                                           final Callback<MediaEntry> callback) {
        if (original.name == null || original.name.trim().length() == 0) {
            if (fallback != null) callback.onSuccess(fallback);
            else callback.onError(new IllegalStateException("影片名称为空，无法自动获取片源"));
            return;
        }
        try {
            final TVBoxConfig config = requireConfig(original);
            List<TVBoxSite> ordered = new ArrayList<TVBoxSite>();
            TVBoxSite remembered = null;
            String rememberedKey = autoSwitchSiteKeys.get(original.sourceId);
            if (rememberedKey == null || rememberedKey.length() == 0) {
                rememberedKey = sources.autoSwitchSite(original.sourceId);
            }
            for (TVBoxSite site : searchCandidates(config, "")) {
                if (site == null || site.key.equals(original.siteKey)) continue;
                if (panSiteKeys.contains(siteKeySignature(original.sourceId, site.key))) continue;
                if (rememberedKey != null && site.key.equals(rememberedKey)) { remembered = site; continue; }
                ordered.add(site);
                if (ordered.size() >= MAX_AUTOMATIC_SOURCE_SITES) break;
            }
            if (remembered != null) ordered.add(0, remembered);
            if (ordered.isEmpty()) {
                if (fallback != null) callback.onSuccess(fallback);
                else callback.onError(new IllegalStateException("没有可用于自动获取片源的站点"));
                return;
            }
            loadAutomaticFromSites(config, original, fallback, ordered,
                    requiredHeadroom, allowSlowFallback, callback);
        } catch (Exception error) {
            if (fallback != null) callback.onSuccess(fallback);
            else callback.onError(error);
        }
    }

    /**
     * 换源时同时试几个站点（默认 4 个）：搜到同名片 → 取详情 → 地址能直连就立刻用。
     * 谁先成功用谁，其余结果丢弃，避免一串死站/超时把用户晾在那里。
     */
    private void loadAutomaticFromSites(final TVBoxConfig config, final MediaEntry original,
                                        final MediaEntry fallback, final List<TVBoxSite> sites,
                                        final int requiredHeadroom, final boolean allowSlowFallback,
                                        final Callback<MediaEntry> callback) {
        final int parallel = Math.min(4, sites.size());
        final java.util.concurrent.atomic.AtomicInteger cursor = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicInteger running = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicBoolean settled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable[] pump = new Runnable[1];
        // 医生比谁家"喂得动"：速度够快的立刻用；都不够快就留最快的兜底，不至于全盘落空。
        final MediaEntry[] bestDetail = new MediaEntry[]{null};
        final int[] bestScore = new int[]{0};

        final Runnable finishAll = new Runnable() {
            public void run() {
                if (!settled.compareAndSet(false, true)) return;
                if (bestDetail[0] != null && (allowSlowFallback || bestScore[0] >= requiredHeadroom)) {
                    Log.i("ShijieTV", "换源改用余量最好的线路：" + bestDetail[0].siteName
                            + "（余量 " + bestScore[0] + "%）");
                    rememberAutoSwitch(original, bestDetail[0]);
                    callback.onSuccess(bestDetail[0]);
                    return;
                }
                if (allowSlowFallback && fallback != null) callback.onSuccess(fallback);
                else callback.onError(new IllegalStateException("没有带宽更宽松的片源，保持当前线路"));
            }
        };

        pump[0] = new Runnable() {
            public void run() {
                while (!settled.get() && running.get() < parallel && cursor.get() < sites.size()) {
                    final TVBoxSite site = sites.get(cursor.getAndIncrement());
                    running.incrementAndGet();
                    searchSite(config, site, original.name, new SearchSession(), new Callback<TVBoxContentParser.Page>() {
                        public void onSuccess(TVBoxContentParser.Page page) {
                            final MediaEntry candidate = firstAutomaticCandidate(original, page);
                            Log.i("ShijieTV", "自动换源试站：" + site.name + " 结果 "
                                    + (page == null ? 0 : page.items.size()) + " 条，命中 "
                                    + (candidate == null ? "无" : candidate.name));
                            if (candidate == null) { running.decrementAndGet(); pump[0].run(); return; }
                            loadDetail(candidate, false, new Callback<MediaEntry>() {
                                public void onSuccess(final MediaEntry detail) {
                                    if (!detailPlayableHere(detail)) {
                                        running.decrementAndGet();
                                        pump[0].run();
                                        return;
                                    }
                                    String probe = probeUrlOf(detail);
                                    if (probe == null) { acceptDetail(detail, settled, original, callback); return; }
                                    Log.i("ShijieTV", "换源体检：" + detail.siteName);
                                    probeStream(probe, new Callback<Integer>() {
                                        public void onSuccess(Integer score) {
                                            int headroom = score == null ? 0 : score.intValue();
                                            if (headroom >= requiredHeadroom) {
                                                acceptDetail(detail, settled, original, callback);
                                                return;
                                            }
                                            if (headroom > bestScore[0]) {
                                                bestScore[0] = headroom;
                                                bestDetail[0] = detail;
                                            }
                                            if (headroom > 0) {
                                                Log.i("ShijieTV", "换源暂存（余量 " + headroom + "%）：" + detail.siteName);
                                            } else {
                                                Log.w("ShijieTV", "换源跳过（分段不可用）：" + detail.siteName);
                                            }
                                            running.decrementAndGet();
                                            pump[0].run();
                                        }

                                        public void onError(Exception error) {
                                            running.decrementAndGet();
                                            pump[0].run();
                                        }
                                    });
                                }

                                public void onError(Exception error) { running.decrementAndGet(); pump[0].run(); }
                            });
                        }

                        public void onError(Exception error) {
                            Log.w("ShijieTV", "自动换源试站：" + site.name + " 搜索失败 " + error.getMessage());
                            running.decrementAndGet();
                            pump[0].run();
                        }
                    });
                }
                if (!settled.get() && cursor.get() >= sites.size() && running.get() == 0) finishAll.run();
            }
        };
        pump[0].run();
    }

    private void acceptDetail(MediaEntry detail,
                              java.util.concurrent.atomic.AtomicBoolean settled,
                              MediaEntry original,
                              Callback<MediaEntry> callback) {
        if (!settled.compareAndSet(false, true)) return;
        Log.i("ShijieTV", "自动换源成功：" + detail.siteName);
        rememberAutoSwitch(original, detail);
        callback.onSuccess(detail);
    }

    private void rememberAutoSwitch(MediaEntry original, MediaEntry detail) {
        if (original == null || detail == null) return;
        if (original.sourceId == null || detail.siteKey == null) return;
        autoSwitchSiteKeys.put(original.sourceId, detail.siteKey);
        try { sources.setAutoSwitchSite(original.sourceId, detail.siteKey); } catch (Exception ignored) { }
    }

    private static MediaEntry firstAutomaticCandidate(MediaEntry original, TVBoxContentParser.Page page) {
        if (page == null) return null;
        for (MediaEntry candidate : page.items) {
            if (candidate == null || !isAutomaticSourceMatch(original, candidate)) continue;
            if (sameMediaSource(original, candidate)) continue;
            return candidate;
        }
        return null;
    }

    private static boolean sameMediaSource(MediaEntry first, MediaEntry second) {
        return first.sourceId.equals(second.sourceId)
                && first.siteKey.equals(second.siteKey)
                && first.id.equals(second.id);
    }

    public static boolean hasPlayableEpisodes(MediaEntry entry) {
        return entry != null && !TVBoxContentParser.parseLines(entry).isEmpty();
    }

    static boolean isAutomaticSourceMatch(MediaEntry first, MediaEntry second) {
        if (first == null || second == null) return false;
        String left = normalizedTitle(first.name);
        String right = normalizedTitle(second.name);
        return left.length() > 0 && left.equals(right);
    }

    private static String normalizedTitle(String value) {
        if (value == null) return "";
        String lower = value.trim().toLowerCase(java.util.Locale.US);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c) || c >= 0x2E80) result.append(c);
        }
        return result.toString();
    }

    /** 播放地址可能是相对路径，按站点接口地址补全，否则 ExoPlayer 只会报 unknown-host。 */
    static String absolutizeUrl(String url, String base) {
        if (url == null) return "";
        String value = url.trim();
        if (value.length() == 0) return value;
        if (value.startsWith("http://") || value.startsWith("https://")
                || value.startsWith("rtmp://") || value.startsWith("rtsp://")
                || value.startsWith("data:") || value.startsWith("file:")) return value;
        if (value.startsWith("//")) return "https:" + value;
        if (base == null || base.length() == 0) return value;
        try {
            return new java.net.URI(base).resolve(value).toString();
        } catch (Exception error) {
            return value;
        }
    }

    /**
     * 换源前的“体检”：拉一遍播放列表，算出这条线路需要多少码率，再真下第一个分段量实际速度，
     * 返回“带宽余量”（百分比：120 表示实测速度是需要的 1.2 倍；0 表示不可用）。
     * 这样能挡掉两类坑：分段其实是几百字节 HTML 报错页的假线路，以及速度根本喂不满的慢线路——
     * 否则换了源照样一直缓冲。
     * 注意：很多线路是 AES-128 加密的，分段字节是密文，不能靠首字节判断，只能挡 HTML。
     */
    void probeStream(final String url, final Callback<Integer> callback) {
        probeExecutor.execute(new Runnable() {
            public void run() {
                int score = 0;
                try {
                    score = probeStreamBlocking(url);
                } catch (Throwable error) {
                    Log.w("ShijieTV", "线路体检失败 " + url + " : " + error.getMessage());
                }
                final int result = score;
                main.post(new Runnable() {
                    public void run() { callback.onSuccess(result); }
                });
            }
        });
    }

    private int probeStreamBlocking(String url) throws Exception {
        if (!isDirectStreamUrl(url)) return 0;
        String lower = url.toLowerCase(java.util.Locale.US);
        long start = System.currentTimeMillis();
        if (!lower.contains(".m3u8")) {
            // 直链视频拿不到码率，只能确认能下，按“够用”处理。
            byte[] head = readBytes(url, 512 * 1024, 0, 8000);
            if (head == null || head.length < 4096) return 0;
            return AUTOMATIC_MIN_HEADROOM;
        }
        byte[] playlistBytes = readBytes(url, 512 * 1024, 0, 8000);
        if (playlistBytes == null || playlistBytes.length == 0) return 0;
        String playlist = new String(playlistBytes, "UTF-8");
        if (!playlist.contains("#EXTM3U")) return 0;
        java.util.List<String> segments = new java.util.ArrayList<String>();
        java.util.List<Double> durations = new java.util.ArrayList<Double>();
        double pendingDuration = 0;
        for (String raw : playlist.split("\n")) {
            String line = raw.trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#EXTINF:")) {
                try {
                    String value = line.substring(8);
                    int comma = value.indexOf(',');
                    if (comma > 0) value = value.substring(0, comma);
                    pendingDuration = Double.parseDouble(value.trim());
                } catch (Exception ignored) { }
                continue;
            }
            if (line.startsWith("#")) continue;
            segments.add(line);
            durations.add(pendingDuration > 0 ? pendingDuration : 4d);
            pendingDuration = 0;
        }
        if (segments.isEmpty()) {
            // 主播放列表：多码率清单，播放器自己会挑，按“够用”处理。
            return playlist.contains("#EXT-X-STREAM-INF") ? AUTOMATIC_MIN_HEADROOM : 0;
        }
        // 先估算这条线路需要多少码率（用小范围请求拿分段真实体积，几乎不耗流量）。
        long needBits = 0;
        double needSeconds = 0;
        int sampled = Math.min(3, segments.size());
        for (int i = 0; i < sampled; i++) {
            long size = contentLength(absolutizeUrl(segments.get(i), url), 6000);
            if (size > 0) {
                needBits += size * 8;
                needSeconds += durations.get(i);
            }
        }
        long needKbps = needSeconds > 0 ? (long) (needBits / needSeconds / 1000) : 0;
        String segment = absolutizeUrl(segments.get(0), url);
        long segStart = System.currentTimeMillis();
        byte[] head = readBytes(segment, 3 * 1024 * 1024, 0, 15000);
        long elapsed = Math.max(1, System.currentTimeMillis() - segStart);
        if (head == null || head.length < 8 * 1024) {
            Log.w("ShijieTV", "线路体检不过：分段只有 " + (head == null ? 0 : head.length) + " 字节 " + url);
            return 0;
        }
        if (looksLikeHtml(head)) {
            Log.w("ShijieTV", "线路体检不过：分段是网页不是视频 " + url);
            return 0;
        }
        long speedKbps = head.length / 1024 * 1000 / elapsed * 8;
        int headroom = needKbps > 0 ? (int) (speedKbps * 100 / needKbps) : AUTOMATIC_MIN_HEADROOM;
        Log.i("ShijieTV", "线路体检：下载 " + (head.length / 1024) + "KB/" + elapsed + "ms ≈ " + speedKbps
                + "kbps，需要 " + needKbps + "kbps，余量 " + headroom + "% " + url);
        return headroom;
    }

    /** 用 Range 请求只读响应头，拿到分段真实大小，用来算码率，几乎不耗流量。 */
    private static long contentLength(String url, int timeoutMs) {
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "ShijieTV/probe");
            connection.setRequestProperty("Range", "bytes=0-1");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 400) return 0;
            String range = connection.getHeaderField("Content-Range");
            if (range != null) {
                int slash = range.lastIndexOf('/');
                if (slash > 0) {
                    try { return Long.parseLong(range.substring(slash + 1).trim()); } catch (Exception ignored) { }
                }
            }
            long length = connection.getContentLength();
            return length > 0 ? length : 0;
        } catch (Exception error) {
            return 0;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean looksLikeHtml(byte[] data) {
        int limit = Math.min(data.length, 512);
        StringBuilder head = new StringBuilder(limit);
        for (int i = 0; i < limit; i++) {
            int c = data[i] & 0xFF;
            if (c == 0) return false;
            head.append((char) c);
        }
        String text = head.toString().toLowerCase(java.util.Locale.US).trim();
        return text.startsWith("<") || text.contains("<!doctype") || text.contains("<html");
    }

    private static byte[] readBytes(String url, int maxBytes, int offset, int timeoutMs) {
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "ShijieTV/probe");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 400) return null;
            java.io.InputStream input = connection.getInputStream();
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream(16384);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                int room = maxBytes - output.size();
                if (room <= 0) break;
                output.write(buffer, 0, Math.min(read, room));
            }
            input.close();
            return output.toByteArray();
        } catch (Exception error) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** 播放卡顿时的换源入口：先量当前线路余量，只换到明显更宽松的站，找不到就老实保持不动。 */
    public void findFasterAlternative(final MediaEntry entry, final String currentUrl,
                                      final Callback<MediaEntry> callback) {
        if (entry == null) { callback.onError(new IllegalStateException("没有正在播放的内容")); return; }
        probeStream(currentUrl, new Callback<Integer>() {
            public void onSuccess(Integer value) {
                int current = value == null ? 0 : value.intValue();
                int required = current <= 0 ? AUTOMATIC_MIN_HEADROOM : Math.min(600, current + 40);
                Log.i("ShijieTV", "当前线路余量 " + current + "%，换源门槛 " + required + "%");
                loadAutomaticSourceDetail(entry, null, required, false, callback);
            }

            public void onError(Exception error) { callback.onError(error); }
        });
    }

    /** 取详情里首选线路的首集地址，用于换源前体检。 */
    private static String probeUrlOf(MediaEntry detail) {
        List<PlayLine> lines = TVBoxContentParser.parseLines(detail);
        PlayLine line = TVBoxContentParser.preferredLine(lines);
        if (line == null || line.episodes.isEmpty()) return null;
        String id = line.episodes.get(0).id;
        if (!isDirectStreamUrl(id)) return null;
        return id;
    }

    /** 能否直接交给播放器：网盘/解析类标识（如 PAN1-xxx）不是流地址，硬塞进去只会 unknown-host。 */
    static boolean isDirectStreamUrl(String url) {
        if (url == null) return false;
        String value = url.trim().toLowerCase(java.util.Locale.US);
        return value.startsWith("http://") || value.startsWith("https://")
                || value.startsWith("rtmp://") || value.startsWith("rtsp://")
                || value.startsWith("data:");
    }

    /**
     * 详情是否真的能播：
     * 直连 CMS 站点（type!=3）如果整条线路的“地址”都不是 http 流（典型是 PAN1- 这类网盘标识），
     * 说明它需要网盘/专用解析，交给 ExoPlayer 必然 Source error，此时应判定为不可播并自动换源。
     */
    private boolean detailPlayableHere(MediaEntry detail) {
        if (!hasPlayableEpisodes(detail)) return false;
        TVBoxSite site = null;
        try {
            TVBoxConfig config = requireConfig(detail);
            site = requireSite(config, detail.siteKey, detail.sourceId.length() > 0);
        } catch (Exception ignored) {
            return true;
        }
        if (!isDirectCms(site)) return true;
        for (PlayLine line : TVBoxContentParser.parseLines(detail)) {
            if (line == null) continue;
            for (Episode episode : line.episodes) {
                if (episode != null && isDirectStreamUrl(episode.id)) return true;
            }
        }
        panSiteKeys.add(siteKeySignature(detail.sourceId, detail.siteKey));
        Log.i("ShijieTV", "详情不可直连播放：" + detail.siteName + " flag=" + detail.playFrom
                + " 首集=" + firstEpisodeId(detail) + "，自动换源");
        return false;
    }

    private static String siteKeySignature(String sourceId, String siteKey) {
        return (sourceId == null ? "" : sourceId) + "|" + (siteKey == null ? "" : siteKey);
    }

    private static String firstEpisodeId(MediaEntry entry) {
        List<PlayLine> lines = TVBoxContentParser.parseLines(entry);
        if (lines.isEmpty() || lines.get(0).episodes.isEmpty()) return "";
        String id = lines.get(0).episodes.get(0).id;
        return id == null ? "" : (id.length() > 60 ? id.substring(0, 60) + "…" : id);
    }

    public void resolvePlayer(final MediaEntry entry, final String flag, final String episodeId, final Callback<PlayResult> callback) {
        try {
            if (PLAYLIST_VOD_SITE_KEY.equals(entry.siteKey)) {
                PlayResult direct = new PlayResult();
                direct.url = episodeId;
                direct.headers.putAll(entry.headers);
                callback.onSuccess(direct);
                return;
            }
            final TVBoxConfig config = requireConfig(entry);
            final TVBoxSite site = requireSite(config, entry.siteKey, entry.sourceId.length() > 0);
            if (LegacyBilibili.supports(config, site)) {
                executor.execute(new Runnable() {
                    public void run() {
                        try { postSuccess(callback, parsePlayResult(LegacyBilibili.player(episodeId), episodeId)); }
                        catch (Exception error) {
                            Log.e("ShijieTV", "Legacy Bilibili player resolution failed", error);
                            postError(callback, error);
                        }
                    }
                });
                return;
            }
            if (site.type != 3 && !site.api.startsWith("csp_")) {
                if (!isDirectStreamUrl(episodeId)) {
                    Log.e("ShijieTV", "非直连播放地址：" + episodeId);
                    callback.onError(new IllegalStateException("该影源是网盘/解析链接，本机无法直接播放"));
                    return;
                }
                PlayResult direct = new PlayResult();
                direct.url = absolutizeUrl(episodeId, site.api);
                callback.onSuccess(direct);
                return;
            }
            ensureSpider(config, new Callback<SpiderEngine>() {
                public void onSuccess(final SpiderEngine engine) {
                    executor.execute(new Runnable() {
                        public void run() {
                            try {
                                String json = engine.player(site, flag, episodeId, config.flags);
                                final PlayResult result = parsePlayResult(json, episodeId);
                                if (result.parse == 1) resolveParser(config, result, callback);
                                else postSuccess(callback, result);
                            } catch (Throwable error) {
                                postError(callback, SpiderEngine.asException("Spider 播放解析失败", error));
                            }
                        }
                    });
                }
                public void onError(Exception error) { callback.onError(error); }
            });
        } catch (Exception error) { callback.onError(error); }
    }

    private Callback<String> parsePageCallback(final TVBoxConfig config, final TVBoxSite site,
                                               final Callback<TVBoxContentParser.Page> callback) {
        return new Callback<String>() {
            public void onSuccess(String value) {
                try { callback.onSuccess(stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config)); }
                catch (Exception error) { callback.onError(error); }
            }
            public void onError(Exception error) { callback.onError(error); }
        };
    }

    static List<TVBoxSite> searchCandidates(TVBoxConfig config, String preferredSiteKey) {
        ArrayList<TVBoxSite> result = new ArrayList<TVBoxSite>();
        Set<String> signatures = new HashSet<String>();
        addSearchCandidate(result, signatures, config.findSite(preferredSiteKey));
        addSearchCandidate(result, signatures, findSiteByApi(config, verifiedSearchApi(config.sourceUrl)));
        addSearchCandidate(result, signatures, findSiteByApi(config, verifiedDirectApi(config.sourceUrl)));
        for (TVBoxSite site : config.sites) if (isDirectCms(site)) addSearchCandidate(result, signatures, site);
        for (TVBoxSite site : config.sites) if (site.quickSearch) addSearchCandidate(result, signatures, site);
        for (TVBoxSite site : config.sites) addSearchCandidate(result, signatures, site);
        return result;
    }

    private static void addSearchCandidate(List<TVBoxSite> result, Set<String> signatures, TVBoxSite site) {
        if (site == null || !site.searchable || site.api == null || site.api.trim().length() == 0) return;
        // Android 4.1/Dalvik cannot safely load multiple third-party Spider DEX files
        // in one process. Keep all direct CMS sources searchable and skip only the
        // dynamic Spider candidates on this legacy device.
        if (Build.VERSION.SDK_INT > 0 && Build.VERSION.SDK_INT <= 16
                && (site.type == 3 || site.api.startsWith("csp_"))) return;
        String signature = site.api + "\n" + site.extString();
        if (signatures.add(signature)) result.add(site);
    }

    private void searchTarget(final SearchTarget target, final String keyword, final int targetIndex,
                              final int candidateIndex, final boolean hadSuccessfulResponse,
                              final TVBoxContentParser.Page emptyPage, final Exception previousError,
                              final SearchCollector collector) {
        if (collector.isFinished()) return;
        if (candidateIndex >= target.candidates.size()) {
            collector.complete(targetIndex,
                    emptyPage == null ? new TVBoxContentParser.Page() : emptyPage,
                    hadSuccessfulResponse, previousError);
            return;
        }
        final TVBoxSite site = target.candidates.get(candidateIndex);
        searchSite(target.config, site, keyword, collector.session, new Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                if (emptyPage != null) emptyPage.items.addAll(page.items);
                // A successful source is enough for this configuration. Lower-priority
                // sites are fallbacks, and querying all of them serially makes search
                // latency grow with the number of configured sites.
                if (page != null && !page.items.isEmpty()) {
                    collector.complete(targetIndex, emptyPage, true, previousError);
                    return;
                }
                searchTarget(target, keyword, targetIndex, candidateIndex + 1, true, emptyPage,
                        previousError, collector);
            }

            public void onError(Exception error) {
                Log.w("ShijieTV", "搜索站点失败 " + target.config.sourceName + " / " + site.name, error);
                searchTarget(target, keyword, targetIndex, candidateIndex + 1,
                        hadSuccessfulResponse, emptyPage, error, collector);
            }
        });
    }

    private void searchSite(final TVBoxConfig config, final TVBoxSite site, final String keyword,
                            final SearchSession session,
                            final Callback<TVBoxContentParser.Page> callback) {
        final boolean[] completed = new boolean[]{false};
        final HttpClient.Cancellable[] cancellation = new HttpClient.Cancellable[1];
        final Runnable timeout = new Runnable() {
            public void run() {
                if (completed[0]) return;
                completed[0] = true;
                if (cancellation[0] != null) cancellation[0].cancel();
                callback.onError(new IllegalStateException(site.name + " 搜索超时"));
            }
        };
        main.postDelayed(timeout, SEARCH_TOTAL_TIMEOUT_MS);
        String url = cmsUrl(site.api, "ac=" + cmsAction(site) + "&wd=" + encode(keyword));
        cancellation[0] = requestSearchSite(config, site, new SpiderRequest() {
            public String run(SpiderEngine engine) throws Exception { return engine.search(site, keyword); }
            public String runLegacy() throws Exception { return LegacyBilibili.search(site, keyword); }
        }, url, completed, session, new Runnable() {
            public void run() {
                if (completed[0]) return;
                main.removeCallbacks(timeout);
                main.postDelayed(timeout, SEARCH_SITE_TIMEOUT_MS);
            }
        }, new Callback<String>() {
            public void onSuccess(String value) {
                if (completed[0]) return;
                completed[0] = true;
                main.removeCallbacks(timeout);
                try {
                    callback.onSuccess(stampSource(TVBoxContentParser.parsePage(value, site.key, site.name), config));
                } catch (Exception error) { callback.onError(error); }
            }

            public void onError(Exception error) {
                if (completed[0]) return;
                completed[0] = true;
                main.removeCallbacks(timeout);
                callback.onError(error);
            }
        });
        session.add(new HttpClient.Cancellable() {
            public void cancel() {
                if (completed[0]) return;
                completed[0] = true;
                main.removeCallbacks(timeout);
                if (cancellation[0] != null) cancellation[0].cancel();
            }
        });
    }

    private HttpClient.Cancellable requestSearchSite(final TVBoxConfig config, final TVBoxSite site,
                                                     final SpiderRequest spiderRequest, final String cmsUrl,
                                                     final boolean[] requestDone, final SearchSession session,
                                                     final Runnable onStarted,
                                                     final Callback<String> callback) {
        final SearchCancellation cancellation = new SearchCancellation();
        boolean serialized = LegacyBilibili.supports(config, site)
                || site.type == 3 || site.api.startsWith("csp_");
        if (!serialized) {
            onStarted.run();
            requestDirectSearch(site, cmsUrl, requestDone, cancellation, callback);
            return cancellation;
        }
        SerializedSearchTask task = new SerializedSearchTask(config, site, spiderRequest, cmsUrl,
                requestDone, session, onStarted, callback);
        cancellation.set(task);
        spiderSearchQueue.add(task);
        runNextSpiderSearch();
        return cancellation;
    }

    private void requestDirectSearch(final TVBoxSite site, final String url, final boolean[] requestDone,
                                     final SearchCancellation cancellation, final Callback<String> callback) {
        cancellation.set(HttpClient.getSearchStringCancellable(url, Collections.<String, String>emptyMap(),
                new HttpClient.Callback<String>() {
                    public void onSuccess(String value) {
                        if (!requestDone[0]) callback.onSuccess(value);
                    }

                    public void onError(Exception error) {
                        if (requestDone[0] || cancellation.isCancelled()) return;
                        if (Build.VERSION.SDK_INT <= 16 && isDirectCms(site) && url.startsWith("https://")) {
                            requestDirectSearch(site, "http://" + url.substring(8), requestDone,
                                    cancellation, callback);
                        } else {
                            callback.onError(error);
                        }
                    }
                }));
    }

    private void runNextSpiderSearch() {
        if (spiderSearchRunning || spiderSearchQueue.isEmpty()) return;
        spiderSearchRunning = true;
        spiderSearchQueue.remove().run();
    }

    private void finishSpiderSearch() {
        spiderSearchRunning = false;
        runNextSpiderSearch();
    }

    private void resetSearchExecutor() {
        ExecutorService stalled = searchExecutor;
        searchExecutor = Executors.newSingleThreadExecutor();
        stalled.shutdownNow();
    }

    static TVBoxContentParser.Page mergeSearchPages(List<TVBoxContentParser.Page> pages) {
        TVBoxContentParser.Page result = new TVBoxContentParser.Page();
        Set<String> seen = new HashSet<String>();
        for (TVBoxContentParser.Page page : pages) {
            if (page == null) continue;
            int added = 0;
            for (MediaEntry item : page.items) {
                if (item == null) continue;
                item.normalize();
                if (added >= MAX_SEARCH_ITEMS_PER_SOURCE || result.items.size() >= MAX_SEARCH_ITEMS) break;
                if (seen.add(searchItemKey(item))) {
                    result.items.add(item);
                    added++;
                }
            }
            if (result.items.size() >= MAX_SEARCH_ITEMS) break;
        }
        return result;
    }

    static String searchItemKey(MediaEntry item) {
        String identity = item.id.length() > 0 ? item.id : item.name.trim().toLowerCase() + "\n" + item.pic;
        return item.sourceId + "\n" + item.siteKey + "\n" + identity;
    }

    private static TVBoxContentParser.Page stampSource(TVBoxContentParser.Page page, TVBoxConfig config) {
        for (MediaEntry item : page.items) stampSource(item, config);
        return page;
    }

    private static MediaEntry stampSource(MediaEntry item, TVBoxConfig config) {
        if (item == null) return null;
        item.normalize();
        item.sourceId = config.sourceId;
        item.sourceName = config.sourceName;
        item.normalize();
        return item;
    }

    private static final class SearchTarget {
        final TVBoxConfig config;
        final List<TVBoxSite> candidates;

        SearchTarget(TVBoxConfig config, List<TVBoxSite> candidates) {
            this.config = config;
            this.candidates = candidates;
        }
    }

    private static final class SearchCancellation implements HttpClient.Cancellable {
        private HttpClient.Cancellable current;
        private boolean cancelled;

        public void cancel() {
            cancelled = true;
            if (current != null) current.cancel();
        }

        void set(HttpClient.Cancellable value) {
            current = value;
            if (cancelled && current != null) current.cancel();
        }

        boolean isCancelled() { return cancelled; }
    }

    private final class SerializedSearchTask implements Runnable, HttpClient.Cancellable {
        private final TVBoxConfig config;
        private final TVBoxSite site;
        private final SpiderRequest request;
        private final String cmsUrl;
        private final boolean[] requestDone;
        private final SearchSession session;
        private final Runnable onStarted;
        private final Callback<String> callback;
        private Runnable watchdog;
        private boolean started;
        private boolean released;
        private boolean cancelled;

        SerializedSearchTask(TVBoxConfig config, TVBoxSite site, SpiderRequest request, String cmsUrl,
                             boolean[] requestDone, SearchSession session, Runnable onStarted,
                             Callback<String> callback) {
            this.config = config;
            this.site = site;
            this.request = request;
            this.cmsUrl = cmsUrl;
            this.requestDone = requestDone;
            this.session = session;
            this.onStarted = onStarted;
            this.callback = callback;
        }

        public void run() {
            started = true;
            if (cancelled || requestDone[0] || session.isCancelled()) {
                release(false);
                return;
            }
            onStarted.run();
            watchdog = new Runnable() {
                public void run() {
                    if (released) return;
                    requestDone[0] = true;
                    release(true);
                    if (!cancelled) callback.onError(new IllegalStateException(site.name + " Spider 搜索超时"));
                }
            };
            main.postDelayed(watchdog, SEARCH_SITE_TIMEOUT_MS);
            requestSite(config, site, request, cmsUrl, new Callback<String>() {
                public void onSuccess(String value) {
                    if (released) return;
                    release(false);
                    callback.onSuccess(value);
                }

                public void onError(Exception error) {
                    if (released) return;
                    release(false);
                    callback.onError(error);
                }
            }, searchExecutor);
        }

        public void cancel() {
            if (cancelled) return;
            cancelled = true;
            requestDone[0] = true;
            if (started && !released) release(true);
        }

        private void release(boolean resetExecutor) {
            if (released) return;
            released = true;
            if (watchdog != null) main.removeCallbacks(watchdog);
            if (resetExecutor) resetSearchExecutor();
            finishSpiderSearch();
        }
    }

    private static final class SearchSession implements SearchHandle {
        private final List<HttpClient.Cancellable> requests = new ArrayList<HttpClient.Cancellable>();
        private boolean cancelled;

        public void cancel() {
            if (cancelled) return;
            cancelled = true;
            for (HttpClient.Cancellable request : requests) request.cancel();
            requests.clear();
        }

        void add(HttpClient.Cancellable request) {
            if (request == null) return;
            if (cancelled) request.cancel();
            else requests.add(request);
        }

        boolean isCancelled() { return cancelled; }
    }

    private final class SearchCollector {
        private final TVBoxContentParser.Page[] pages;
        private final boolean[] completed;
        private final boolean[] successful;
        private final Callback<TVBoxContentParser.Page> callback;
        private final SearchSession session;
        private int remaining;
        private Exception firstError;
        private boolean finished;
        private final Runnable timeout = new Runnable() {
            public void run() { finish(); }
        };

        SearchCollector(int count, Callback<TVBoxContentParser.Page> callback, SearchSession session) {
            pages = new TVBoxContentParser.Page[count];
            completed = new boolean[count];
            successful = new boolean[count];
            remaining = count;
            this.callback = callback;
            this.session = session;
            session.add(new HttpClient.Cancellable() {
                public void cancel() {
                    finished = true;
                    main.removeCallbacks(timeout);
                }
            });
        }

        void start() { main.postDelayed(timeout, SEARCH_TOTAL_TIMEOUT_MS); }

        boolean isFinished() { return finished || session.isCancelled(); }

        void complete(int index, TVBoxContentParser.Page page, boolean wasSuccessful, Exception error) {
            if (finished || completed[index]) return;
            completed[index] = true;
            successful[index] = wasSuccessful;
            pages[index] = page;
            if (firstError == null && error != null) firstError = error;
            remaining--;
            if (remaining == 0 || hasEnoughResults()) finish();
        }

        private boolean hasEnoughResults() {
            ArrayList<TVBoxContentParser.Page> values = new ArrayList<TVBoxContentParser.Page>();
            for (TVBoxContentParser.Page page : pages) if (page != null) values.add(page);
            return mergeSearchPages(values).items.size() >= MAX_SEARCH_ITEMS;
        }

        private void finish() {
            if (finished) return;
            finished = true;
            main.removeCallbacks(timeout);
            if (session.isCancelled()) return;
            ArrayList<TVBoxContentParser.Page> values = new ArrayList<TVBoxContentParser.Page>();
            int failed = 0;
            boolean anySuccessful = false;
            for (int i = 0; i < pages.length; i++) {
                if (pages[i] != null) values.add(pages[i]);
                if (successful[i]) anySuccessful = true;
                else failed++;
            }
            TVBoxContentParser.Page merged = mergeSearchPages(values);
            merged.searchedSources = pages.length;
            merged.failedSources = failed;
            if (anySuccessful) {
                callback.onSuccess(merged);
            } else {
                String detail = firstError == null ? "搜索超时" : firstError.getMessage();
                callback.onError(new IllegalStateException("多个配置源均搜索失败：" + detail, firstError));
            }
        }
    }

    private interface SpiderRequest {
        String run(SpiderEngine engine) throws Exception;
        String runLegacy() throws Exception;
    }

    private void requestSite(final TVBoxConfig config, final TVBoxSite site, final SpiderRequest spiderRequest, String cmsUrl, final Callback<String> callback) {
        requestSite(config, site, spiderRequest, cmsUrl, callback, executor);
    }

    private void requestSite(final TVBoxConfig config, final TVBoxSite site, final SpiderRequest spiderRequest,
                             String cmsUrl, final Callback<String> callback, final ExecutorService worker) {
        if (LegacyBilibili.supports(config, site)) {
            executeRequest(worker, new Runnable() {
                public void run() {
                    try { postSuccess(callback, spiderRequest.runLegacy()); }
                    catch (Exception error) { postError(callback, error); }
                }
            }, callback);
        } else if (site.type == 3 || site.api.startsWith("csp_")) {
            ensureSpider(config, new Callback<SpiderEngine>() {
                public void onSuccess(final SpiderEngine engine) {
                    executeRequest(worker, new Runnable() {
                        public void run() {
                            try {
                                postSuccess(callback, spiderRequest.run(engine));
                            } catch (Throwable error) {
                                postError(callback, SpiderEngine.asException("Spider 内容请求失败", error));
                            }
                        }
                    }, callback);
                }
                public void onError(Exception error) { callback.onError(error); }
            });
        } else {
            HttpClient.getString(cmsUrl, Collections.<String, String>emptyMap(), new HttpClient.Callback<String>() {
                public void onSuccess(String value) { callback.onSuccess(value); }
                public void onError(Exception error) { callback.onError(error); }
            });
        }
    }

    private void executeRequest(ExecutorService worker, Runnable request, Callback<String> callback) {
        try {
            worker.execute(request);
        } catch (RuntimeException error) {
            callback.onError(error);
        }
    }

    private void ensureSpider(final TVBoxConfig config, final Callback<SpiderEngine> callback) {
        final long generation = ++spiderPrepareGeneration;
        if (spiderEngine != null && config.spider.equals(spiderUrl) && config.sourceUrl.equals(spiderSourceUrl)
                && config.sourceRevision == spiderRevision) {
            spiderEngine.activate();
            callback.onSuccess(spiderEngine);
            return;
        }
        SpiderEngine.prepare(context, config, new SpiderEngine.Callback() {
            public void onReady(final SpiderEngine engine) {
                main.post(new Runnable() {
                    public void run() {
                        if (generation != spiderPrepareGeneration) {
                            callback.onError(new IllegalStateException("Spider 初始化已被新的请求替代"));
                            return;
                        }
                        engine.activate();
                        spiderEngine = engine;
                        spiderUrl = config.spider;
                        spiderSourceUrl = config.sourceUrl;
                        spiderRevision = config.sourceRevision;
                        callback.onSuccess(engine);
                    }
                });
            }
            public void onError(final Exception error) {
                main.post(new Runnable() {
                    public void run() { callback.onError(error); }
                });
            }
        });
    }

    private void resolveParser(TVBoxConfig config, final PlayResult result, final Callback<PlayResult> callback) {
        String parser = firstParser(config);
        if (parser.length() == 0) {
            postError(callback, new IllegalStateException("需要解析接口，但配置中没有可用 parses"));
            return;
        }
        String request = parser + encode(result.url);
        HttpClient.getString(request, null, new HttpClient.Callback<String>() {
            public void onSuccess(String value) {
                try {
                    JSONObject object = new JSONObject(value);
                    result.url = object.optString("url", result.url);
                    result.parse = 0;
                    callback.onSuccess(result);
                } catch (Exception error) { callback.onError(error); }
            }
            public void onError(Exception error) { callback.onError(error); }
        });
    }

    private static PlayResult parsePlayResult(String json, String fallback) throws Exception {
        JSONObject root = new JSONObject(json);
        PlayResult result = new PlayResult();
        result.url = root.optString("url", fallback);
        result.parse = root.optInt("parse", 0);
        JSONObject headers = root.optJSONObject("header");
        if (headers == null) {
            String headerText = root.optString("header", "");
            if (headerText.startsWith("{")) headers = new JSONObject(headerText);
        }
        if (headers != null) {
            JSONArray names = headers.names();
            if (names != null) for (int i = 0; i < names.length(); i++) {
                String key = names.optString(i);
                result.headers.put(key, headers.optString(key));
            }
        }
        return result;
    }

    private TVBoxConfig requireConfig() throws Exception {
        TVBoxConfig config = sources.activeConfig();
        if (config == null) throw new IllegalStateException("请先添加并启用 TVBox 配置源");
        return config;
    }

    private TVBoxConfig requireConfig(MediaEntry entry) throws Exception {
        TVBoxConfig config = sources.configById(entry.sourceId);
        if (config == null) throw new IllegalStateException("请先添加并启用 TVBox 配置源");
        return config;
    }

    private static TVBoxSite firstUsableSite(TVBoxConfig config) {
        for (TVBoxSite site : config.sites) if (site.api != null && site.api.trim().length() > 0) return site;
        throw new IllegalStateException("配置中没有可用 sites");
    }

    private static TVBoxSite requireSite(TVBoxConfig config, String key) {
        return requireSite(config, key, false);
    }

    private static TVBoxSite requireSite(TVBoxConfig config, String key, boolean strict) {
        TVBoxSite site = config.findSite(key);
        if (site == null && strict) throw new IllegalStateException("内容来源已更新，请重新搜索后再试");
        return site == null ? firstUsableSite(config) : site;
    }

    private static String cmsUrl(String api, String query) {
        return api + (api.contains("?") ? "&" : "?") + query;
    }

    private static String cmsAction(TVBoxSite site) {
        return site.type == 0 ? "videolist" : "detail";
    }

    private static String firstParser(TVBoxConfig config) {
        for (String value : config.parses) {
            try {
                if (value.startsWith("{")) {
                    String url = new JSONObject(value).optString("url", "");
                    if (url.length() > 0) return url;
                } else if (value.startsWith("http")) return value;
            } catch (Exception ignored) { }
        }
        return "";
    }

    private static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (Exception ignored) { return value; }
    }

    private <T> void postSuccess(final Callback<T> callback, final T value) { main.post(new Runnable() { public void run() { callback.onSuccess(value); } }); }
    private <T> void postError(final Callback<T> callback, final Exception error) { main.post(new Runnable() { public void run() { callback.onError(error); } }); }
}
