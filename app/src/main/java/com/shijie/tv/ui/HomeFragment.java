package com.shijie.tv.ui;

import android.app.Fragment;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.AdapterView;

import com.shijie.tv.MainActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.HomeSnapshotStore;
import com.shijie.tv.data.PinyinSearchIndex;
import com.shijie.tv.data.SkinTemplatePreferences;
import com.shijie.tv.data.SourceRepository;
import com.shijie.tv.model.Category;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.SourceRecord;
import com.shijie.tv.net.ImageLoader;
import com.shijie.tv.tvbox.SpiderEngine;
import com.shijie.tv.tvbox.TVBoxContentParser;

public class HomeFragment extends Fragment {
    private PosterAdapter adapter;
    private TextView sectionTitle, sectionCount;
    private LinearLayout categorySection, categoryRow;
    private TVBoxContentParser.Page homePage;
    private boolean focusCategories;
    private ImageView templateFeaturedImage;
    private TextView templateHeroTitle;
    private TextView templateHeroMeta;
    private TextView templateHeroDescription;

    public static HomeFragment newInstance(boolean focusCategories) {
        HomeFragment fragment = new HomeFragment();
        Bundle arguments = new Bundle();
        arguments.putBoolean("focus_categories", focusCategories);
        fragment.setArguments(arguments);
        return fragment;
    }

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        String template = SkinTemplatePreferences.get(getActivity());
        int layout = SkinTemplatePreferences.CINEMA.equals(template)
                ? R.layout.fragment_home_cinema
                : (SkinTemplatePreferences.EDITORIAL.equals(template)
                ? R.layout.fragment_home_editorial
                : (SkinTemplatePreferences.LIVE.equals(template)
                ? R.layout.fragment_home_live_template : R.layout.fragment_home));
        View view = inflater.inflate(layout, container, false);
        sectionTitle = (TextView) view.findViewById(R.id.section_title);
        sectionCount = (TextView) view.findViewById(R.id.section_count);
        categorySection = (LinearLayout) view.findViewById(R.id.category_section);
        categoryRow = (LinearLayout) view.findViewById(R.id.category_row);
        View featuredPanel = view.findViewById(R.id.home_featured_panel);
        if (featuredPanel != null) featuredPanel.setVisibility(View.GONE);
        View topPanel = view.findViewById(R.id.home_top_panel);
        if (topPanel != null) topPanel.setVisibility(View.GONE);
        templateFeaturedImage = (ImageView) view.findViewById(R.id.template_featured_image);
        templateHeroTitle = (TextView) view.findViewById(R.id.template_hero_title);
        templateHeroMeta = (TextView) view.findViewById(R.id.template_hero_meta);
        templateHeroDescription = (TextView) view.findViewById(R.id.template_hero_description);
        focusCategories = getArguments() != null && getArguments().getBoolean("focus_categories", false);
        GridView grid = (GridView) view.findViewById(R.id.poster_grid);
        adapter = new PosterAdapter(getActivity(), new PosterAdapter.OnPosterClickListener() {
            public void onPosterClick(MediaEntry item) { ((MainActivity) getActivity()).showDetail(item); }
        }, false, R.layout.item_home_poster);
        adapter.attachTo(grid);
        View refreshHome = view.findViewById(R.id.refresh_home);
        if (refreshHome != null) refreshHome.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (homePage != null && homePage.items != null && !homePage.items.isEmpty()) {
                    ((MainActivity) getActivity()).showDetail(homePage.items.get(0));
                } else {
                    load(true);
                }
            }
        });
        View historyCard = view.findViewById(R.id.home_history_card);
        if (historyCard != null) historyCard.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ((MainActivity) getActivity()).showLibrary("history", "播放记录"); }
        });
        View liveCard = view.findViewById(R.id.home_live_card);
        if (liveCard != null) liveCard.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { ((MainActivity) getActivity()).showLive(); }
        });
        load(false);
        return view;
    }

    private void load(boolean forceRefresh) {
        final SourceRecord sourceAtStart = SourceRepository.get(getActivity()).active();
        boolean snapshotShown = false;
        if (!forceRefresh && sourceAtStart != null) {
            TVBoxContentParser.Page snapshot = HomeSnapshotStore.load(
                    getActivity(), sourceAtStart.id, sourceAtStart.revision);
            if (snapshot != null) {
                showPage(snapshot);
                snapshotShown = true;
            }
        }
        final boolean hasSnapshot = snapshotShown;
        ContentRepository repository = ContentRepository.get(getActivity());
        ContentRepository.Callback<TVBoxContentParser.Page> callback = new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                if (!isAdded()) return;
                showPage(page);
                SourceRecord active = SourceRepository.get(getActivity()).active();
                if (active != null && sourceAtStart != null && active.id.equals(sourceAtStart.id)
                        && active.revision == sourceAtStart.revision) {
                    HomeSnapshotStore.save(getActivity(), active.id, active.revision, page);
                }
                ((MainActivity) getActivity()).updateSourceStatus();
            }
            public void onError(Exception error) {
                if (!isAdded() || getActivity() == null) return;
                Log.e("ShijieTV", "Home load failed", error);
                if (hasSnapshot && homePage != null && !homePage.items.isEmpty()) {
                    ((MainActivity) getActivity()).updateSourceStatus();
                    return;
                }
                SourceRecord active = SourceRepository.get(getActivity()).active();
                if (active != null) {
                    boolean legacy = SpiderEngine.isLegacyCompatibilityError(error);
                    String message = legacy
                            ? "当前 Spider 不支持这台电视的 Android 版本，请更换兼容 API 16 的配置源。"
                            : "配置已同步，但尝试的站点均未返回内容。请稍后重试或更换配置源。";
                    sectionTitle.setText(legacy ? "Spider 与系统不兼容" : "内容加载失败");
                    updateCount(0);
                    Toast.makeText(getActivity(), message, Toast.LENGTH_LONG).show();
                }
                ((MainActivity) getActivity()).updateSourceStatus();
            }
        };
        if (forceRefresh) repository.loadHomeFresh(callback);
        else repository.loadHome(callback);
    }

    private void showPage(TVBoxContentParser.Page page) {
        if (page == null || adapter == null || getActivity() == null) return;
        homePage = page;
        if (page.items != null && page.items.size() > 20) {
            page.items.subList(20, page.items.size()).clear();
        }
        adapter.setItems(page.items);
        updateTemplateHero(page);
        SkinTheme.apply(getActivity(), SkinTemplatePreferences.get(getActivity()));
        PinyinSearchIndex.add(getActivity(), page.items);
        updateCount(page.items.size());
        showCategories(page);
        sectionTitle.setText("热门推荐");
    }

    private void updateTemplateHero(TVBoxContentParser.Page page) {
        if (templateFeaturedImage == null || page.items == null || page.items.isEmpty()) return;
        MediaEntry featured = page.items.get(0);
        ImageLoader.load(templateFeaturedImage, featured.pic);
        if (templateHeroTitle != null) templateHeroTitle.setText(featured.name);
        if (templateHeroMeta != null) templateHeroMeta.setText(featured.subtitle());
        if (templateHeroDescription != null) {
            String description = featured.content == null ? "" : featured.content.trim();
            if (description.length() > 0) {
                description = android.text.Html.fromHtml(description).toString().trim();
            }
            templateHeroDescription.setText(description.length() == 0
                    ? "精选内容正在持续更新，选择一部作品开始观看。" : description);
        }
    }

    private void showCategories(final TVBoxContentParser.Page page) {
        // 分类入口已在“分类”页提供，首页不再重复展示外剧、短剧等分类按钮。
        if (categoryRow != null) categoryRow.removeAllViews();
        if (categorySection != null) categorySection.setVisibility(View.GONE);
        return;
    }

    private void showUnusedCategories(final TVBoxContentParser.Page page) {
        categoryRow.removeAllViews();
        if (page.categories.isEmpty() || page.items.isEmpty()) {
            categorySection.setVisibility(View.GONE);
            return;
        }
        categorySection.setVisibility(View.VISIBLE);
        final Button all = addCategoryButton("全部");
        all.setSelected(true);
        all.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                selectCategoryButton((Button) view);
                adapter.setItems(page.items);
                sectionTitle.setText("最近更新");
                updateCount(page.items.size());
            }
        });
        for (final Category category : page.categories) {
            if (category == null || category.id == null || category.id.length() == 0) continue;
            Button button = addCategoryButton(category.name);
            button.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) { loadCategory(category, (Button) view); }
            });
        }
        if (focusCategories) {
            focusCategories = false;
            all.post(new Runnable() { public void run() { all.requestFocus(); } });
        }
    }

    private Button addCategoryButton(String label) {
        Button button = (Button) LayoutInflater.from(getActivity()).inflate(R.layout.item_home_category, categoryRow, false);
        button.setText(label == null || label.length() == 0 ? "未命名" : label);
        categoryRow.addView(button);
        return button;
    }

    private void loadCategory(final Category category, final Button selected) {
        if (homePage == null || homePage.items.isEmpty()) return;
        final String previousTitle = sectionTitle.getText().toString();
        sectionTitle.setText(category.name + " · 加载中");
        selected.setEnabled(false);
        String siteKey = homePage.items.get(0).siteKey;
        ContentRepository.get(getActivity()).loadCategory(siteKey, category.id, 1, new ContentRepository.Callback<TVBoxContentParser.Page>() {
            public void onSuccess(TVBoxContentParser.Page page) {
                if (!isAdded()) return;
                selected.setEnabled(true);
                if (page.items.isEmpty()) {
                    sectionTitle.setText(previousTitle);
                    Toast.makeText(getActivity(), "该分类暂无内容", Toast.LENGTH_SHORT).show();
                    return;
                }
                selectCategoryButton(selected);
                adapter.setItems(page.items);
                sectionTitle.setText(category.name);
                updateCount(page.items.size());
            }

            public void onError(Exception error) {
                if (!isAdded() || getActivity() == null) return;
                selected.setEnabled(true);
                sectionTitle.setText(previousTitle);
                Toast.makeText(getActivity(), "分类加载失败：" + error.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void selectCategoryButton(Button selected) {
        for (int i = 0; i < categoryRow.getChildCount(); i++) {
            categoryRow.getChildAt(i).setSelected(categoryRow.getChildAt(i) == selected);
        }
    }

    private void updateCount(int count) {
        sectionCount.setText(count > 0 ? count + " 项" : "");
    }

    @Override
    public void onDestroyView() {
        adapter = null;
        sectionTitle = null;
        sectionCount = null;
        categorySection = null;
        categoryRow = null;
        templateFeaturedImage = null;
        templateHeroTitle = null;
        templateHeroMeta = null;
        templateHeroDescription = null;
        super.onDestroyView();
    }

}
