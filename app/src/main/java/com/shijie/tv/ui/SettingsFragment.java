package com.shijie.tv.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.net.Uri;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.BuildConfig;
import com.shijie.tv.ConfigClipboardBridge;
import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.data.AppCache;
import com.shijie.tv.data.LiveRepository;
import com.shijie.tv.data.SourceMaintenance;
import com.shijie.tv.data.SkinTemplatePreferences;
import com.shijie.tv.net.DnsApiSettings;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.model.LiveSourceRecord;
import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.pairing.LanPairingServer;
import com.shijie.tv.pairing.QrCodeBitmap;
import com.shijie.tv.pairing.CastManager;
import com.shijie.tv.tvbox.TVBoxConfigParser;
import com.shijie.tv.update.UpdateManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SettingsFragment extends Fragment {
    private SourceRepository repository;
    private SourceAdapter sourceAdapter;
    private SourceRecord currentRecord;
    private TextView currentSourceValue;
    private TextView sourceAddressValue;
    private TextView sourceHistoryValue;
    private TextView sourceStateValue;
    private TextView sourceStats;
    private TextView sourceAutoUpdateValue;
    private TextView manifestStateValue;
    private TextView manifestDetail;
    private TextView siteValue;
    private View editSourceButton;
    private View deleteSourceButton;
    private AlertDialog sourcePickerDialog;
    private LanPairingServer pairingServer;
    private AlertDialog pairingDialog;
    private TextView pairingStatus;
    private CastManager castManager;
    private AlertDialog castDialog;
    private TextView castPhoneValue;

    private TextView endpoint;
    private TextView dnsApiValue;
    private TextView skinTemplateValue;
    private TextView updateStatus;
    private TextView autoUpdateValue;
    private View checkButton;
    private LiveRepository liveRepository;
    private TextView liveSourceValue;
    private TextView cacheSizeValue;
    private View clearCacheButton;
    private LiveSourceRecord currentLiveRecord;
    private LiveSourceAdapter liveSourceAdapter;
    private View editLiveSourceButton;
    private View deleteLiveSourceButton;
    private AlertDialog liveSourcePickerDialog;
    private final Handler cacheHandler = new Handler();
    private boolean cacheSizeReading;
    private String sourceSummarySignature = "";
    private final Runnable cacheSizeTicker = new Runnable() {
        public void run() {
            refreshSourceSummaryIfChanged();
            refreshCacheSize();
            cacheHandler.postDelayed(this, 2000L);
        }
    };

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.fragment_settings, container, false);
        repository = SourceRepository.get(getActivity());
        liveRepository = LiveRepository.get(getActivity());
        currentLiveRecord = liveRepository.active();
        bindSourceViews(root);
        bindUpdateViews(root);
        currentRecord = repository.active();
        refreshSourceSummary();
        refreshEndpoint();
        refreshDnsApi();
        refreshLiveSourceValue();
        refreshCacheSize();
        final View readyRoot = root;
        readyRoot.postDelayed(new Runnable() {
            public void run() {
                Activity activity = getActivity();
                if (activity == null || activity.getIntent() == null) return;
                if ("site".equals(activity.getIntent().getStringExtra("open"))) showSitePicker();
            }
        }, 1200L);
        return root;
    }

    private void bindSourceViews(View root) {
        currentSourceValue = (TextView) root.findViewById(R.id.current_source_value);
        sourceAddressValue = (TextView) root.findViewById(R.id.source_address_value);
        sourceHistoryValue = (TextView) root.findViewById(R.id.source_history_value);
        sourceStateValue = (TextView) root.findViewById(R.id.source_state_value);
        sourceStats = (TextView) root.findViewById(R.id.source_stats);
        sourceAutoUpdateValue = (TextView) root.findViewById(R.id.source_auto_update_value);
        manifestStateValue = (TextView) root.findViewById(R.id.manifest_state_value);
        manifestDetail = (TextView) root.findViewById(R.id.manifest_detail);
        editSourceButton = root.findViewById(R.id.edit_source);
        deleteSourceButton = root.findViewById(R.id.delete_source);
        castPhoneValue = (TextView) root.findViewById(R.id.cast_phone_value);

        sourceAdapter = new SourceAdapter(getActivity(), repository.all());

        View.OnClickListener picker = new View.OnClickListener() {
            public void onClick(View view) { showSourcePicker(); }
        };
        root.findViewById(R.id.current_source).setOnClickListener(picker);
        root.findViewById(R.id.source_history).setOnClickListener(picker);
        root.findViewById(R.id.source_address).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                if (currentRecord == null) showSourceEditor(null, "", false);
                else showSourceEditor(currentRecord, currentRecord.url, false);
            }
        });
        root.findViewById(R.id.add_source).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSourceEditor(null, "", false); }
        });
        root.findViewById(R.id.scan_source).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSourceEditor(null, "", true); }
        });
        root.findViewById(R.id.cast_phone).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showCastPairing(); }
        });
        refreshCastPhoneValue();
        root.findViewById(R.id.refresh_sources).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { refreshAll(); }
        });
        root.findViewById(R.id.source_summary).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { refreshCurrent(); }
        });
        root.findViewById(R.id.source_auto_update).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSourceAutoUpdateStatus(); }
        });
        root.findViewById(R.id.source_manifest_tile).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showManifestStatus(); }
        });
        siteValue = (TextView) root.findViewById(R.id.site_picker_value);
        root.findViewById(R.id.site_picker_tile).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSitePicker(); }
        });
        refreshManifestStatus();
        editSourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                if (currentRecord != null) showSourceEditor(currentRecord, currentRecord.url, false);
            }
        });
        deleteSourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { confirmDelete(); }
        });
    }

    private void bindUpdateViews(final View root) {
        ((TextView) root.findViewById(R.id.settings_version)).setText("v" + BuildConfig.VERSION_NAME);
        endpoint = (TextView) root.findViewById(R.id.update_endpoint);
        dnsApiValue = (TextView) root.findViewById(R.id.dns_api_value);
        skinTemplateValue = (TextView) root.findViewById(R.id.skin_template_value);
        updateStatus = (TextView) root.findViewById(R.id.update_status);
        autoUpdateValue = (TextView) root.findViewById(R.id.auto_update_value);
        checkButton = root.findViewById(R.id.check_update);
        liveSourceValue = (TextView) root.findViewById(R.id.live_source_setting_value);
        cacheSizeValue = (TextView) root.findViewById(R.id.cache_size_value);
        clearCacheButton = root.findViewById(R.id.clear_app_cache);
        editLiveSourceButton = root.findViewById(R.id.edit_live_source);
        deleteLiveSourceButton = root.findViewById(R.id.delete_live_source);
        liveSourceAdapter = new LiveSourceAdapter(getActivity(), liveRepository.all());

        root.findViewById(R.id.edit_update_endpoint).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showEndpointEditor(); }
        });
        root.findViewById(R.id.dns_api_setting).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showDnsApiEditor(); }
        });
        root.findViewById(R.id.skin_template_setting).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { ((MainActivity) getActivity()).showSkinTemplates(); }
        });
        refreshSkinTemplateValue();
        root.findViewById(R.id.auto_update_check).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                boolean enabled = !UpdateManager.isAutoCheckEnabled(getActivity());
                UpdateManager.setAutoCheckEnabled(getActivity(), enabled);
                autoUpdateValue.setText(enabled ? "已开启  >" : "已关闭  >");
                updateStatus.setText(enabled ? "启动后每 24 小时自动检查一次" : "自动检查已关闭，可随时手动检查");
            }
        });
        checkButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { checkForUpdates(); }
        });
        root.findViewById(R.id.about_app).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                new AlertDialog.Builder(getActivity())
                        .setTitle("关于视界 TV")
                        .setMessage("v" + BuildConfig.VERSION_NAME + "  ·  versionCode " + BuildConfig.VERSION_CODE
                                + "\n兼容 Android 4.1 / API 16 及以上设备")
                        .setPositiveButton("确定", null)
                        .show();
            }
        });
        root.findViewById(R.id.live_source_setting).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showLiveSourcePicker(); }
        });
        root.findViewById(R.id.add_live_source).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showLiveSourceEditor(null); }
        });
        editLiveSourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { if (currentLiveRecord != null) showLiveSourceEditor(currentLiveRecord); }
        });
        deleteLiveSourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { confirmDeleteLiveSource(); }
        });
        clearCacheButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { confirmClearCache(); }
        });
    }

    private void showLiveSourcePicker() {
        if (liveRepository.all().isEmpty()) {
            showLiveSourceEditor(null);
            return;
        }
        final ListView list = new ListView(getActivity());
        list.setAdapter(liveSourceAdapter);
        list.setDivider(getResources().getDrawable(R.color.divider));
        list.setDividerHeight(1);
        list.setItemsCanFocus(false);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setSelector(R.drawable.bg_card_selector);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                currentLiveRecord = liveSourceAdapter.getItem(position);
                liveRepository.setActive(currentLiveRecord);
                liveSourceAdapter.notifyDataSetChanged();
                refreshLiveSourceValue();
                if (liveSourcePickerDialog != null) liveSourcePickerDialog.dismiss();
            }
        });
        liveSourcePickerDialog = new AlertDialog.Builder(getActivity())
                .setTitle("直播源配置列表")
                .setView(list)
                .setNegativeButton("关闭", null)
                .setPositiveButton("添加直播源", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { showLiveSourceEditor(null); }
                })
                .create();
        liveSourcePickerDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) { liveSourcePickerDialog = null; }
        });
        liveSourcePickerDialog.show();
        final int activeIndex = liveRepository.all().indexOf(liveRepository.active());
        list.post(new Runnable() {
            public void run() {
                int target = activeIndex >= 0 ? activeIndex : 0;
                list.requestFocus();
                list.setSelection(target);
                list.setItemChecked(target, true);
            }
        });
    }

    private void showLiveSourceEditor(final LiveSourceRecord record) {
        View fields = LayoutInflater.from(getActivity()).inflate(R.layout.dialog_live_source, null, false);
        final EditText nameInput = (EditText) fields.findViewById(R.id.live_source_name);
        final EditText urlInput = (EditText) fields.findViewById(R.id.live_source_url);
        if (record != null) {
            nameInput.setText(record.name);
            urlInput.setText(record.url);
            if (urlInput.length() > 0) urlInput.setSelection(urlInput.length());
        }
        final AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setTitle(record == null ? "添加直播源" : "修改直播源")
                .setView(fields)
                .setNegativeButton("取消", null)
                .setPositiveButton(record == null ? "添加" : "保存", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface ignored) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        String value = urlInput.getText().toString().trim();
                        if (!isHttpUrl(value)) {
                            urlInput.setError("请输入有效的 HTTP 或 HTTPS 直播接口");
                            urlInput.requestFocus();
                            return;
                        }
                        String name = nameInput.getText().toString().trim();
                        if (record == null) {
                            currentLiveRecord = liveRepository.add(name, value);
                            liveRepository.setActive(currentLiveRecord);
                        } else {
                            liveRepository.update(record, name, value);
                            currentLiveRecord = record;
                        }
                        dialog.dismiss();
                        liveSourceAdapter.notifyDataSetChanged();
                        refreshLiveSourceValue();
                        Toast.makeText(getActivity(), record == null ? "直播源已添加并启用" : "直播源已保存", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        dialog.show();
    }

    private void refreshLiveSourceValue() {
        currentLiveRecord = liveRepository.active();
        int count = liveRepository.all().size();
        boolean enabled = currentLiveRecord != null;
        editLiveSourceButton.setEnabled(enabled);
        deleteLiveSourceButton.setEnabled(enabled);
        editLiveSourceButton.setAlpha(enabled ? 1f : 0.45f);
        deleteLiveSourceButton.setAlpha(enabled ? 1f : 0.45f);
        liveSourceValue.setText(enabled
                ? count + " 个 · " + currentLiveRecord.name + "  >"
                : "使用当前配置内直播源  >");
    }

    private void confirmDeleteLiveSource() {
        if (currentLiveRecord == null) return;
        final LiveSourceRecord deleting = currentLiveRecord;
        new AlertDialog.Builder(getActivity())
                .setTitle("删除直播源")
                .setMessage("确定删除“" + deleting.name + "”吗？此操作不会删除远端接口。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        currentLiveRecord = liveRepository.remove(deleting);
                        liveSourceAdapter.notifyDataSetChanged();
                        refreshLiveSourceValue();
                        Toast.makeText(getActivity(), "直播源已删除", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void confirmClearCache() {
        new AlertDialog.Builder(getActivity())
                .setTitle("清空 APP 缓存")
                .setMessage("将清除图片、页面数据和更新包缓存，不会删除配置源、收藏或播放记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { clearCache(); }
                })
                .show();
    }

    private void clearCache() {
        clearCacheButton.setEnabled(false);
        clearCacheButton.setAlpha(0.45f);
        cacheSizeValue.setText("清理中  >");
        final Activity activity = getActivity();
        new Thread(new Runnable() {
            public void run() {
                final long cleared = AppCache.totalSize(activity);
                AppCache.clearDisk(activity);
                activity.runOnUiThread(new Runnable() {
                    public void run() {
                        if (!isAdded()) return;
                        AppCache.clearMemory(activity);
                        clearCacheButton.setEnabled(true);
                        clearCacheButton.setAlpha(1f);
                        refreshCacheSize();
                        Toast.makeText(activity, "已清理 " + AppCache.format(cleared) + " 缓存", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }, "app-cache-clear").start();
    }

    private void refreshCacheSize() {
        final Activity activity = getActivity();
        if (activity == null || cacheSizeValue == null || cacheSizeReading) return;
        cacheSizeReading = true;
        new Thread(new Runnable() {
            public void run() {
                final long size = AppCache.totalSize(activity);
                activity.runOnUiThread(new Runnable() {
                    public void run() {
                        cacheSizeReading = false;
                        if (isAdded() && cacheSizeValue != null) {
                            cacheSizeValue.setText(AppCache.format(size) + "  >");
                        }
                    }
                });
            }
        }, "app-cache-size").start();
    }

    private static boolean isHttpUrl(String value) {
        try {
            Uri uri = Uri.parse(value);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getHost().length() > 0;
        } catch (Exception ignored) { return false; }
    }

    private void showSourcePicker() {
        if (repository.all().isEmpty()) {
            showSourceEditor(null, "", false);
            return;
        }
        ListView list = new ListView(getActivity());
        list.setAdapter(sourceAdapter);
        list.setDivider(getResources().getDrawable(R.color.divider));
        list.setDividerHeight(1);
        list.setItemsCanFocus(false);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setSelector(R.drawable.bg_card_selector);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                selectSource(sourceAdapter.getItem(position));
                if (sourcePickerDialog != null) sourcePickerDialog.dismiss();
            }
        });
        LinearLayout pickerContent = new LinearLayout(getActivity());
        pickerContent.setOrientation(LinearLayout.VERTICAL);
        pickerContent.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(400)));
        Button clearSources = new Button(getActivity());
        clearSources.setText("清空配置");
        clearSources.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { confirmClearSources(); }
        });
        pickerContent.addView(clearSources, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        sourcePickerDialog = new AlertDialog.Builder(getActivity())
                .setTitle("配置列表")
                .setView(pickerContent)
                .setNegativeButton("关闭", null)
                .setNeutralButton("立即更新", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { refreshAll(); }
                })
                .setPositiveButton("添加配置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { showSourceEditor(null, "", false); }
                })
                .create();
        sourcePickerDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) { sourcePickerDialog = null; }
        });
        sourcePickerDialog.show();
        final int activeIndex = repository.all().indexOf(repository.active());
        list.post(new Runnable() {
            public void run() {
                final int target = activeIndex >= 0 ? activeIndex : 0;
                list.requestFocus();
                list.setSelectionFromTop(target, 0);
                list.setItemChecked(target, true);
                list.post(new Runnable() {
                    public void run() {
                        list.setSelectionFromTop(target, 0);
                        list.setItemChecked(target, true);
                    }
                });
            }
        });
    }

    private void refreshSkinTemplateValue() {
        if (skinTemplateValue != null) {
            skinTemplateValue.setText(SkinTemplatePreferences.label(SkinTemplatePreferences.get(getActivity())) + "  >");
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void confirmClearSources() {
        if (repository.all().isEmpty()) return;
        new AlertDialog.Builder(getActivity())
                .setTitle("清空配置列表")
                .setMessage("将删除全部配置源及其本地同步记录，不会影响直播源、收藏或播放记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { clearSources(); }
                })
                .show();
    }

    private void clearSources() {
        int count = repository.clearAll();
        currentRecord = null;
        if (sourcePickerDialog != null) sourcePickerDialog.dismiss();
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
        updateMainStatus();
        Toast.makeText(getActivity(), "已清空 " + count + " 个配置源", Toast.LENGTH_SHORT).show();
    }

    private void showSourceEditor(final SourceRecord record, String initialUrl, final boolean startPairing) {
        View fields = LayoutInflater.from(getActivity()).inflate(R.layout.dialog_source, null, false);
        final EditText sourceUrl = (EditText) fields.findViewById(R.id.source_editor_url);
        Button phone = (Button) fields.findViewById(R.id.source_editor_phone);
        final ConfigClipboardBridge.Listener computerClipboard = new ConfigClipboardBridge.Listener() {
            public void onText(final String text) {
                sourceUrl.post(new Runnable() {
                    public void run() {
                        sourceUrl.setText(text);
                        sourceUrl.setSelection(sourceUrl.length());
                        sourceUrl.requestFocus();
                        Activity activity = getActivity();
                        if (activity != null) {
                            Toast.makeText(activity, "电脑文字已填入配置接口", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        };
        sourceUrl.setText(initialUrl);
        sourceUrl.setSingleLine(record != null);
        if (record == null) {
            sourceUrl.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        }
        if (initialUrl.length() > 0) sourceUrl.setSelection(initialUrl.length());
        phone.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showLanPairing(sourceUrl); }
        });

        final AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setTitle(record == null ? "添加配置接口" : "修改配置接口")
                .setView(fields)
                .setNegativeButton("取消", null)
                .setPositiveButton(record == null ? "添加并同步" : "保存并同步", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface ignored) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        List<String> addresses = SourceRepository.splitConfigAddresses(sourceUrl.getText().toString());
                        if (addresses.isEmpty()) {
                            sourceUrl.setError("请输入有效的 HTTP 或 HTTPS 配置接口");
                            sourceUrl.requestFocus();
                            return;
                        }
                        for (String address : addresses) {
                            if (!LanPairingServer.isValidConfigUrl(address)) {
                                sourceUrl.setError("每行填写一个有效的 HTTP 或 HTTPS 配置接口");
                                sourceUrl.requestFocus();
                                return;
                            }
                        }
                        if (record != null && addresses.size() != 1) {
                            sourceUrl.setError("修改配置时只能填写一个接口");
                            sourceUrl.requestFocus();
                            return;
                        }
                        dialog.dismiss();
                        if (record == null) addSources(addresses);
                        else updateSource(record, addresses.get(0));
                    }
                });
                if (startPairing) sourceUrl.post(new Runnable() {
                    public void run() { showLanPairing(sourceUrl); }
                });
            }
        });
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface ignored) {
                ConfigClipboardBridge.detach(computerClipboard);
            }
        });
        dialog.show();
        ConfigClipboardBridge.attach(computerClipboard);
    }

    private void addSources(List<String> addresses) {
        final ArrayList<String> importing = new ArrayList<String>(addresses);
        final SourceRecord activeBeforeImport = repository.active();
        final int[] index = new int[]{0};
        final int[] succeeded = new int[]{0};
        probeNextSource(importing, index, succeeded, activeBeforeImport);
    }

    private void probeNextSource(final List<String> importing, final int[] index, final int[] succeeded,
                                 final SourceRecord activeBeforeImport) {
        if (!isUiReady()) return;
        if (index[0] >= importing.size()) {
            if (activeBeforeImport != null) repository.setActive(activeBeforeImport);
            sourceAdapter.notifyDataSetChanged();
            refreshSourceSummary();
            Toast.makeText(getActivity(), "已处理 " + index[0] + " 个配置接口（成功 " + succeeded[0] + "）", Toast.LENGTH_LONG).show();
            return;
        }
        final String address = importing.get(index[0]);
        repository.probe(address, new SourceRepository.Callback<List<SourceRepository.MultiSourceEntry>>() {
            public void onSuccess(final List<SourceRepository.MultiSourceEntry> entries) {
                if (!isUiReady()) return;
                index[0]++;
                if (entries.isEmpty()) {
                    repository.add(address, new SourceRepository.Callback<SourceRecord>() {
                        public void onSuccess(SourceRecord record) {
                            succeeded[0]++;
                            probeNextSource(importing, index, succeeded, activeBeforeImport);
                        }

                        public void onError(Exception error) {
                            probeNextSource(importing, index, succeeded, activeBeforeImport);
                        }
                    });
                } else {
                    showMultiSourceChooser(entries, new Runnable() {
                        public void run() {
                            probeNextSource(importing, index, succeeded, activeBeforeImport);
                        }
                    });
                }
            }

            public void onError(Exception error) {
                if (!isUiReady()) return;
                index[0]++;
                Toast.makeText(getActivity(), "接口检测失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
                probeNextSource(importing, index, succeeded, activeBeforeImport);
            }
        });
    }

    private void showMultiSourceChooser(final List<SourceRepository.MultiSourceEntry> entries,
                                        final Runnable onFinished) {
        final Activity activity = getActivity();
        if (activity == null) return;
        final ScrollView scroll = new ScrollView(activity);
        final LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        final float density = activity.getResources().getDisplayMetrics().density;
        final int sidePadding = Math.round(16 * density);
        final int rowPadding = Math.round(8 * density);
        list.setPadding(sidePadding, rowPadding / 2, sidePadding, rowPadding / 2);
        final ArrayList<CheckBox> boxes = new ArrayList<CheckBox>();
        for (final SourceRepository.MultiSourceEntry entry : entries) {
            final CheckBox box = new CheckBox(activity);
            box.setText(entry.name + "\n" + entry.url);
            box.setTextSize(16);
            box.setPadding(0, rowPadding, 0, rowPadding);
            box.setChecked(true);
            list.addView(box);
            boxes.add(box);
        }
        scroll.addView(list);
        final boolean[] allChecked = new boolean[]{true};
        new AlertDialog.Builder(activity)
                .setTitle("发现多仓接口（" + entries.size() + " 个）")
                .setView(scroll)
                .setNeutralButton("全选/全不选", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        allChecked[0] = !allChecked[0];
                        for (CheckBox box : boxes) box.setChecked(allChecked[0]);
                    }
                })
                .setPositiveButton("导入所选", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        ArrayList<SourceRepository.MultiSourceEntry> selected =
                                new ArrayList<SourceRepository.MultiSourceEntry>();
                        for (int i = 0; i < boxes.size(); i++) {
                            if (boxes.get(i).isChecked()) selected.add(entries.get(i));
                        }
                        importSelectedSources(selected, onFinished);
                    }
                })
                .setNegativeButton("跳过", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { onFinished.run(); }
                })
                .show();
    }

    private void importSelectedSources(final List<SourceRepository.MultiSourceEntry> selected,
                                       final Runnable onFinished) {
        if (selected.isEmpty()) {
            Toast.makeText(getActivity(), "未选择任何接口", Toast.LENGTH_SHORT).show();
            onFinished.run();
            return;
        }
        final int[] remaining = new int[]{selected.size()};
        final int[] succeeded = new int[]{0};
        for (SourceRepository.MultiSourceEntry entry : selected) {
            repository.importMultiSource(Collections.singletonList(entry),
                    new SourceRepository.Callback<SourceRecord>() {
                        public void onSuccess(SourceRecord record) {
                            succeeded[0]++;
                            finishMultiSourceImport(remaining, succeeded, selected.size(), onFinished);
                        }

                        public void onError(Exception error) {
                            finishMultiSourceImport(remaining, succeeded, selected.size(), onFinished);
                        }
                    });
        }
    }

    private void finishMultiSourceImport(int[] remaining, int[] succeeded, int total, Runnable onFinished) {
        if (!isUiReady()) return;
        remaining[0]--;
        if (remaining[0] > 0) return;
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
        Toast.makeText(getActivity(), "已导入 " + succeeded[0] + "/" + total + " 个多仓配置源", Toast.LENGTH_LONG).show();
        onFinished.run();
    }
    private void updateSource(SourceRecord record, String address) {
        currentRecord = record;
        repository.update(record, address, sourceCallback("配置已保存并同步"));
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
    }

    private SourceRepository.Callback<SourceRecord> sourceCallback(final String successMessage) {
        return new SourceRepository.Callback<SourceRecord>() {
            public void onSuccess(SourceRecord record) {
                if (!isUiReady()) return;
                currentRecord = record;
                sourceAdapter.notifyDataSetChanged();
                refreshSourceSummary();
                updateMainStatus();
                Toast.makeText(getActivity(), successMessage, Toast.LENGTH_SHORT).show();
            }

            public void onError(Exception error) {
                if (!isUiReady()) return;
                sourceAdapter.notifyDataSetChanged();
                refreshSourceSummary();
                updateMainStatus();
                if (error instanceof SourceRepository.SyncCancelledException) return;
                Toast.makeText(getActivity(), error.getMessage(), Toast.LENGTH_LONG).show();
            }
        };
    }

    private void refreshCurrent() {
        if (currentRecord == null) {
            Toast.makeText(getActivity(), "请先添加配置接口", Toast.LENGTH_SHORT).show();
            return;
        }
        repository.refresh(currentRecord, sourceCallback("当前配置已刷新"));
        refreshSourceSummary();
    }

    private void refreshAll() {
        final List<SourceRecord> records = repository.all();
        if (records.isEmpty()) {
            Toast.makeText(getActivity(), "请先添加配置接口", Toast.LENGTH_SHORT).show();
            return;
        }
        final int[] remaining = new int[]{records.size()};
        final int[] succeeded = new int[]{0};
        final int[] changed = new int[]{0};
        for (final SourceRecord record : records) {
            final long previousRevision = record.revision;
            repository.refresh(record, new SourceRepository.Callback<SourceRecord>() {
                public void onSuccess(SourceRecord value) {
                    succeeded[0]++;
                    if (value.revision != previousRevision) changed[0]++;
                    finishRefresh(remaining, succeeded, changed);
                }

                public void onError(Exception error) { finishRefresh(remaining, succeeded, changed); }
            });
        }
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
    }

    private void finishRefresh(int[] remaining, int[] succeeded, int[] changed) {
        if (!isUiReady()) return;
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
        remaining[0]--;
        if (remaining[0] == 0) {
            updateMainStatus();
            Toast.makeText(getActivity(), "同步完成：" + succeeded[0] + "/" + repository.all().size()
                    + " 个成功，发现 " + changed[0] + " 个配置更新", Toast.LENGTH_LONG).show();
        }
    }

    private void selectSource(SourceRecord record) {
        currentRecord = record;
        repository.setActive(record);
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
        updateMainStatus();
        if (record.rawConfig.length() == 0) repository.refresh(record, sourceCallback("配置已同步并启用"));
    }

    private void confirmDelete() {
        if (currentRecord == null) return;
        final SourceRecord deleting = currentRecord;
        new AlertDialog.Builder(getActivity())
                .setTitle("删除配置接口")
                .setMessage("确定删除“" + deleting.name + "”吗？此操作不会删除远端接口。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        currentRecord = repository.remove(deleting);
                        sourceAdapter.notifyDataSetChanged();
                        refreshSourceSummary();
                        updateMainStatus();
                        Toast.makeText(getActivity(), "配置已删除", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void refreshSourceSummary() {
        currentRecord = repository.active();
        sourceHistoryValue.setText(repository.all().size() + " 个 · 12小时  >");
        refreshSourceAutoUpdateValue();
        refreshManifestStatus();
        boolean enabled = currentRecord != null;
        editSourceButton.setEnabled(enabled);
        deleteSourceButton.setEnabled(enabled);
        editSourceButton.setAlpha(enabled ? 1f : 0.45f);
        deleteSourceButton.setAlpha(enabled ? 1f : 0.45f);
        refreshSiteValue();
        if (!enabled) {
            currentSourceValue.setText("未设置  >");
            sourceAddressValue.setText("添加配置  >");
            sourceStateValue.setText("未同步  >");
            sourceStateValue.setTextColor(getResources().getColor(R.color.warning));
            sourceStats.setText("添加后会同步并校验 TVBox 配置内容");
            sourceSummarySignature = buildSourceSummarySignature(null);
            return;
        }
        currentSourceValue.setText(currentRecord.name + "  >");
        sourceAddressValue.setText(currentRecord.url + "  >");
        sourceStateValue.setText(currentRecord.state + "  >");
        sourceStateValue.setTextColor(getResources().getColor("内容可用".equals(currentRecord.state) ? R.color.success : R.color.warning));
        if (currentRecord.rawConfig.length() == 0) {
            sourceStats.setText("配置尚未同步，按确定键刷新当前配置");
            sourceSummarySignature = buildSourceSummarySignature(currentRecord);
            return;
        }
        try {
            String baseUrl = currentRecord.resolvedUrl.length() == 0 ? currentRecord.url : currentRecord.resolvedUrl;
            TVBoxConfig config = TVBoxConfigParser.parse(baseUrl, currentRecord.rawConfig);
            String synced = currentRecord.updatedAt == 0 ? "未同步" : formatDateTime(currentRecord.updatedAt);
            sourceStats.setText(config.sites.size() + " 个点播站点 · " + config.lives.size() + " 组直播 · "
                    + config.parses.size() + " 个解析 · Spider " + mark(config.spider.length() > 0) + " · " + synced);
        } catch (Exception error) {
            sourceStats.setText("配置解析失败：" + error.getMessage());
        }
        sourceSummarySignature = buildSourceSummarySignature(currentRecord);
    }

    private void refreshSiteValue() {
        if (siteValue == null) return;
        SourceRecord record = repository.active();
        if (record == null || record.rawConfig.length() == 0) {
            siteValue.setText("自动选择  >");
            return;
        }
        String key = repository.chosenSite(record.id);
        boolean manual = key.length() > 0;
        if (!manual) key = repository.preferredSite(record.id);
        if (key.length() == 0) {
            siteValue.setText("自动选择  >");
            return;
        }
        String name = key;
        String fallback = "";
        boolean playable = true;
        try {
            TVBoxConfig config = parseActiveConfig(record);
            TVBoxSite site = config.findSite(key);
            if (site != null) {
                playable = isPlayableHere(site);
                if (site.name.length() > 0) name = site.name;
            }
            if (!playable && manual) {
                // 以前选的插件源在这台机器上跑不起来，改按自动挑源展示
                manual = false;
                String auto = repository.preferredSite(record.id);
                if (auto.length() > 0) {
                    TVBoxSite autoSite = config.findSite(auto);
                    key = auto;
                    name = autoSite != null && autoSite.name.length() > 0 ? autoSite.name : auto;
                }
            }
            if (manual) {
                String effective = ContentRepository.get(getActivity()).effectiveHomeSite(record.id);
                if (effective.length() > 0 && !effective.equals(key)) {
                    TVBoxSite alt = config.findSite(effective);
                    fallback = alt != null && alt.name.length() > 0 ? alt.name : effective;
                }
            }
        } catch (Exception ignored) {
        }
        String text = (manual ? "" : "自动 · ") + name;
        if (!playable) text = text + "（插件源）";
        if (fallback.length() > 0) text = text + "（暂用 " + fallback + "）";
        siteValue.setText(text + "  >");
        android.util.Log.i("ShijieTV", "影源行显示：" + text + " key=" + key);
    }

    private TVBoxConfig parseActiveConfig(SourceRecord record) throws Exception {
        String baseUrl = record.resolvedUrl.length() == 0 ? record.url : record.resolvedUrl;
        return TVBoxConfigParser.parse(baseUrl, record.rawConfig);
    }

    /** 这台机器上真能出内容的源：排除 Spider 插件源和没有直连接口的条目。 */
    private boolean isPlayableHere(TVBoxSite site) {
        return ContentRepository.isPlayableSite(site);
    }

    private void showSitePicker() {
        final SourceRecord record = repository.active();
        if (record == null) {
            Toast.makeText(getActivity(), "先添加一条配置", Toast.LENGTH_SHORT).show();
            return;
        }
        if (record.rawConfig.length() == 0) {
            Toast.makeText(getActivity(), "这条配置还没同步，先去刷新它", Toast.LENGTH_SHORT).show();
            return;
        }
        final TVBoxConfig config;
        try {
            config = parseActiveConfig(record);
        } catch (Exception error) {
            Toast.makeText(getActivity(), "配置解析失败：" + error.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        if (config.sites.isEmpty()) {
            Toast.makeText(getActivity(), "这条配置里没有点播影源", Toast.LENGTH_SHORT).show();
            return;
        }
        String preferred = repository.chosenSite(record.id);
        if (preferred.length() == 0) preferred = repository.preferredSite(record.id);
        // 只列本机能播的源：Spider 插件源多数在 Android 4.1 上跑不起来，没有直连接口的也排掉
        final List<TVBoxSite> usable = new ArrayList<TVBoxSite>();
        int hidden = 0;
        for (TVBoxSite site : config.sites) {
            if (isPlayableHere(site)) usable.add(site);
            else hidden++;
        }
        if (usable.isEmpty()) {
            Toast.makeText(getActivity(), "这条配置里没有本机可播放的影源（" + hidden + " 个 Spider/插件源已过滤）", Toast.LENGTH_LONG).show();
            return;
        }
        final String[] labels = new String[usable.size()];
        int checked = -1;
        for (int i = 0; i < usable.size(); i++) {
            TVBoxSite site = usable.get(i);
            String label = site.name.length() == 0 ? site.key : site.name;
            if (!site.searchable) label = label + "（不可搜索）";
            if (preferred.equals(site.key)) {
                checked = i;
                label = "✓ " + label;
            }
            labels[i] = label;
        }
        String title = record.name + " · 可播影源 " + usable.size() + " 个";
        if (hidden > 0) title = title + "（已滤除 " + hidden + " 个不支持）";
        final String dialogTitle = title;
        android.util.Log.i("ShijieTV", "影源列表打开：" + dialogTitle + "，当前 " + preferred);
        new AlertDialog.Builder(getActivity())
                .setTitle(dialogTitle)
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        TVBoxSite site = usable.get(which);
                        ContentRepository.get(getActivity()).selectHomeSite(record.id, site.key);
                        android.util.Log.i("ShijieTV", "影源已切换：" + (site.name.length() == 0 ? site.key : site.name) + " key=" + site.key);
                        dialog.dismiss();
                        refreshSourceSummary();
                        Toast.makeText(getActivity(), "已切到影源：" + (site.name.length() == 0 ? site.key : site.name), Toast.LENGTH_SHORT).show();
                        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).showHome();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshSourceSummaryIfChanged() {
        if (!isUiReady()) return;
        SourceRecord active = repository.active();
        String signature = buildSourceSummarySignature(active);
        if (signature.equals(sourceSummarySignature)) return;
        currentRecord = active;
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
        updateMainStatus();
    }

    private String buildSourceSummarySignature(SourceRecord record) {
        StringBuilder value = new StringBuilder();
        value.append(repository.all().size()).append('|')
                .append(repository.isAutoRefreshInProgress()).append('|')
                .append(repository.lastAutoRefreshAt()).append('|')
                .append(repository.lastAutoRefreshSucceeded()).append('|')
                .append(repository.lastAutoRefreshTotal());
        if (record == null) return value.toString();
        value.append('|').append(repository.chosenSite(record.id))
                .append('|').append(repository.preferredSite(record.id));
        if (getActivity() != null) {
            value.append('|').append(ContentRepository.get(getActivity()).effectiveHomeSite(record.id));
        }
        return value.append('|').append(record.id)
                .append('|').append(record.name)
                .append('|').append(record.url)
                .append('|').append(record.state)
                .append('|').append(record.revision)
                .append('|').append(record.updatedAt)
                .append('|').append(record.rawConfig.length())
                .toString();
    }

    private void refreshSourceAutoUpdateValue() {
        if (repository.isAutoRefreshInProgress()) {
            sourceAutoUpdateValue.setText("更新中  >");
            sourceAutoUpdateValue.setTextColor(getResources().getColor(R.color.warning));
            return;
        }
        long last = repository.lastAutoRefreshAt();
        if (last == 0L) {
            sourceAutoUpdateValue.setText("每 12 小时  >");
        } else {
            sourceAutoUpdateValue.setText("最近 " + formatDateTime(last) + "  >");
        }
        sourceAutoUpdateValue.setTextColor(getResources().getColor(R.color.text_secondary));
    }

    private void refreshManifestStatus() {
        if (manifestStateValue == null) return;
        long checkedAt = repository.manifestCheckedAt();
        String error = repository.manifestLastError();
        String address = repository.manifestResolvedUrl();
        if (address.length() == 0) address = repository.manifestUrl();

        if (checkedAt <= 0L) {
            manifestStateValue.setText("尚未检查  >");
            manifestStateValue.setTextColor(getResources().getColor(R.color.text_secondary));
            manifestDetail.setText("应用会每 6 小时自动检查一次远端清单");
            return;
        }
        if (error.length() == 0) {
            manifestStateValue.setText("自动更新正常  >");
            manifestStateValue.setTextColor(getResources().getColor(R.color.text_secondary));
            manifestDetail.setText("清单 " + repository.manifestSourceCount() + " 个 · 本地 "
                    + repository.all().size() + " 个 · " + formatDateTime(checkedAt));
        } else {
            manifestStateValue.setText("清单不可达  >");
            manifestStateValue.setTextColor(getResources().getColor(R.color.warning));
            manifestDetail.setText(shorten(error, 46));
        }
    }

    private static String shorten(String text, int limit) {
        if (text == null) return "";
        String value = text.trim();
        return value.length() <= limit ? value : value.substring(0, limit) + "…";
    }

    private void showManifestStatus() {
        long checkedAt = repository.manifestCheckedAt();
        String error = repository.manifestLastError();
        final String resolved = repository.manifestResolvedUrl();
        StringBuilder detail = new StringBuilder();
        detail.append("已生效地址：").append(resolved.length() > 0 ? resolved : "无（还在尝试候选地址）");
        detail.append("\n清单版本：").append(repository.manifestVersion())
                .append("　条目：").append(repository.manifestSourceCount());
        detail.append("\n上次检查：").append(checkedAt <= 0L ? "尚未检查" : formatDateTime(checkedAt));
        detail.append("\n更新周期：每 6 小时自动检查，失败自动尝试下一个镜像地址");
        if (error.length() > 0) detail.append("\n\n最近一次错误：").append(error);

        new AlertDialog.Builder(getActivity())
                .setTitle("自动源清单")
                .setMessage(detail.toString())
                .setNegativeButton("关闭", null)
                .setPositiveButton("立即检查", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        Toast.makeText(getActivity(), "正在检查远端清单…", Toast.LENGTH_SHORT).show();
                        SourceMaintenance.runAsync(getActivity(), true, new SourceMaintenance.Callback() {
                            public void onFinished(SourceMaintenance.Summary summary) {
                                if (!isUiReady()) return;
                                currentRecord = repository.active();
                                sourceAdapter.notifyDataSetChanged();
                                refreshSourceSummary();
                                refreshManifestStatus();
                                String result = summary.manifestError.length() > 0
                                        ? "清单更新失败：" + summary.manifestError
                                        : "清单已更新：新增 " + summary.manifestAdded
                                        + " / 下线 " + summary.manifestRemoved
                                        + "，可用源 " + summary.healthySources + " 个";
                                Toast.makeText(getActivity(), result, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                })
                .show();
    }

    private void showSourceAutoUpdateStatus() {
        long last = repository.lastAutoRefreshAt();
        String detail = last == 0L
                ? "尚未完成首次自动更新。应用会在启动后检查配置列表，并自动同步超过 12 小时未更新的配置。"
                : "最近自动更新：" + formatDateTime(last)
                + "\n结果：" + repository.lastAutoRefreshSucceeded() + "/" + repository.lastAutoRefreshTotal()
                + " 个配置同步成功。";
        new AlertDialog.Builder(getActivity())
                .setTitle("配置列表自动更新")
                .setMessage(detail)
                .setNegativeButton("关闭", null)
                .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { refreshAll(); }
                })
                .show();
    }

    private static String formatDateTime(long timestamp) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(timestamp));
    }

    public void onSourcesAutoRefreshed(SourceRepository.AutoRefreshSummary summary) {
        if (!isUiReady()) return;
        currentRecord = repository.active();
        sourceAdapter.notifyDataSetChanged();
        refreshSourceSummary();
    }

    private void showCastPairing() {
        final Activity activity = getActivity();
        if (activity == null) return;
        castManager = CastManager.get(activity);
        final String address;
        try {
            address = castManager.start();
        } catch (Exception error) {
            Toast.makeText(activity, "无法启动手机投屏：" + error.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        refreshCastPhoneValue();
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_cast_pairing, null, false);
        ImageView qrCode = (ImageView) content.findViewById(R.id.cast_qr_code);
        TextView pairingAddress = (TextView) content.findViewById(R.id.cast_pairing_address);
        final TextView status = (TextView) content.findViewById(R.id.cast_status);
        pairingAddress.setText(address);
        try {
            qrCode.setImageBitmap(QrCodeBitmap.create(address, 512));
        } catch (Exception error) {
            castManager.stop();
            refreshCastPhoneValue();
            Toast.makeText(activity, "无法生成投屏二维码：" + error.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        castDialog = new AlertDialog.Builder(activity)
                .setTitle("手机投屏")
                .setView(content)
                .setNegativeButton("关闭", null)
                .setPositiveButton("停止服务", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (castManager != null) castManager.stop();
                        refreshCastPhoneValue();
                    }
                })
                .create();
        castDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) {
                if (castDialog != null) castDialog = null;
            }
        });
        castDialog.show();
        status.setText(castManager.isRunning() ? "等待手机连接" : "投屏服务已停止");
    }

    private void refreshCastPhoneValue() {
        if (castPhoneValue == null || getActivity() == null) return;
        CastManager manager = castManager == null ? CastManager.get(getActivity()) : castManager;
        castPhoneValue.setText(manager.isRunning() ? "服务已开启  >" : "扫码连接  >");
    }

    private void showLanPairing(final EditText target) {
        final Activity activity = getActivity();
        if (activity == null) return;
        dismissPairingDialog();
        String lanAddress = LanPairingServer.findLanIpv4Address();
        if (lanAddress.length() == 0) {
            Toast.makeText(activity, "未找到局域网地址，请确认电视已连接网络", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            pairingServer = LanPairingServer.start(lanAddress, new LanPairingServer.Listener() {
                public void onConfigSubmitted(final String configUrl) {
                    activity.runOnUiThread(new Runnable() {
                        public void run() { applyPhoneSubmission(target, configUrl); }
                    });
                }
            });
            View content = LayoutInflater.from(activity).inflate(R.layout.dialog_lan_pairing, null, false);
            ImageView qrCode = (ImageView) content.findViewById(R.id.pairing_qr_code);
            TextView pairingAddress = (TextView) content.findViewById(R.id.pairing_address);
            pairingStatus = (TextView) content.findViewById(R.id.pairing_status);
            pairingAddress.setText(pairingServer.getPairingUrl());
            qrCode.setImageBitmap(QrCodeBitmap.create(pairingServer.getPairingUrl(), 512));
            final AlertDialog dialog = new AlertDialog.Builder(activity)
                    .setTitle("手机录入配置")
                    .setView(content)
                    .setNegativeButton("关闭", null)
                    .create();
            pairingDialog = dialog;
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                public void onDismiss(DialogInterface ignored) {
                    if (pairingDialog == dialog) {
                        pairingDialog = null;
                        pairingStatus = null;
                        stopPairingServer();
                    }
                }
            });
            dialog.show();
        } catch (Exception error) {
            stopPairingServer();
            Toast.makeText(activity, "无法启动手机录入：" + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void applyPhoneSubmission(EditText target, String configUrl) {
        if (!isUiReady()) return;
        target.setText(configUrl);
        target.setSelection(configUrl.length());
        target.requestFocus();
        if (pairingStatus != null) {
            pairingStatus.setText("已接收，配置接口已填入电视");
            pairingStatus.setTextColor(getResources().getColor(R.color.success));
        }
        Toast.makeText(getActivity(), "手机已填入配置接口，请确认同步", Toast.LENGTH_SHORT).show();
        final AlertDialog acceptedDialog = pairingDialog;
        if (acceptedDialog != null) target.postDelayed(new Runnable() {
            public void run() {
                if (pairingDialog == acceptedDialog) acceptedDialog.dismiss();
            }
        }, 500);
    }

    private void showDnsApiEditor() {
        final LinearLayout fields = new LinearLayout(getActivity());
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(24, 0, 24, 0);
        final EditText primary = new EditText(getActivity());
        primary.setSingleLine(true);
        primary.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        primary.setHint("首选 DNS服务器，例如 8.8.8.8");
        primary.setText(DnsApiSettings.getPrimary(getActivity()));
        final EditText secondary = new EditText(getActivity());
        secondary.setSingleLine(true);
        secondary.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        secondary.setHint("备用 DNS服务器，例如 114.114.114.114");
        secondary.setText(DnsApiSettings.getSecondary(getActivity()));
        fields.addView(primary, new LinearLayout.LayoutParams(-1, -2));
        fields.addView(secondary, new LinearLayout.LayoutParams(-1, -2));
        if (primary.length() > 0) primary.setSelection(primary.length());
        final AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setTitle("请求级 DNS")
                .setMessage("仅影响本应用的网络请求，不修改电视系统 DNS。请填写 DNS 服务器 IP 地址，不能填写域名或 URL。首选服务器失败时使用备用服务器；全部留空使用系统 DNS。")
                .setView(fields)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface ignored) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        String primaryValue = primary.getText().toString().trim();
                        String secondaryValue = secondary.getText().toString().trim();
                        if (!DnsApiSettings.isValid(primaryValue)) {
                            primary.setError("请输入有效的 DNS IP 地址，不能填写域名或 URL");
                            primary.requestFocus();
                            return;
                        }
                        if (!DnsApiSettings.isValid(secondaryValue)) {
                            secondary.setError("请输入有效的 DNS IP 地址，不能填写域名或 URL");
                            secondary.requestFocus();
                            return;
                        }
                        DnsApiSettings.set(getActivity(), primaryValue, secondaryValue);
                        dialog.dismiss();
                        refreshDnsApi();
                        Toast.makeText(getActivity(), primaryValue.length() == 0 && secondaryValue.length() == 0
                                ? "已使用系统 DNS" : "请求级 DNS 已保存", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        dialog.show();
    }

    private void showEndpointEditor() {
        final EditText input = new EditText(getActivity());
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("192.168.1.10:8000/dist 或完整接口");
        input.setText(UpdateManager.getManifestUrl(getActivity()));
        input.setPadding(24, 8, 24, 8);
        if (input.length() > 0) input.setSelection(input.length());
        final AlertDialog dialog = new AlertDialog.Builder(getActivity())
                .setTitle("更新来源")
                .setMessage("可填写电脑 IP、端口和 APK 目录，应用会读取目录中的 update.json；也可填写完整更新接口。留空可停用更新检查。")
                .setView(input)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface ignored) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        String value = input.getText().toString().trim();
                        if (value.length() > 0 && !UpdateManager.isValidManifestUrl(value)) {
                            input.setError("请输入有效的电脑 IP、目录或 HTTP/HTTPS 更新接口");
                            input.requestFocus();
                            return;
                        }
                        try { value = UpdateManager.normalizeManifestUrl(value); }
                        catch (Exception ignored) { }
                        UpdateManager.setManifestUrl(getActivity(), value);
                        dialog.dismiss();
                        refreshEndpoint();
                        Toast.makeText(getActivity(), value.length() == 0 ? "已停用更新检查" : "更新来源已保存", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        dialog.show();
    }

    private void checkForUpdates() {
        if (UpdateManager.getManifestUrl(getActivity()).length() == 0) {
            Toast.makeText(getActivity(), "请先配置更新来源", Toast.LENGTH_LONG).show();
            showEndpointEditor();
            return;
        }
        checkButton.setEnabled(false);
        checkButton.setAlpha(0.45f);
        UpdateManager.checkNow(getActivity(), new UpdateManager.CheckListener() {
            public void onStatus(String message, boolean error, boolean finished) {
                if (!isAdded()) return;
                updateStatus.setText(message);
                updateStatus.setTextColor(getResources().getColor(error ? R.color.warning : R.color.text_secondary));
                if (finished) {
                    checkButton.setEnabled(true);
                    checkButton.setAlpha(1f);
                }
            }
        });
    }

    private void refreshEndpoint() {
        String value = UpdateManager.getManifestUrl(getActivity());
        endpoint.setText(value.length() == 0 ? "未配置  >" : value + "  >");
        boolean auto = UpdateManager.isAutoCheckEnabled(getActivity());
        autoUpdateValue.setText(auto ? "已开启  >" : "已关闭  >");
        updateStatus.setText(value.length() == 0 ? "配置电脑更新目录或更新接口后可检查新版本"
                : auto ? "启动后每 24 小时自动检查一次" : "自动检查已关闭");
        updateStatus.setTextColor(getResources().getColor(value.length() == 0 ? R.color.warning : R.color.text_secondary));
    }

    private void refreshDnsApi() {
        if (dnsApiValue == null || getActivity() == null) return;
        dnsApiValue.setText(DnsApiSettings.summary(getActivity()) + "  >");
    }

    private void dismissPairingDialog() {
        AlertDialog dialog = pairingDialog;
        pairingDialog = null;
        pairingStatus = null;
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
        }
        stopPairingServer();
    }

    private void stopPairingServer() {
        LanPairingServer server = pairingServer;
        pairingServer = null;
        if (server != null) server.stop();
    }

    @Override
    public void onResume() {
        super.onResume();
        sourceSummarySignature = "";
        refreshSourceSummaryIfChanged();
        refreshDnsApi();
        refreshSkinTemplateValue();
        cacheHandler.removeCallbacks(cacheSizeTicker);
        cacheSizeTicker.run();
    }

    @Override
    public void onPause() {
        cacheHandler.removeCallbacks(cacheSizeTicker);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        cacheHandler.removeCallbacks(cacheSizeTicker);
        dismissPairingDialog();
        if (castDialog != null) castDialog.dismiss();
        if (sourcePickerDialog != null) sourcePickerDialog.dismiss();
        if (liveSourcePickerDialog != null) liveSourcePickerDialog.dismiss();
        sourceAdapter = null;
        liveSourceAdapter = null;
        super.onDestroyView();
    }

    private void updateMainStatus() {
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).updateSourceStatus();
    }

    private boolean isUiReady() {
        return isAdded() && getActivity() != null && sourceAdapter != null;
    }

    private String mark(boolean value) { return value ? "有" : "无"; }
}
