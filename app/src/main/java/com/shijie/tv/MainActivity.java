package com.shijie.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.DialogInterface;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.TextView;
import android.graphics.drawable.ColorDrawable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.SourceMaintenance;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayLine;
import com.shijie.tv.model.PlayResult;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.tvbox.TVBoxContentParser;
import com.shijie.tv.ui.CategoryFragment;
import com.shijie.tv.ui.DetailFragment;
import com.shijie.tv.ui.HomeFragment;
import com.shijie.tv.ui.LibraryFragment;
import com.shijie.tv.ui.LiveFragment;
import com.shijie.tv.ui.SearchFragment;
import com.shijie.tv.ui.SettingsFragment;
import com.shijie.tv.ui.SkinTemplateFragment;
import com.shijie.tv.ui.SkinTheme;
import com.shijie.tv.ui.SourcePickerAdapter;
import com.shijie.tv.data.SkinTemplatePreferences;
import com.shijie.tv.update.UpdateManager;

public class MainActivity extends Activity {
    private int[] navIds = new int[]{R.id.nav_home, R.id.nav_search, R.id.nav_category, R.id.nav_live, R.id.nav_favorites, R.id.nav_history, R.id.nav_settings};
    private Handler clockHandler;
    private TextView headerClock;
    private AlertDialog sourcePickerDialog;
    private boolean sourceRefreshSchedulingEnabled;
    private boolean firstRunRefresh;
    private final Runnable clockTicker = new Runnable() {
        public void run() {
            if (headerClock == null || clockHandler == null) return;
            long now = System.currentTimeMillis();
            headerClock.setText(formatClock(now));
            clockHandler.postDelayed(this, 60000L - (now % 60000L));
        }
    };
    private final Runnable sourceRefreshTicker = new Runnable() {
        public void run() { runAutomaticSourceRefresh(); }
    };

    private static String formatClock(long timestamp) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        clockHandler = new Handler();
        headerClock = (TextView) findViewById(R.id.header_clock);
        SourceRefreshScheduler.schedule(this);
        setupNavigation();
        findViewById(R.id.source_status).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSourcePicker(); }
        });
        ((TextView) findViewById(R.id.app_version)).setText("v" + BuildConfig.VERSION_NAME);
        updateSourceStatus();
        SourceRepository repository = SourceRepository.get(this);
        SourceRecord active = repository.active();
        // 首次启动（还没有任何源同步成功过）直接走“清单导入 -> 同步 -> 探测 -> 自动选源”，用户零操作。
        firstRunRefresh = savedInstanceState == null
                && !hasAnySyncedSource(repository)
                && repository.manifestUrl().length() > 0;
        boolean needsInitialSync = !firstRunRefresh && savedInstanceState == null
                && active != null && active.rawConfig.length() == 0;
        if (savedInstanceState == null && !needsInitialSync) showHome();
        if (needsInitialSync) {
            syncActiveSource(true);
        } else {
            clockHandler.postDelayed(new Runnable() {
                public void run() { if (!isFinishing()) syncActiveSource(false); }
            }, 1500L);
        }
        new Handler().postDelayed(new Runnable() {
            public void run() { if (!isFinishing()) UpdateManager.checkOnLaunch(MainActivity.this); }
        }, 5000);
        // 调试/遥控直达：am start -n com.shijie.tv/.MainActivity -e open settings|site
        handleOpenIntent(getIntent(), savedInstanceState == null);
    }

    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenIntent(intent, true);
    }

    private void handleOpenIntent(android.content.Intent intent, boolean allowed) {
        if (intent == null || !allowed) return;
        final String openTarget = intent.getStringExtra("open");
        if (openTarget == null || openTarget.length() == 0) return;
        final String keyword = intent.getStringExtra("kw");
        final String siteKey = intent.getStringExtra("site");
        final String directUrl = intent.getStringExtra("url");
        if ("play".equals(openTarget)) {
            new Handler().postDelayed(new Runnable() {
                public void run() {
                    if (isFinishing()) return;
                    if (directUrl != null && directUrl.trim().length() > 0) debugPlayUrl(directUrl.trim());
                    else debugPlay(keyword, siteKey);
                }
            }, 1500L);
            return;
        }
        if ("manifest".equals(openTarget)) {
            new Handler().postDelayed(new Runnable() {
                public void run() {
                    if (isFinishing()) return;
                    android.util.Log.i("ShijieTV", "调试直达：立即同步远端源清单");
                    com.shijie.tv.data.SourceMaintenance.runAsync(MainActivity.this, true,
                            new com.shijie.tv.data.SourceMaintenance.Callback() {
                                public void onFinished(com.shijie.tv.data.SourceMaintenance.Summary summary) {
                                    String text = summary.manifestError.length() > 0
                                            ? "清单失败：" + summary.manifestError
                                            : "清单新增 " + summary.manifestAdded
                                            + " / 下线 " + summary.manifestRemoved
                                            + "，可用源 " + summary.healthySources;
                                    android.util.Log.i("ShijieTV", "清单同步结果：" + text);
                                    android.widget.Toast.makeText(MainActivity.this, text, android.widget.Toast.LENGTH_LONG).show();
                                }
                            });
                }
            }, 1500L);
            return;
        }
        new Handler().postDelayed(new Runnable() {
            public void run() {
                if (!isFinishing()) {
                    android.util.Log.i("ShijieTV", "调试直达：" + openTarget);
                    showSettings();
                }
            }
        }, 1200L);
    }

    protected void onStart() {
        super.onStart();
        sourceRefreshSchedulingEnabled = true;
        clockHandler.removeCallbacks(clockTicker);
        clockTicker.run();
        clockHandler.removeCallbacks(sourceRefreshTicker);
        clockHandler.postDelayed(sourceRefreshTicker, firstRunRefresh ? 1200L : 30000L);
    }

    protected void onResume() {
        super.onResume();
        applySkinTemplate(SkinTemplatePreferences.get(this));
    }

    protected void onStop() {
        sourceRefreshSchedulingEnabled = false;
        clockHandler.removeCallbacks(clockTicker);
        clockHandler.removeCallbacks(sourceRefreshTicker);
        super.onStop();
    }

    public void applySkinTemplate(String template) {
        SkinTheme.apply(this, SkinTemplatePreferences.normalize(template));
    }

    private void setupNavigation() {
        findViewById(R.id.nav_home).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showHome(); } });
        findViewById(R.id.nav_search).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showSearch(); } });
        findViewById(R.id.nav_category).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showCategories(); } });
        findViewById(R.id.nav_live).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLive(); } });
        findViewById(R.id.nav_favorites).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLibrary("favorite", "我的收藏"); } });
        findViewById(R.id.nav_history).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLibrary("history", "播放记录"); } });
        findViewById(R.id.nav_settings).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showSettings(); } });
    }

    public void showHome() {
        android.app.FragmentManager manager = getFragmentManager();
        // Finish settings/detail navigation before inflating HomeFragment so the
        // selected template cannot leave a previously-created home view visible.
        manager.popBackStackImmediate(null, android.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        manager.beginTransaction()
                .replace(R.id.content_container, HomeFragment.newInstance(false))
                .commit();
        selectNav(R.id.nav_home);
        findViewById(R.id.content_container).post(new Runnable() {
            public void run() { applySkinTemplate(SkinTemplatePreferences.get(MainActivity.this)); }
        });
    }
    public void showCategories() { replace(new CategoryFragment(), R.id.nav_category, false); }
    public void showSearch() { replace(new SearchFragment(), R.id.nav_search, false); }
    public void showLive() { replace(new LiveFragment(), R.id.nav_live, false); }
    public void showSources() { showSettings(); }
    public void showSettings() { replace(new SettingsFragment(), R.id.nav_settings, false); }

    /** 调试直达：am start -e open play -e kw 片名 [-e site 影源key] —— 取片、取详情、直接起播，便于在电视上验证播放链路。 */
    private void debugPlay(String keyword, String siteKey) {
        final String kw = keyword == null || keyword.trim().length() == 0 ? "" : keyword.trim();
        final String wantSite = siteKey == null ? "" : siteKey.trim();
        if (kw.length() == 0 && wantSite.length() == 0) {
            android.util.Log.e("ShijieTV", "调试播放缺少 kw/site 参数");
            return;
        }
        final ContentRepository repository = ContentRepository.get(this);
        ContentRepository.Callback<TVBoxContentParser.Page> picker = new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                MediaEntry target = null;
                if (page != null) {
                    for (MediaEntry item : page.items) {
                        if (item == null) continue;
                        if (kw.length() > 0 && item.name != null && item.name.trim().equals(kw)) { target = item; break; }
                        if (target == null) target = item;
                    }
                }
                if (target == null) {
                    android.util.Log.e("ShijieTV", "调试播放：没有取到影片 " + kw);
                    toast("没有取到影片：" + kw);
                    return;
                }
                android.util.Log.i("ShijieTV", "调试播放：命中 " + target.name + " @" + target.siteName);
                debugPlayEntry(repository, target);
            }
            public void onError(Exception error) {
                android.util.Log.e("ShijieTV", "调试播放：取片失败 " + error.getMessage());
                toast("取片失败：" + error.getMessage());
            }
        };
        if (wantSite.length() > 0) {
            android.util.Log.i("ShijieTV", "调试播放：在影源 " + wantSite + " 里取片 " + kw);
            repository.loadCategory(wantSite, "", 1, picker);
        } else {
            android.util.Log.i("ShijieTV", "调试播放：搜索 " + kw);
            repository.search(kw, picker);
        }
    }

    private void debugPlayEntry(final ContentRepository repository, final MediaEntry picked) {
        repository.loadDetail(picked, new ContentRepository.Callback<MediaEntry>() {
            public void onSuccess(final MediaEntry detail) {
                java.util.List<PlayLine> lines = TVBoxContentParser.parseLines(detail);
                PlayLine line = TVBoxContentParser.preferredLine(lines);
                if (line == null || line.episodes.isEmpty()) {
                    android.util.Log.e("ShijieTV", "调试播放：无剧集 " + detail.siteName);
                    toast("没有可播放剧集");
                    return;
                }
                final Episode episode = line.episodes.get(0);
                android.util.Log.i("ShijieTV", "调试播放：详情站点 " + detail.siteName + " 线路 " + line.name + " 首集地址 " + episode.id);
                repository.resolvePlayer(detail, line.name, episode.id, new ContentRepository.Callback<PlayResult>() {
                    public void onSuccess(PlayResult result) {
                        android.util.Log.i("ShijieTV", "调试播放：起播 " + result.url);
                        android.content.Intent intent = new android.content.Intent(MainActivity.this, PlayerActivity.class);
                        intent.putExtra("media", detail);
                        intent.putExtra("play", result);
                        intent.putExtra("episode", episode.name);
                        intent.putExtra("episode_id", episode.id);
                        intent.putExtra("flag", line.name);
                        intent.putExtra("episodes", new java.util.ArrayList<Episode>(line.episodes));
                        intent.putExtra("episode_index", 0);
                        intent.putExtra("resume_position", 0L);
                        startActivity(intent);
                    }
                    public void onError(Exception error) {
                        android.util.Log.e("ShijieTV", "调试播放失败：" + error.getMessage());
                        toast("解析失败：" + error.getMessage());
                    }
                });
            }
            public void onError(Exception error) {
                android.util.Log.e("ShijieTV", "调试播放：详情失败 " + error.getMessage());
                toast("详情失败：" + error.getMessage());
            }
        });
    }

    /** 调试直达：am start -e open play -e url <m3u8> —— 跳过取源，直接拿一个地址试播。 */
    private void debugPlayUrl(String url) {
        android.util.Log.i("ShijieTV", "调试直播：" + url);
        MediaEntry entry = new MediaEntry();
        entry.name = "调试";
        entry.sourceName = "调试";
        entry.siteName = "调试";
        PlayResult result = new PlayResult();
        result.url = url;
        android.content.Intent intent = new android.content.Intent(this, PlayerActivity.class);
        intent.putExtra("media", entry);
        intent.putExtra("play", result);
        intent.putExtra("episode", "调试");
        intent.putExtra("episode_id", url);
        intent.putExtra("flag", "调试");
        intent.putExtra("episodes", new java.util.ArrayList<Episode>());
        intent.putExtra("episode_index", 0);
        intent.putExtra("resume_position", 0L);
        startActivity(intent);
    }

    private void toast(String message) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
    }
    public void showSkinTemplates() {
        getFragmentManager().beginTransaction()
                .replace(R.id.content_container, new SkinTemplateFragment())
                .addToBackStack("skin_templates")
                .commit();
        selectNav(R.id.nav_settings);
        findViewById(R.id.content_container).post(new Runnable() {
            public void run() { applySkinTemplate(SkinTemplatePreferences.get(MainActivity.this)); }
        });
    }
    public void showLibrary(String kind, String title) { replace(LibraryFragment.newInstance(kind, title), "favorite".equals(kind) ? R.id.nav_favorites : R.id.nav_history, false); }

    public void showDetail(MediaEntry item) {
        getFragmentManager().beginTransaction().replace(R.id.content_container, DetailFragment.newInstance(item)).addToBackStack("detail").commit();
        findViewById(R.id.content_container).post(new Runnable() {
            public void run() { applySkinTemplate(SkinTemplatePreferences.get(MainActivity.this)); }
        });
    }

    private void replace(Fragment fragment, int navId, boolean addToBackStack) {
        if (getFragmentManager().getBackStackEntryCount() > 0) getFragmentManager().popBackStack(null, android.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        android.app.FragmentTransaction transaction = getFragmentManager().beginTransaction().replace(R.id.content_container, fragment);
        if (addToBackStack) transaction.addToBackStack(null);
        transaction.commit();
        selectNav(navId);
        findViewById(R.id.content_container).post(new Runnable() {
            public void run() { applySkinTemplate(SkinTemplatePreferences.get(MainActivity.this)); }
        });
    }

    @Override
    public void onBackPressed() {
        if (getFragmentManager().getBackStackEntryCount() > 0) {
            getFragmentManager().popBackStack();
            findViewById(R.id.content_container).post(new Runnable() {
                public void run() { applySkinTemplate(SkinTemplatePreferences.get(MainActivity.this)); }
            });
            return;
        }
        super.onBackPressed();
    }

    private void selectNav(int selectedId) {
        for (int id : navIds) findViewById(id).setSelected(id == selectedId);
    }

    public void updateSourceStatus() {
        SourceRecord active = SourceRepository.get(this).active();
        TextView view = (TextView) findViewById(R.id.source_status);
        if (active == null) {
            view.setText("● 尚未添加配置源");
            view.setTextColor(getResources().getColor(R.color.warning));
        } else {
            view.setText("● " + active.name + " · " + active.state);
            view.setTextColor(getResources().getColor("内容可用".equals(active.state) ? R.color.success : R.color.warning));
        }
    }

    private void showSourcePicker() {
        final SourceRepository repository = SourceRepository.get(this);
        if (repository.all().isEmpty()) {
            showSettings();
            return;
        }

        View picker = getLayoutInflater().inflate(R.layout.dialog_source_picker, null, false);
        final GridView grid = (GridView) picker.findViewById(R.id.source_picker_grid);
        final SourcePickerAdapter adapter = new SourcePickerAdapter(this, repository.all());
        grid.setAdapter(adapter);
        grid.setChoiceMode(GridView.CHOICE_MODE_SINGLE);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                selectSource(repository, adapter.getItem(position));
                if (sourcePickerDialog != null) sourcePickerDialog.dismiss();
            }
        });

        sourcePickerDialog = new AlertDialog.Builder(this)
                .setView(picker)
                .setNegativeButton("关闭", null)
                .create();
        sourcePickerDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) { sourcePickerDialog = null; }
        });
        sourcePickerDialog.show();
        Window window = sourcePickerDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(dp(664), WindowManager.LayoutParams.WRAP_CONTENT);
        }

        final int activeIndex = repository.all().indexOf(repository.active());
        grid.post(new Runnable() {
            public void run() {
                int target = activeIndex >= 0 ? activeIndex : 0;
                grid.requestFocus();
                grid.setSelection(target);
                grid.setItemChecked(target, true);
            }
        });
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void selectSource(final SourceRepository repository, final SourceRecord record) {
        repository.setActive(record);
        updateSourceStatus();
        if (record.rawConfig.length() == 0) {
            repository.refresh(record, new SourceRepository.Callback<SourceRecord>() {
                public void onSuccess(SourceRecord value) {
                    updateSourceStatus();
                    if (!isFinishing()) showHome();
                }

                public void onError(Exception error) {
                    updateSourceStatus();
                    if (!isFinishing()) showHome();
                }
            });
        } else {
            showHome();
        }
    }

    private void syncActiveSource(final boolean showHomeWhenFinished) {
        SourceRecord active = SourceRepository.get(this).active();
        if (active == null || active.url.length() == 0) {
            if (showHomeWhenFinished) showHome();
            return;
        }
        SourceRepository.get(this).refresh(active, new SourceRepository.Callback<SourceRecord>() {
            public void onSuccess(SourceRecord value) {
                updateSourceStatus();
                if (showHomeWhenFinished && !isFinishing()) showHome();
            }
            public void onError(Exception error) {
                updateSourceStatus();
                if (showHomeWhenFinished && !isFinishing()) showHome();
            }
        });
    }

    private void runAutomaticSourceRefresh() {
        firstRunRefresh = false;
        SourceMaintenance.runAsync(this, false, new SourceMaintenance.Callback() {
            public void onFinished(SourceMaintenance.Summary summary) {
                if (isFinishing()) return;
                updateSourceStatus();
                Fragment fragment = getFragmentManager().findFragmentById(R.id.content_container);
                if (fragment instanceof SettingsFragment) {
                    ((SettingsFragment) fragment).onSourcesAutoRefreshed(
                            SourceRepository.summaryOf(summary.refreshedSucceeded, summary.refreshedTotal,
                                    System.currentTimeMillis()));
                }
                scheduleNextSourceRefresh();
                boolean contentChanged = summary.switched || summary.refreshedSucceeded > 0;
                if (contentChanged && (fragment instanceof HomeFragment || fragment == null)) showHome();
            }
        });
    }

    private static boolean hasAnySyncedSource(SourceRepository repository) {
        for (SourceRecord record : repository.all()) {
            if (record.rawConfig != null && record.rawConfig.length() > 0) return true;
        }
        return false;
    }

    private void scheduleNextSourceRefresh() {
        if (!sourceRefreshSchedulingEnabled || clockHandler == null) return;
        long delay = SourceRepository.get(this).millisecondsUntilNextAutoRefresh(System.currentTimeMillis());
        delay = Math.max(60000L, Math.min(SourceRepository.AUTO_REFRESH_INTERVAL_MS, delay));
        clockHandler.removeCallbacks(sourceRefreshTicker);
        clockHandler.postDelayed(sourceRefreshTicker, delay);
    }

    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (UpdateManager.handleActivityResult(this, requestCode)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }
}
