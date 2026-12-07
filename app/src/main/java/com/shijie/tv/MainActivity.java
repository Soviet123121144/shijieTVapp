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

import com.shijie.tv.data.SourceMaintenance;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.SourceRecord;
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
        findViewById(R.id.nav_favorites).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLibrary("favorite", "收藏"); } });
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
