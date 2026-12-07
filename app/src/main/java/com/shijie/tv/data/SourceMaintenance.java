package com.shijie.tv.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 配置源自动维护流水线：
 * 1) 拉取远端清单，自动新增/改名/下线配置源；
 * 2) 同步所有配置（12 小时一次，手动触发时强制）；
 * 3) 探测每个源的真实内容可用性并打分；
 * 4) 按分数自动切到最优源。
 *
 * 整个过程在单线程后台执行，任何一步失败都不会中断后续步骤。
 */
public final class SourceMaintenance {
    private static final String TAG = "ShijieTV";
    private static final long REFRESH_TIMEOUT_MS = 180000L;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean running;

    public interface Callback {
        void onFinished(Summary summary);
    }

    public static final class Summary {
        public int manifestAdded;
        public int manifestRenamed;
        public int manifestRemoved;
        public int manifestTotal;
        public String manifestError = "";
        public int refreshedSucceeded;
        public int refreshedTotal;
        public int healthySources;
        public boolean switched;
        public int multiAdded;
        public int multiRemoved;
        public int multiKept;
        public int multiPruned;

        public boolean hasManifestChange() {
            return manifestAdded > 0 || manifestRenamed > 0 || manifestRemoved > 0;
        }
    }

    private SourceMaintenance() {}

    public static boolean isRunning() { return running; }

    /**
     * @param force true 时忽略 12 小时 / 6 小时的调度限制，立即执行全套流程。
     */
    public static void runAsync(final Context context, final boolean force, final Callback callback) {
        if (running) {
            if (callback != null) {
                MAIN.post(new Runnable() {
                    public void run() {
                        Summary skipped = new Summary();
                        callback.onFinished(skipped);
                    }
                });
            }
            return;
        }
        running = true;
        final Context appContext = context.getApplicationContext();
        WORKER.execute(new Runnable() {
            public void run() {
                Summary summary;
                try {
                    summary = runBlocking(appContext, force);
                } catch (Throwable error) {
                    Log.e(TAG, "配置源自动维护失败", error);
                    summary = new Summary();
                } finally {
                    running = false;
                }
                final Summary result = summary;
                if (callback != null) {
                    MAIN.post(new Runnable() {
                        public void run() { callback.onFinished(result); }
                    });
                }
            }
        });
    }

    private static Summary runBlocking(Context context, boolean force) {
        Summary summary = new Summary();
        SourceRepository repository = SourceRepository.get(context);

        boolean forceRefresh = force;
        List<String> candidates = repository.manifestCandidates();
        if (!candidates.isEmpty() && (force || repository.manifestDue(System.currentTimeMillis()))) {
            SourceManifest.Model model = null;
            String firstError = "";
            for (String candidate : candidates) {
                try {
                    model = SourceManifest.fetch(candidate);
                    if (model.sourceUrl.length() > 0) repository.setManifestResolvedUrl(model.sourceUrl);
                    break;
                } catch (Exception error) {
                    if (firstError.length() == 0) {
                        firstError = error.getMessage() == null ? "源清单更新失败" : error.getMessage();
                    }
                    Log.w(TAG, "源清单地址不可用 " + candidate + "：" + firstError);
                }
            }
            repository.setManifestCheckedAt(System.currentTimeMillis());
            if (model != null) {
                try {
                    SourceRepository.ManifestApplyResult applied = repository.applyManifest(model);
                    summary.manifestAdded = applied.added;
                    summary.manifestRenamed = applied.renamed;
                    summary.manifestRemoved = applied.removed;
                    summary.manifestTotal = applied.total;
                    if (applied.added > 0) forceRefresh = true;
                    repository.setManifestLastError("");
                } catch (Exception error) {
                    summary.manifestError = error.getMessage() == null ? "源清单应用失败" : error.getMessage();
                    repository.setManifestLastError(summary.manifestError);
                    Log.w(TAG, "源清单应用失败：" + summary.manifestError);
                }
            } else {
                summary.manifestError = firstError;
                repository.setManifestLastError(firstError);
                Log.w(TAG, "源清单更新失败：" + firstError);
            }
        }

        // 多仓父仓重读：上游加源就补进来，上游删源就跟着删。
        try {
            SourceRepository.MultiReconcileResult multi = repository.reconcileMultiSources();
            summary.multiAdded = multi.added;
            summary.multiRemoved = multi.removed;
            summary.multiKept = multi.kept;
            if (multi.added > 0) forceRefresh = true;
        } catch (Throwable error) {
            Log.w(TAG, "多仓展开同步失败：" + error.getMessage());
        }

        // 父仓已经不在清单里的子源，这一轮清掉（正在使用的先切走再删）。
        try {
            summary.multiPruned = repository.pruneOrphanChildren();
        } catch (Throwable error) {
            Log.w(TAG, "孤儿子源清理失败：" + error.getMessage());
        }

        SourceRepository.AutoRefreshSummary refresh =
                repository.refreshAllBlocking(forceRefresh, REFRESH_TIMEOUT_MS);
        summary.refreshedSucceeded = refresh.succeeded;
        summary.refreshedTotal = refresh.total;

        summary.healthySources = SourceHealthProbe.probeAll(context);
        summary.switched = repository.activateBestByHealth(force);
        // 上一轮为了不切断正在使用的源而保留的清单外残留，这里补删。
        if (summary.switched) {
            try {
                summary.manifestRemoved += repository.pruneManifestLeftovers();
            } catch (Throwable error) {
                Log.w(TAG, "清单残留源清理失败：" + error.getMessage());
            }
        }
        return summary;
    }
}