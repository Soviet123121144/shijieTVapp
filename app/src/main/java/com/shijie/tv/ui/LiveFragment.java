package com.shijie.tv.ui;

import android.app.Fragment;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.shijie.tv.PlayerActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.LiveRepository;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.LiveChannel;
import com.shijie.tv.model.LiveGroup;
import com.shijie.tv.model.LiveSourceRecord;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayResult;

import java.util.ArrayList;
import java.util.List;

public class LiveFragment extends Fragment {
    private LiveRepository repository;
    private LiveGroupAdapter groupAdapter;
    private LiveChannelAdapter channelAdapter;
    private ListView groupList;
    private ListView channelList;
    private TextView sourceValue;
    private TextView emptyView;
    private TextView channelCount;
    private ProgressBar loading;
    private View refreshButton;

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.fragment_live, container, false);
        repository = LiveRepository.get(getActivity());
        groupList = (ListView) root.findViewById(R.id.live_group_list);
        channelList = (ListView) root.findViewById(R.id.live_channel_list);
        sourceValue = (TextView) root.findViewById(R.id.live_source_value);
        emptyView = (TextView) root.findViewById(R.id.live_empty);
        channelCount = (TextView) root.findViewById(R.id.live_channel_count);
        loading = (ProgressBar) root.findViewById(R.id.live_loading);
        refreshButton = root.findViewById(R.id.refresh_live);
        groupAdapter = new LiveGroupAdapter(getActivity());
        channelAdapter = new LiveChannelAdapter(getActivity());
        groupList.setAdapter(groupAdapter);
        channelList.setAdapter(channelAdapter);
        groupList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                showGroup(position, false);
            }
        });
        channelList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                play(channelAdapter.getItem(position));
            }
        });
        refreshButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) { load(true); }
        });
        refreshSourceValue();
        load(false);
        return root;
    }

    private void load(boolean forceRefresh) {
        setLoading(true);
        repository.load(forceRefresh, new LiveRepository.Callback<List<LiveGroup>>() {
            public void onSuccess(List<LiveGroup> groups) {
                if (!isAdded()) return;
                groupAdapter.setGroups(groups);
                showGroup(0, true);
                setLoading(false);
                emptyView.setVisibility(View.GONE);
                channelList.setVisibility(View.VISIBLE);
                groupList.post(new Runnable() {
                    public void run() { if (groupList.getCount() > 0) groupList.requestFocus(); }
                });
            }

            public void onError(Exception error) {
                if (!isAdded()) return;
                groupAdapter.setGroups(null);
                channelAdapter.setChannels(null);
                channelCount.setText("");
                setLoading(false);
                channelList.setVisibility(View.GONE);
                emptyView.setVisibility(View.VISIBLE);
                emptyView.setText(error.getMessage() + "\n请到设置页管理直播源后重试");
            }
        });
    }

    private void showGroup(int position, boolean resetSelection) {
        if (position < 0 || position >= groupAdapter.getCount()) return;
        LiveGroup group = groupAdapter.getItem(position);
        groupAdapter.setSelectedIndex(position);
        channelAdapter.setChannels(group.channels);
        channelCount.setText(group.name + " · " + group.channels.size() + " 个频道");
        if (resetSelection) channelList.setSelection(0);
    }

    private void play(LiveChannel channel) {
        MediaEntry media = new MediaEntry();
        media.id = channel.url;
        media.name = channel.name;
        media.type = "直播";
        media.remarks = "正在直播";
        media.sourceName = channel.group;
        media.siteKey = "live";
        media.siteName = "直播";
        PlayResult result = new PlayResult();
        result.url = channel.url;
        result.headers.putAll(channel.headers);
        ArrayList<Episode> episodes = new ArrayList<Episode>();
        episodes.add(new Episode(channel.name, channel.url));
        Intent intent = new Intent(getActivity(), PlayerActivity.class);
        intent.putExtra("play", result);
        intent.putExtra("media", media);
        intent.putExtra("episodes", episodes);
        intent.putExtra("episode_index", 0);
        intent.putExtra("episode", channel.name);
        intent.putExtra("flag", "直播");
        intent.putExtra("live", true);
        startActivity(intent);
    }

    private void refreshSourceValue() {
        LiveSourceRecord active = repository.active();
        sourceValue.setText(active == null ? "当前配置内直播源" : active.name);
    }

    private void setLoading(boolean value) {
        loading.setVisibility(value ? View.VISIBLE : View.GONE);
        refreshButton.setEnabled(!value);
        refreshButton.setAlpha(value ? 0.45f : 1f);
    }

}
