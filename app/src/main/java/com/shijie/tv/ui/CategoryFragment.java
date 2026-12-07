package com.shijie.tv.ui;

import android.app.Fragment;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.Button;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.HomeSnapshotStore;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.model.Category;
import com.shijie.tv.model.CategoryFilter;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.tvbox.TVBoxContentParser;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class CategoryFragment extends Fragment {
    private PosterAdapter adapter;
    private GridView grid;
    private LinearLayout categoryRow;
    private LinearLayout filterRows;
    private TextView sectionTitle;
    private TextView sectionCount;
    private TextView emptyView;
    private TextView pageLabel;
    private Button filtersToggle;
    private Button previousPage;
    private Button nextPage;
    private TVBoxContentParser.Page catalog;
    private TVBoxContentParser.Page loadedCategory = new TVBoxContentParser.Page();
    private final Set<String> seenCategoryItems = new HashSet<String>();
    private final Map<String, String> selectedFilters = new LinkedHashMap<String, String>();
    private Category currentCategory;
    private String currentSiteKey = "";
    private int currentPage;
    private boolean categoryLoading;
    private boolean categoryExhausted;
    private boolean filterRowsAvailable;
    private boolean filterRowsCollapsed;
    private int requestGeneration;
    private int viewGeneration;
    private boolean catalogLoading;

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        viewGeneration++;
        View root = inflater.inflate(R.layout.fragment_category, container, false);
        categoryRow = (LinearLayout) root.findViewById(R.id.category_row);
        filterRows = (LinearLayout) root.findViewById(R.id.category_filter_rows);
        sectionTitle = (TextView) root.findViewById(R.id.category_section_title);
        sectionCount = (TextView) root.findViewById(R.id.category_section_count);
        emptyView = (TextView) root.findViewById(R.id.category_empty);
        pageLabel = (TextView) root.findViewById(R.id.category_page_label);
        filtersToggle = (Button) root.findViewById(R.id.category_filters_toggle);
        previousPage = (Button) root.findViewById(R.id.category_previous_page);
        nextPage = (Button) root.findViewById(R.id.category_next_page);

        grid = (GridView) root.findViewById(R.id.category_grid);
        adapter = new PosterAdapter(getActivity(), new PosterAdapter.OnPosterClickListener() {
            public void onPosterClick(MediaEntry item) {
                ((MainActivity) getActivity()).showDetail(item);
            }
        }, false, R.layout.item_cinema_catalog_card);
        adapter.attachTo(grid);
        grid.setEmptyView(emptyView);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                        && view.getFirstVisiblePosition() == 0) {
                    filterRows.setVisibility(View.VISIBLE);
                }
            }

            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                if (firstVisibleItem > 0) filterRows.setVisibility(View.GONE);
                else filterRows.setVisibility(View.VISIBLE);
            }
        });
        filtersToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { toggleFilters(); }
        });
        previousPage.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showCategoryPage(currentPage - 1); }
        });
        nextPage.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { showCategoryPage(currentPage + 1); }
        });
        updatePager();
        if (canRestoreCategoryContent()) showCategories(catalog, true);
        else loadCatalog();
        return root;
    }

    private void loadCatalog() {
        if (catalogLoading || adapter == null) return;
        catalogLoading = true;
        final int generation = viewGeneration;
        final SourceRecord sourceAtStart = SourceRepository.get(getActivity()).active();
        final TVBoxContentParser.Page snapshot = sourceAtStart == null ? null
                : HomeSnapshotStore.load(getActivity(), sourceAtStart.id, sourceAtStart.revision);
        final boolean hasSnapshot = snapshot != null
                && !snapshot.categories.isEmpty() && !snapshot.items.isEmpty();
        if (hasSnapshot) {
            catalog = snapshot;
            showCategories(snapshot, false);
        } else {
            emptyView.setText("\u6b63\u5728\u52a0\u8f7d\u5206\u7c7b\u2026");
            sectionTitle.setText("\u5206\u7c7b\u5185\u5bb9");
            sectionCount.setText("");
        }
        ContentRepository.get(getActivity()).loadHome(new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                if (!isCurrentView(generation)) return;
                catalogLoading = false;
                catalog = page;
                if (sourceAtStart != null) {
                    SourceRecord active = SourceRepository.get(getActivity()).active();
                    if (active != null && sourceAtStart.id.equals(active.id)
                            && sourceAtStart.revision == active.revision) {
                        HomeSnapshotStore.save(getActivity(), active.id, active.revision, page);
                    }
                }
                showCategories(page, hasSnapshot);
            }

            public void onError(Exception error) {
                if (!isCurrentView(generation)) return;
                catalogLoading = false;
                if (hasSnapshot) return;
                emptyView.setText("\u5206\u7c7b\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u68c0\u67e5\u914d\u7f6e\u6e90\u540e\u91cd\u8bd5\u3002");
                Toast.makeText(getActivity(), "\u5206\u7c7b\u52a0\u8f7d\u5931\u8d25\uff1a" + error.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showCategories(TVBoxContentParser.Page page, boolean restoreCurrent) {
        categoryRow.removeAllViews();
        Category firstCategory = null;
        Button firstButton = null;
        Category restoredCategory = null;
        Button restoredButton = null;
        for (final Category category : page.categories) {
            if (category == null || category.id == null || category.id.trim().length() == 0) continue;
            final Button button = addCategoryButton(category.name);
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    loadCategory(category, button);
                }
            });
            if (firstCategory == null) {
                firstCategory = category;
                firstButton = button;
            }
            if (restoreCurrent && currentCategory != null
                    && currentCategory.id.equals(category.id)) {
                restoredCategory = category;
                restoredButton = button;
            }
        }

        if (firstCategory == null || firstButton == null) {
            emptyView.setText("\u5f53\u524d\u5185\u5bb9\u6e90\u6ca1\u6709\u53ef\u7528\u5206\u7c7b\u3002");
            return;
        }

        if (restoredCategory != null && restoredButton != null && canRestoreCategoryContent()) {
            currentCategory = restoredCategory;
            selectCategoryButton(restoredButton);
            showFilters(restoredCategory, true);
            adapter.setItems(loadedCategory.items);
            sectionTitle.setText(restoredCategory.name);
            emptyView.setText(loadedCategory.items.isEmpty() ? "该分类暂无内容。" : "");
            updateCategoryCount();
            categoryLoading = false;
            final Button focusTarget = restoredButton;
            focusTarget.post(new Runnable() {
                public void run() { if (adapter != null) focusTarget.requestFocus(); }
            });
            return;
        }

        loadCategory(firstCategory, firstButton);
        final Button focusTarget = firstButton;
        focusTarget.post(new Runnable() {
            public void run() {
                focusTarget.requestFocus();
            }
        });
    }

    private Button addCategoryButton(String label) {
        Button button = (Button) LayoutInflater.from(getActivity()).inflate(R.layout.item_category, categoryRow, false);
        button.setText(label == null || label.length() == 0 ? "\u672a\u547d\u540d" : label);
        categoryRow.addView(button);
        return button;
    }

    private void loadCategory(final Category category, final Button selected) {
        if (catalog == null || catalog.items.isEmpty()) {
            emptyView.setText("当前分类缺少可用站点，请刷新配置源后重试。");
            return;
        }
        selectCategoryButton(selected);
        currentCategory = category;
        currentSiteKey = catalog.items.get(0).siteKey;
        showFilters(category, false);
        restartCurrentCategory();
    }

    private void restartCurrentCategory() {
        if (currentCategory == null || currentSiteKey.length() == 0) return;
        final int generation = ++requestGeneration;
        currentPage = 0;
        categoryLoading = false;
        categoryExhausted = false;
        loadedCategory = new TVBoxContentParser.Page();
        seenCategoryItems.clear();
        sectionTitle.setText(getString(R.string.category_loading_title, currentCategory.name));
        sectionCount.setText("");
        emptyView.setText("\u6b63\u5728\u52a0\u8f7d\u8be5\u5206\u7c7b\u2026");
        loadCategoryPage(generation, 1, true);
    }

    private void showCategoryPage(int page) {
        if (currentCategory == null || currentSiteKey.length() == 0 || categoryLoading || page < 1) return;
        if (page > currentPage && categoryExhausted) return;
        final int generation = ++requestGeneration;
        currentPage = 0;
        categoryExhausted = false;
        loadedCategory = new TVBoxContentParser.Page();
        seenCategoryItems.clear();
        sectionTitle.setText(getString(R.string.category_loading_title, currentCategory.name));
        sectionCount.setText("");
        updatePager();
        loadCategoryPage(generation, page, true);
    }

    private void loadCategoryPage(final int generation, final int requestedPage, final boolean initial) {
        if (currentCategory == null || currentSiteKey.length() == 0) return;
        categoryLoading = true;
        final Category category = currentCategory;
        Map<String, String> filters = new LinkedHashMap<String, String>(selectedFilters);
        ContentRepository.get(getActivity()).loadCategory(currentSiteKey, category.id, requestedPage,
                filters, new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                if (adapter == null || generation != requestGeneration) return;
                categoryLoading = false;
                boolean filtersAdded = ContentRepository.mergeFilters(catalog, page);
                int previousSize = loadedCategory.items.size();
                int added = ContentRepository.appendCategoryPage(loadedCategory, page, seenCategoryItems);
                if (initial && filtersAdded) showFilters(category, !selectedFilters.isEmpty());
                if (initial) adapter.setItems(loadedCategory.items);
                else if (added > 0) adapter.appendItems(loadedCategory.items.subList(previousSize, loadedCategory.items.size()));
                if (initial && grid != null) grid.setSelection(0);
                currentPage = requestedPage;
                categoryExhausted = !ContentRepository.shouldLoadNextCategoryPage(
                        page, requestedPage, loadedCategory.items.size(), added);
                sectionTitle.setText(category.name);
                updateCategoryCount();
                updatePager();
                if (loadedCategory.items.isEmpty()) emptyView.setText("\u8be5\u5206\u7c7b\u6682\u65e0\u5185\u5bb9\u3002");
            }

            public void onError(Exception error) {
                if (adapter == null || generation != requestGeneration) return;
                categoryLoading = false;
                if (!initial) {
                    Toast.makeText(getActivity(), "\u4e0b\u4e00\u9875\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u7a0d\u540e\u91cd\u8bd5\u3002", Toast.LENGTH_SHORT).show();
                    return;
                }
                sectionTitle.setText(category.name);
                if (adapter.getCount() == 0) {
                    emptyView.setText("\u8be5\u5206\u7c7b\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u7a0d\u540e\u91cd\u8bd5\u3002");
                }
                Toast.makeText(getActivity(), "\u5206\u7c7b\u52a0\u8f7d\u5931\u8d25\uff1a" + error.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showFilters(Category category, boolean preserveSelection) {
        filterRows.removeAllViews();
        if (!preserveSelection) selectedFilters.clear();
        List<CategoryFilter> filters = catalog.filters.get(category.id);
        if (filters == null || filters.isEmpty()) {
            filterRowsAvailable = false;
            filterRowsCollapsed = false;
            filterRows.setVisibility(View.GONE);
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(getActivity());
        for (final CategoryFilter filter : filters) {
            View row = inflater.inflate(R.layout.item_category_filter, filterRows, false);
            TextView label = (TextView) row.findViewById(R.id.filter_label);
            final LinearLayout options = (LinearLayout) row.findViewById(R.id.filter_option_row);
            final String filterName = filterName(filter);
            label.setText(getString(R.string.category_filter_label, filterName));

            CategoryFilter.Option all = null;
            for (CategoryFilter.Option option : filter.options) {
                if (option.value.length() == 0 && all == null) all = option;
            }
            if (all == null) {
                all = new CategoryFilter.Option();
                all.name = "\u5168\u90e8";
            }
            addFilterOption(filter, filterName, all, options);
            for (CategoryFilter.Option option : filter.options) {
                if (option.value.length() == 0) continue;
                addFilterOption(filter, filterName, option, options);
            }
            filterRows.addView(row);
        }
        filterRowsAvailable = true;
        filterRowsCollapsed = false;
        filterRows.setVisibility(View.VISIBLE);
        updateFiltersToggle();
    }

    private void toggleFilters() {
        if (!filterRowsAvailable) return;
        setFilterRowsCollapsed(!filterRowsCollapsed);
    }

    private void setFilterRowsCollapsed(boolean collapsed) {
        if (!filterRowsAvailable || filterRowsCollapsed == collapsed) return;
        filterRowsCollapsed = collapsed;
        filterRows.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        updateFiltersToggle();
    }

    private void updateFiltersToggle() {
        if (filtersToggle == null) return;
        filtersToggle.setVisibility(View.GONE);
    }

    private void addFilterOption(final CategoryFilter filter, String filterName,
                                 final CategoryFilter.Option option, final LinearLayout row) {
        final Button button = (Button) LayoutInflater.from(getActivity()).inflate(
                R.layout.item_category_filter_option, row, false);
        button.setText(option.name);
        button.setContentDescription(filterName + " " + option.name);
        String selectedValue = selectedFilters.get(filter.key);
        button.setSelected(selectedValue == null
                ? option.value.length() == 0 : selectedValue.equals(option.value));
        button.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                if (button.isSelected()) return;
                if (option.value.length() == 0) selectedFilters.remove(filter.key);
                else selectedFilters.put(filter.key, option.value);
                selectFilterOption(row, button);
                restartCurrentCategory();
            }
        });
        row.addView(button);
    }

    private static void selectFilterOption(LinearLayout row, Button selected) {
        for (int i = 0; i < row.getChildCount(); i++) {
            row.getChildAt(i).setSelected(row.getChildAt(i) == selected);
        }
    }

    private static String filterName(CategoryFilter filter) {
        if (filter.name.length() > 0 && !filter.name.equals(filter.key)) return filter.name;
        String key = filter.key.toLowerCase(Locale.US);
        if ("type".equals(key) || "class".equals(key)) return "\u7c7b\u578b";
        if ("area".equals(key)) return "\u5730\u533a";
        if ("lang".equals(key) || "language".equals(key)) return "\u8bed\u8a00";
        if ("year".equals(key)) return "\u5e74\u4efd";
        if ("sort".equals(key) || "by".equals(key) || "order".equals(key)) return "\u6392\u5e8f";
        return filter.name.length() > 0 ? filter.name : filter.key;
    }

    private void updateCategoryCount() {
        int loaded = loadedCategory.items.size();
        if (loaded == 0) {
            sectionCount.setText("");
        } else if (loadedCategory.total > loaded) {
            sectionCount.setText(getString(R.string.category_item_progress, loaded, loadedCategory.total));
        } else {
            sectionCount.setText(getString(R.string.category_item_count, loaded));
        }
    }

    private void updatePager() {
        if (pageLabel == null || previousPage == null || nextPage == null) return;
        if (currentPage <= 0) {
            pageLabel.setText("");
            previousPage.setEnabled(false);
            nextPage.setEnabled(false);
            return;
        }
        pageLabel.setText("第 " + currentPage + " 页");
        previousPage.setEnabled(!categoryLoading && currentPage > 1);
        nextPage.setEnabled(!categoryLoading && !categoryExhausted);
    }

    private void selectCategoryButton(Button selected) {
        for (int i = 0; i < categoryRow.getChildCount(); i++) {
            categoryRow.getChildAt(i).setSelected(categoryRow.getChildAt(i) == selected);
        }
    }

    private boolean canRestoreCategoryContent() {
        return catalog != null && currentCategory != null && loadedCategory != null
                && !loadedCategory.items.isEmpty();
    }

    private boolean isCurrentView(int generation) {
        return generation == viewGeneration && adapter != null && emptyView != null;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (adapter == null) return;
        if (adapter.getCount() == 0 && !catalogLoading && !categoryLoading && !categoryExhausted) {
            if (canRestoreCategoryContent()) showCategories(catalog, true);
            else loadCatalog();
        }
    }

    @Override
    public void onDestroyView() {
        viewGeneration++;
        requestGeneration++;
        catalogLoading = false;
        categoryLoading = false;
        adapter = null;
        grid = null;
        categoryRow = null;
        filterRows = null;
        sectionTitle = null;
        sectionCount = null;
        emptyView = null;
        pageLabel = null;
        previousPage = null;
        nextPage = null;
        filtersToggle = null;
        super.onDestroyView();
    }
}
