package com.shijie.tv.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Fragment;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.LibraryDatabase;
import com.shijie.tv.data.PinyinSearchIndex;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.data.SkinTemplatePreferences;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.tvbox.TVBoxContentParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class SearchFragment extends Fragment {
    private static final int RESULT_GRID_ROW_HEIGHT_DP = 320;
    private static final int RECOMMENDATION_GRID_ROW_HEIGHT_DP = 320;
    private static final String STATE_KEYWORD = "search_keyword";
    private static final String STATE_STATUS = "search_status";
    private static final String STATE_ERROR = "search_error";
    private static final String STATE_RETRY = "search_retry";
    private static final String STATE_SOURCE_ID = "search_source_id";
    private static final String STATE_SOURCE_NAME = "search_source_name";
    private static final String STATE_CHINESE_MODE = "search_chinese_mode";
    private static final String STATE_HAS_SEARCHED = "search_has_searched";
    private static final String[][] SEARCH_KEYS = new String[][]{
            {"A", "B", "C", "D", "E", "F"},
            {"G", "H", "I", "J", "K", "L"},
            {"M", "N", "O", "P", "Q", "R"},
            {"S", "T", "U", "V", "W", "X"},
            {"Y", "Z", "1", "2", "3", "4"},
            {"5", "6", "7", "8", "9", "0"}
    };

    private final ArrayList<MediaEntry> currentItems = new ArrayList<MediaEntry>();
    private EditText input;
    private Button searchButton;
    private ScrollView resultsScroll;
    private TextView status;
    private ProgressBar progress;
    private TextView sourceCount;
    private TextView resultSummary;
    private TextView emptyState;
    private LinearLayout sourceList;
    private LinearLayout sourceChips;
    private LinearLayout recommendSection;
    private GridView recommendGrid;
    private LinearLayout resultSection;
    private LinearLayout resultGroups;
    private PosterAdapter adapter;
    private PosterAdapter recommendationAdapter;
    private ContentRepository.SearchHandle searchHandle;
    private Dialog keyboardDialog;
    private View candidateSection;
    private LinearLayout candidateRow;
    private String currentKeyword = "";
    private String statusText = "";
    private String selectedSourceId = "";
    private String selectedSourceName = "";
    private boolean statusError;
    private boolean searching;
    private boolean retryOnCreate;
    private boolean chineseInputMode = true;
    private boolean hasSearched;
    private boolean recommendationRequestInFlight;
    private boolean recommendationsLoaded;
    private int requestGeneration;
    private int recommendationGeneration;
    private final Map<String, Integer> resultCounts = new HashMap<String, Integer>();

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) return;
        currentKeyword = state.getString(STATE_KEYWORD, "");
        statusText = state.getString(STATE_STATUS, "");
        statusError = state.getBoolean(STATE_ERROR, false);
        retryOnCreate = state.getBoolean(STATE_RETRY, false);
        selectedSourceId = state.getString(STATE_SOURCE_ID, "");
        selectedSourceName = state.getString(STATE_SOURCE_NAME, "");
        chineseInputMode = state.getBoolean(STATE_CHINESE_MODE, true);
        hasSearched = state.getBoolean(STATE_HAS_SEARCHED, currentKeyword.length() > 0);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        int layout = SkinTemplatePreferences.CINEMA.equals(SkinTemplatePreferences.get(getActivity()))
                ? R.layout.fragment_search_cinema : R.layout.fragment_search;
        View view = inflater.inflate(layout, container, false);
        input = (EditText) view.findViewById(R.id.search_input);
        searchButton = (Button) view.findViewById(R.id.search_button);
        resultsScroll = (ScrollView) view.findViewById(R.id.search_results_scroll);
        status = (TextView) view.findViewById(R.id.search_status);
        progress = (ProgressBar) view.findViewById(R.id.search_progress);
        sourceCount = (TextView) view.findViewById(R.id.search_source_count);
        resultSummary = (TextView) view.findViewById(R.id.search_result_summary);
        emptyState = (TextView) view.findViewById(R.id.search_empty);
        sourceList = (LinearLayout) view.findViewById(R.id.search_source_list);
        sourceChips = (LinearLayout) view.findViewById(R.id.search_source_chips);
        recommendSection = (LinearLayout) view.findViewById(R.id.search_recommend_section);
        recommendGrid = (GridView) view.findViewById(R.id.search_recommend_grid);
        resultSection = (LinearLayout) view.findViewById(R.id.search_results_section);
        resultGroups = (LinearLayout) view.findViewById(R.id.search_result_groups);
        adapter = new PosterAdapter(getActivity(), null, true);
        recommendationAdapter = new PosterAdapter(getActivity(), new PosterAdapter.OnPosterClickListener() {
            public void onPosterClick(MediaEntry item) {
                if (isAdded() && getActivity() != null) ((MainActivity) getActivity()).showDetail(item);
            }
        });
        recommendationAdapter.attachTo(recommendGrid);
        PinyinSearchIndex.add(getActivity(), LibraryDatabase.get(getActivity()).list("history"));
        PinyinSearchIndex.add(getActivity(), LibraryDatabase.get(getActivity()).list("favorite"));
        buildRecommendations();
        buildSourceNavigation();
        input.setText(currentKeyword);
        if (currentKeyword.length() > 0) input.setSelection(currentKeyword.length());
        prepareInputForPanel();

        searchButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { search(); }
        });
        input.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSearchKeyboard(); }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView view, int actionId, KeyEvent event) {
                boolean action = actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE;
                boolean enter = event != null
                        && (event.getAction() == KeyEvent.ACTION_DOWN || event.getAction() == KeyEvent.ACTION_UP)
                        && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER);
                if (!action && !enter) return false;
                search();
                return true;
            }
        });
        renderState();
        if (retryOnCreate && currentKeyword.length() > 0) {
            retryOnCreate = false;
            input.post(new Runnable() { public void run() { search(); } });
        }
        if (currentItems.isEmpty()) input.requestFocus();
        else resultsScroll.requestFocus();
        return view;
    }

    private void prepareInputForPanel() {
        if (input == null) return;
        input.setInputType(InputType.TYPE_NULL);
        input.setCursorVisible(false);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (sourceList != null) {
            buildRecommendations();
            buildSourceNavigation();
            renderState();
        }
    }

    private void buildRecommendations() {
        if (recommendGrid == null || recommendationAdapter == null || getActivity() == null) return;
        if (recommendationsLoaded || recommendationRequestInFlight) return;
        if (hasSearched) return;
        recommendationRequestInFlight = true;
        final int generation = ++recommendationGeneration;
        recommendationAdapter.setItems(null);
        final HashSet<String> seen = new HashSet<String>();
        ContentRepository.get(getActivity()).loadRecommendations(
                new ContentRepository.Callback<List<MediaEntry>>() {
                    public void onSuccess(List<MediaEntry> items) {
                        recommendationRequestInFlight = false;
                        recommendationsLoaded = true;
                        if (generation != recommendationGeneration || hasSearched
                                || !isAdded() || recommendationAdapter == null) return;
                        ArrayList<MediaEntry> recommendations = new ArrayList<MediaEntry>();
                        for (MediaEntry item : items) {
                            if (item == null || recommendations.size() >= 36
                                    || !seen.add(recommendationKey(item))) continue;
                            recommendations.add(item);
                        }
                        recommendationAdapter.setItems(recommendations);
                        recommendGrid.post(new Runnable() {
                            public void run() { resizeRecommendationGrid(); }
                        });
                        renderState();
                    }

                    public void onError(Exception error) {
                        recommendationRequestInFlight = false;
                        recommendationsLoaded = true;
                        if (generation == recommendationGeneration && !hasSearched) renderState();
                    }
                });
    }

    private String recommendationKey(MediaEntry item) {
        return item.sourceId + "\n" + item.siteKey + "\n" + item.id + "\n" + item.name;
    }

    private void resizeRecommendationGrid() {
        if (recommendGrid == null || recommendationAdapter == null || recommendGrid.getWidth() <= 0) return;
        int columns = 6;
        int rows = (recommendationAdapter.getCount() + columns - 1) / columns;
        ViewGroup.LayoutParams params = recommendGrid.getLayoutParams();
        params.height = rows * dp(RECOMMENDATION_GRID_ROW_HEIGHT_DP)
                + Math.max(0, rows - 1) * dp(20) + dp(8);
        recommendGrid.setLayoutParams(params);
    }

    private void buildSourceNavigation() {
        if (sourceList == null || sourceChips == null || getActivity() == null) return;
        sourceList.removeAllViews();
        sourceChips.removeAllViews();
        int synced = 0;
        for (SourceRecord source : SourceRepository.get(getActivity()).all()) {
            if (source.rawConfig != null && source.rawConfig.trim().length() > 0) synced++;
        }
        sourceCount.setText(synced + "/" + synced);
        addSourceNavigationItem("", "全部显示");
        for (SourceRecord source : SourceRepository.get(getActivity()).all()) {
            if (source.rawConfig == null || source.rawConfig.trim().length() == 0) continue;
            addSourceNavigationItem(source.id, source.name);
        }
    }

    private void addSourceNavigationItem(final String sourceId, String sourceName) {
        View row = getActivity().getLayoutInflater().inflate(R.layout.item_search_source, sourceList, false);
        TextView dot = (TextView) row.findViewById(R.id.search_source_dot);
        TextView name = (TextView) row.findViewById(R.id.search_source_name);
        TextView count = (TextView) row.findViewById(R.id.search_source_item_count);
        boolean active = sourceId.equals(selectedSourceId);
        row.setSelected(active);
        dot.setTextColor(getResources().getColor(active ? R.color.success : R.color.text_quiet));
        name.setText(sourceName);
        name.setTextColor(getResources().getColor(active ? R.color.text_primary : R.color.text_secondary));
        Integer value = sourceId.length() == 0 ? Integer.valueOf(currentItems.size()) : resultCounts.get(sourceId);
        count.setText(hasSearched && value != null && value > 0 ? String.valueOf(value) : "");
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { selectSource(sourceId); }
        });
        sourceList.addView(row);

        Button chip = (Button) getActivity().getLayoutInflater()
                .inflate(R.layout.item_search_key, sourceChips, false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        params.leftMargin = dp(3);
        params.rightMargin = dp(3);
        chip.setLayoutParams(params);
        chip.setMinWidth(0);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setText(sourceName + (sourceId.length() == 0 && hasSearched ? " · " + currentItems.size() : ""));
        chip.setTextSize(13);
        chip.setSelected(active);
        chip.setBackgroundResource(active
                ? R.drawable.bg_primary_button_selector : R.drawable.bg_secondary_button_selector);
        chip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { selectSource(sourceId); }
        });
        sourceChips.addView(chip);
    }

    private void selectSource(String sourceId) {
        selectedSourceId = sourceId == null ? "" : sourceId;
        selectedSourceName = "";
        if (selectedSourceId.length() > 0 && getActivity() != null) {
            for (SourceRecord source : SourceRepository.get(getActivity()).all()) {
                if (selectedSourceId.equals(source.id)) {
                    selectedSourceName = source.name;
                    break;
                }
            }
        }
        buildSourceNavigation();
        if (hasSearched && input != null && input.getText().toString().trim().length() > 0 && !searching) {
            search();
        }
    }

    private void showSearchKeyboard() {
        if (!isAdded() || getActivity() == null || input == null) return;
        hideKeyboard();
        prepareInputForPanel();
        if (keyboardDialog != null && keyboardDialog.isShowing()) return;
        validateSelectedSource();

        final Dialog dialog = new Dialog(getActivity());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final View content = getActivity().getLayoutInflater().inflate(R.layout.dialog_search_keyboard, null);
        dialog.setContentView(content);
        keyboardDialog = dialog;

        final TextView panelInput = (TextView) content.findViewById(R.id.search_panel_input);
        final Button sourceButton = (Button) content.findViewById(R.id.search_panel_source);
        final Button chineseButton = (Button) content.findViewById(R.id.search_panel_chinese);
        final Button englishButton = (Button) content.findViewById(R.id.search_panel_english);
        candidateSection = content.findViewById(R.id.search_candidate_section);
        candidateRow = (LinearLayout) content.findViewById(R.id.search_candidate_row);
        panelInput.setText(input.getText());
        updateSourceButton(sourceButton);
        updateInputModeButtons(chineseButton, englishButton);
        updateChineseCandidates(panelInput);

        sourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showSourceChooser(sourceButton); }
        });
        content.findViewById(R.id.search_panel_submit).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                syncPanelInput(panelInput);
                dialog.dismiss();
                search();
            }
        });
        content.findViewById(R.id.search_panel_clear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { setSearchText(panelInput, ""); }
        });
        chineseButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                chineseInputMode = true;
                updateInputModeButtons(chineseButton, englishButton);
                updateChineseCandidates(panelInput);
            }
        });
        englishButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                chineseInputMode = false;
                updateInputModeButtons(chineseButton, englishButton);
                updateChineseCandidates(panelInput);
            }
        });
        content.findViewById(R.id.search_panel_remote).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                syncPanelInput(panelInput);
                dialog.dismiss();
                showSystemKeyboard();
            }
        });
        content.findViewById(R.id.search_panel_delete).setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { deleteLastCharacter(panelInput); }
        });

        LinearLayout keyboardRows = (LinearLayout) content.findViewById(R.id.search_keyboard_rows);
        Button firstKey = null;
        for (String[] rowKeys : SEARCH_KEYS) {
            LinearLayout row = new LinearLayout(getActivity());
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (final String key : rowKeys) {
                Button keyButton = (Button) getActivity().getLayoutInflater()
                        .inflate(R.layout.item_search_key, row, false);
                keyButton.setText(key);
                keyButton.setContentDescription(key);
                keyButton.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        setSearchText(panelInput, panelInput.getText().toString() + key);
                    }
                });
                row.addView(keyButton);
                if (firstKey == null) firstKey = keyButton;
            }
            keyboardRows.addView(row);
        }

        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface ignored) {
                if (keyboardDialog == dialog) {
                    keyboardDialog = null;
                    candidateSection = null;
                    candidateRow = null;
                }
            }
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.72f;
            attributes.gravity = Gravity.CENTER;
            window.setAttributes(attributes);
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            int maxWidth = metrics.widthPixels - dp(48);
            window.setLayout(Math.min(dp(620), maxWidth), WindowManager.LayoutParams.WRAP_CONTENT);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        if (firstKey != null) {
            final Button initialKey = firstKey;
            initialKey.post(new Runnable() {
                public void run() { initialKey.requestFocus(); }
            });
        }
    }

    private void setSearchText(TextView panelInput, String value) {
        panelInput.setText(value);
        if (input != null) input.setText(value);
        updateChineseCandidates(panelInput);
    }

    private void updateChineseCandidates(final TextView panelInput) {
        if (candidateSection == null || candidateRow == null || getActivity() == null) return;
        candidateRow.removeAllViews();
        if (!chineseInputMode) {
            candidateSection.setVisibility(View.GONE);
            return;
        }
        List<String> suggestions = PinyinSearchIndex.suggestions(
                getActivity(), panelInput.getText().toString(), 6);
        for (final String suggestion : suggestions) {
            Button button = (Button) getActivity().getLayoutInflater()
                    .inflate(R.layout.item_search_key, candidateRow, false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            params.leftMargin = dp(2);
            params.rightMargin = dp(2);
            button.setLayoutParams(params);
            button.setMinWidth(dp(112));
            button.setText(suggestion);
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { commitChineseCandidate(panelInput, suggestion); }
            });
            candidateRow.addView(button);
        }
        candidateSection.setVisibility(suggestions.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void commitChineseCandidate(TextView panelInput, String suggestion) {
        String value = panelInput.getText().toString();
        int endOfCommittedText = value.length();
        while (endOfCommittedText > 0) {
            char character = value.charAt(endOfCommittedText - 1);
            if (!(character >= 'A' && character <= 'Z'
                    || character >= 'a' && character <= 'z'
                    || character >= '0' && character <= '9')) break;
            endOfCommittedText--;
        }
        setSearchText(panelInput, value.substring(0, endOfCommittedText) + suggestion);
    }

    private void updateInputModeButtons(Button chineseButton, Button englishButton) {
        chineseButton.setSelected(chineseInputMode);
        englishButton.setSelected(!chineseInputMode);
        chineseButton.setBackgroundResource(chineseInputMode
                ? R.drawable.bg_primary_button_selector : R.drawable.bg_secondary_button_selector);
        englishButton.setBackgroundResource(chineseInputMode
                ? R.drawable.bg_secondary_button_selector : R.drawable.bg_primary_button_selector);
        chineseButton.setContentDescription(chineseInputMode ? "当前中文输入" : "切换中文输入");
        englishButton.setContentDescription(chineseInputMode ? "切换英文输入" : "当前英文输入");
    }

    private void syncPanelInput(TextView panelInput) {
        if (input == null) return;
        input.setText(panelInput.getText());
        input.setSelection(input.length());
    }

    private void deleteLastCharacter(TextView panelInput) {
        String value = panelInput.getText().toString();
        if (value.length() == 0) return;
        int start = value.offsetByCodePoints(value.length(), -1);
        setSearchText(panelInput, value.substring(0, start));
    }

    private void showSourceChooser(final Button sourceButton) {
        if (!isAdded() || getActivity() == null) return;
        final ArrayList<SourceRecord> available = new ArrayList<SourceRecord>();
        for (SourceRecord source : SourceRepository.get(getActivity()).all()) {
            if (source.rawConfig != null && source.rawConfig.length() > 0) available.add(source);
        }
        final String[] labels = new String[available.size() + 1];
        labels[0] = getString(R.string.search_source_all);
        int checked = 0;
        for (int i = 0; i < available.size(); i++) {
            SourceRecord source = available.get(i);
            labels[i + 1] = source.name;
            if (source.id.equals(selectedSourceId)) checked = i + 1;
        }
        AlertDialog chooser = new AlertDialog.Builder(getActivity())
                .setTitle(R.string.search_source_select)
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            selectedSourceId = "";
                            selectedSourceName = "";
                        } else {
                            SourceRecord source = available.get(which - 1);
                            selectedSourceId = source.id;
                            selectedSourceName = source.name;
                        }
                        buildSourceNavigation();
                        updateSourceButton(sourceButton);
                        dialog.dismiss();
                        sourceButton.requestFocus();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        chooser.show();
    }

    private void updateSourceButton(Button sourceButton) {
        sourceButton.setText(selectedSourceName.length() == 0
                ? getString(R.string.search_source_select)
                : selectedSourceName);
    }

    private void validateSelectedSource() {
        if (selectedSourceId.length() == 0 || getActivity() == null) return;
        List<SourceRecord> sources = SourceRepository.get(getActivity()).all();
        for (SourceRecord source : sources) {
            if (selectedSourceId.equals(source.id) && source.rawConfig != null && source.rawConfig.length() > 0) return;
        }
        selectedSourceId = "";
        selectedSourceName = "";
    }

    private void showSystemKeyboard() {
        if (input == null || getActivity() == null) return;
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setCursorVisible(true);
        input.requestFocus();
        input.setSelection(input.length());
        input.postDelayed(new Runnable() {
            public void run() {
                if (input == null || getActivity() == null) return;
                InputMethodManager manager = (InputMethodManager) getActivity()
                        .getSystemService(Context.INPUT_METHOD_SERVICE);
                if (manager != null) manager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void search() {
        if (input == null || searching) return;
        final android.app.Activity activity = getActivity();
        if (activity == null || !isAdded()) return;
        final String keyword = input.getText().toString().trim();
        if (keyword.length() == 0) {
            input.setError("请输入搜索内容");
            showSearchKeyboard();
            return;
        }
        validateSelectedSource();
        buildSourceNavigation();
        final int generation = ++requestGeneration;
        ++recommendationGeneration;
        currentKeyword = keyword;
        currentItems.clear();
        resultCounts.clear();
        hasSearched = true;
        statusText = selectedSourceName.length() == 0
                ? "正在搜索多个配置源…"
                : "正在搜索 " + selectedSourceName + "…";
        statusError = false;
        searching = true;
        hideKeyboard();
        prepareInputForPanel();
        renderState();
        if (searchHandle != null) searchHandle.cancel();
        searchHandle = ContentRepository.get(activity).search(keyword, selectedSourceId,
                new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page value) {
                if (generation != requestGeneration || adapter == null || !isAdded()) return;
                if (value == null) {
                    onError(new IllegalStateException("搜索结果为空"));
                    return;
                }
                searching = false;
                currentItems.clear();
                for (MediaEntry item : value.items) {
                    if (item != null) {
                        item.normalize();
                        currentItems.add(item);
                    }
                }
                PinyinSearchIndex.add(activity, value.items);
                rebuildResultCounts();
                if (currentItems.isEmpty()) {
                    statusText = value.failedSources > 0
                            ? "未找到相关内容，" + value.failedSources + " 个配置源暂不可用"
                            : "未找到相关内容";
                } else {
                    int sourceCount = countSources(currentItems);
                    statusText = "找到 " + currentItems.size() + " 条结果 · " + sourceCount + " 个配置源";
                    if (value.failedSources > 0) statusText += " · " + value.failedSources + " 个源暂不可用";
                }
                statusError = false;
                renderState();
                if (resultsScroll != null && !currentItems.isEmpty()) resultsScroll.requestFocus();
            }

            public void onError(Exception error) {
                if (generation != requestGeneration || adapter == null || !isAdded()) return;
                searching = false;
                statusText = error.getMessage() == null ? "搜索失败，请稍后重试" : error.getMessage();
                statusError = true;
                renderState();
                if (isAdded() && getActivity() != null) {
                    Toast.makeText(getActivity(), statusText, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void renderState() {
        if (adapter == null || searchButton == null || progress == null || status == null) return;
        searchButton.setEnabled(!searching);
        searchButton.setText(searching ? "搜索中" : "搜索");
        progress.setVisibility(searching ? View.VISIBLE : View.GONE);
        status.setText(statusText);
        status.setTextColor(getResources().getColor(statusError ? R.color.warning : R.color.text_secondary));
        status.setVisibility(statusText.length() == 0 ? View.GONE : View.VISIBLE);
        if (recommendSection != null) {
            recommendSection.setVisibility(!hasSearched && recommendationAdapter != null
                    && recommendationAdapter.getCount() > 0
                    ? View.VISIBLE : View.GONE);
        }
        if (resultSection != null) resultSection.setVisibility(hasSearched ? View.VISIBLE : View.GONE);
        if (resultSummary != null) {
            resultSummary.setText(searching ? "正在检索全部源" : (hasSearched ? statusText : ""));
        }
        if (hasSearched) renderResultGroups();
    }

    private void rebuildResultCounts() {
        resultCounts.clear();
        for (MediaEntry item : currentItems) {
            if (item == null) continue;
            item.normalize();
            String key = item.sourceId.length() == 0 ? item.sourceLabel() : item.sourceId;
            Integer count = resultCounts.get(key);
            resultCounts.put(key, count == null ? 1 : count + 1);
        }
        buildSourceNavigation();
    }

    private void renderResultGroups() {
        if (resultGroups == null || getActivity() == null) return;
        resultGroups.removeAllViews();
        emptyState.setVisibility(searching || !currentItems.isEmpty() ? View.GONE : View.VISIBLE);
        if (searching) {
            emptyState.setText("正在检索全部已同步源…");
            return;
        }
        if (currentItems.isEmpty()) {
            emptyState.setText(statusError ? "搜索失败，请重试" : "未找到相关内容");
            return;
        }
        LinkedHashMap<String, List<MediaEntry>> groups = new LinkedHashMap<String, List<MediaEntry>>();
        LinkedHashMap<String, String> names = new LinkedHashMap<String, String>();
        for (MediaEntry item : currentItems) {
            if (item == null) continue;
            item.normalize();
            String key = item.sourceId.length() == 0 ? item.sourceLabel() : item.sourceId;
            if (key.length() == 0) key = "unknown";
            List<MediaEntry> values = groups.get(key);
            if (values == null) {
                values = new ArrayList<MediaEntry>();
                groups.put(key, values);
                names.put(key, item.sourceLabel().length() == 0 ? "未知源" : item.sourceLabel());
            }
            values.add(item);
        }
        for (Map.Entry<String, List<MediaEntry>> group : groups.entrySet()) {
            addResultGroup(names.get(group.getKey()), group.getValue());
        }
    }

    private void addResultGroup(String name, List<MediaEntry> items) {
        LinearLayout header = new LinearLayout(getActivity());
        header.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);

        TextView mark = new TextView(getActivity());
        mark.setBackgroundResource(R.drawable.bg_search_mark);
        header.addView(mark, new LinearLayout.LayoutParams(dp(3), dp(17)));

        TextView title = new TextView(getActivity());
        title.setText(name);
        title.setTextColor(getResources().getColor(R.color.text_primary));
        title.setTextSize(14);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.leftMargin = dp(8);
        header.addView(title, titleParams);

        TextView count = new TextView(getActivity());
        count.setText(items.size() + " 条");
        count.setTextColor(getResources().getColor(R.color.text_quiet));
        count.setTextSize(11);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countParams.leftMargin = dp(8);
        header.addView(count, countParams);

        TextView state = new TextView(getActivity());
        state.setText("已同步");
        state.setTextColor(getResources().getColor(R.color.success));
        state.setTextSize(10);
        LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stateParams.gravity = Gravity.RIGHT;
        stateParams.weight = 1;
        header.addView(state, stateParams);
        resultGroups.addView(header);

        final GridView grid = new GridView(getActivity());
        grid.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(RESULT_GRID_ROW_HEIGHT_DP)));
        grid.setColumnWidth(dp(185));
        grid.setHorizontalSpacing(dp(18));
        grid.setVerticalSpacing(dp(20));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setDrawSelectorOnTop(true);
        grid.setSelector(R.drawable.bg_grid_item_selector);
        PosterAdapter groupAdapter = new PosterAdapter(getActivity(), new PosterAdapter.OnPosterClickListener() {
            public void onPosterClick(MediaEntry item) {
                if (isAdded() && getActivity() != null) ((MainActivity) getActivity()).showDetail(item);
            }
        }, true);
        groupAdapter.attachTo(grid);
        groupAdapter.setItems(items);
        resultGroups.addView(grid);
        grid.post(new Runnable() {
            public void run() { resizeResultGrid(grid); }
        });
    }

    private void resizeResultGrid(GridView grid) {
        if (grid == null || grid.getWidth() <= 0 || grid.getAdapter() == null) return;
        int spacing = dp(18);
        int columns = Math.max(1, (grid.getWidth() + spacing) / (dp(185) + spacing));
        int rows = (grid.getAdapter().getCount() + columns - 1) / columns;
        ViewGroup.LayoutParams params = grid.getLayoutParams();
        params.height = rows * dp(RESULT_GRID_ROW_HEIGHT_DP)
                + Math.max(0, rows - 1) * dp(20) + dp(8);
        grid.setLayoutParams(params);
    }

    private int countSources(ArrayList<MediaEntry> items) {
        Set<String> values = new HashSet<String>();
        for (MediaEntry item : items) {
            if (item == null) continue;
            item.normalize();
            String key = item.sourceId.length() > 0 ? item.sourceId : item.sourceLabel();
            if (key.length() > 0) values.add(key);
        }
        return values.size();
    }

    private void hideKeyboard() {
        if (getActivity() == null || input == null) return;
        InputMethodManager manager = (InputMethodManager) getActivity().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null && input.getWindowToken() != null) manager.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (input != null) currentKeyword = input.getText().toString().trim();
        outState.putString(STATE_KEYWORD, currentKeyword);
        boolean retry = currentKeyword.length() > 0;
        outState.putBoolean(STATE_RETRY, retry);
        outState.putString(STATE_STATUS, retry ? "" : statusText);
        outState.putBoolean(STATE_ERROR, statusError);
        outState.putString(STATE_SOURCE_ID, selectedSourceId);
        outState.putString(STATE_SOURCE_NAME, selectedSourceName);
        outState.putBoolean(STATE_CHINESE_MODE, chineseInputMode);
        outState.putBoolean(STATE_HAS_SEARCHED, hasSearched);
    }

    @Override
    public void onDestroyView() {
        requestGeneration++;
        recommendationGeneration++;
        recommendationRequestInFlight = false;
        searching = false;
        if (searchHandle != null) searchHandle.cancel();
        searchHandle = null;
        if (keyboardDialog != null) keyboardDialog.dismiss();
        keyboardDialog = null;
        candidateSection = null;
        candidateRow = null;
        input = null;
        searchButton = null;
        resultsScroll = null;
        status = null;
        progress = null;
        adapter = null;
        recommendationAdapter = null;
        sourceCount = null;
        resultSummary = null;
        emptyState = null;
        sourceList = null;
        sourceChips = null;
        recommendSection = null;
        recommendGrid = null;
        resultSection = null;
        resultGroups = null;
        super.onDestroyView();
    }
}
