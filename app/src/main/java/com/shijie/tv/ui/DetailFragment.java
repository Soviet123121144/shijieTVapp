package com.shijie.tv.ui;

import android.app.Fragment;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.shijie.tv.PlayerActivity;
import com.shijie.tv.R;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.data.LibraryDatabase;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.PlayLine;
import com.shijie.tv.model.PlayResult;
import com.shijie.tv.model.PlaybackState;
import com.shijie.tv.net.ImageLoader;
import com.shijie.tv.tvbox.TVBoxContentParser;

import java.util.List;
import java.util.ArrayList;

public class DetailFragment extends Fragment {
    private MediaEntry entry;
    private ImageView poster, backdrop;
    private TextView title, meta, description;
    private Button play, favorite;
    private LinearLayout episodes;
    private List<PlayLine> lines;
    private PlaybackState playbackState;

    public static DetailFragment newInstance(MediaEntry item) {
        DetailFragment fragment = new DetailFragment();
        Bundle args = new Bundle();
        args.putSerializable("entry", item);
        fragment.setArguments(args);
        return fragment;
    }

    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        View root = inflater.inflate(R.layout.fragment_detail, container, false);
        entry = (MediaEntry) getArguments().getSerializable("entry");
        playbackState = LibraryDatabase.get(getActivity()).playbackState(entry);
        poster = (ImageView) root.findViewById(R.id.detail_poster);
        backdrop = (ImageView) root.findViewById(R.id.detail_backdrop);
        title = (TextView) root.findViewById(R.id.detail_title);
        meta = (TextView) root.findViewById(R.id.detail_meta);
        description = (TextView) root.findViewById(R.id.detail_description);
        play = (Button) root.findViewById(R.id.detail_play);
        favorite = (Button) root.findViewById(R.id.detail_favorite);
        episodes = (LinearLayout) root.findViewById(R.id.episode_container);
        play.setEnabled(false);
        play.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { playFirst(); } });
        play.requestFocus();
        favorite.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { toggleFavorite(); } });
        bind();
        if (!ContentRepository.hasPlayableEpisodes(entry)) loadDetail(); else buildEpisodes();
        return root;
    }

    private void bind() {
        title.setText(entry.name);
        String details = entry.subtitle();
        if (entry.area.length() > 0) details += (details.length() > 0 ? " · " : "") + entry.area;
        meta.setText(details);
        description.setText(entry.content.length() == 0 ? "正在加载详情…" : entry.content);
        ImageLoader.load(poster, entry.pic);
        ImageLoader.load(backdrop, entry.pic);
        favorite.setText(LibraryDatabase.get(getActivity()).isFavorite(entry) ? "已收藏" : "收藏");
    }

    private void loadDetail() {
        ContentRepository.get(getActivity()).loadDetail(entry, new ContentRepository.Callback<MediaEntry>() {
            public void onSuccess(MediaEntry value) { if (isAdded()) { entry = value; bind(); buildEpisodes(); } }
            public void onError(Exception error) { if (isAdded() && getActivity() != null) Toast.makeText(getActivity(), error.getMessage(), Toast.LENGTH_LONG).show(); }
        });
    }

    private void buildEpisodes() {
        lines = TVBoxContentParser.parseLines(entry);
        playbackState = LibraryDatabase.get(getActivity()).playbackState(entry);
        if (playbackState.canResume()) {
            play.setText("继续播放 · " + playbackState.episodeName + " " + formatTime(playbackState.positionMs));
        } else {
            play.setText("播放");
        }
        episodes.removeAllViews();
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            final PlayLine line = lines.get(lineIndex);
            TextView label = new TextView(getActivity());
            label.setText(line.name);
            label.setTextColor(getResources().getColor(R.color.text_primary));
            label.setTextSize(17);
            label.setPadding(0, lineIndex == 0 ? 0 : 18, 0, 10);
            episodes.addView(label, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout row = null;
            for (int i = 0; i < line.episodes.size(); i++) {
                if (i % 12 == 0) {
                    row = new LinearLayout(getActivity());
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.LEFT);
                    LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
                    rowParams.bottomMargin = 10;
                    episodes.addView(row, rowParams);
                }
                final Episode episode = line.episodes.get(i);
                Button button = new Button(getActivity());
                boolean resumeEpisode = playbackState.canResume()
                        && playbackState.flag.equals(line.name)
                        && playbackState.episodeId.equals(episode.id);
                button.setText(resumeEpisode ? episode.name + " · " + formatTime(playbackState.positionMs) : episode.name);
                button.setTextColor(getResources().getColor(R.color.text_primary));
                button.setTextSize(14);
                button.setBackgroundResource(R.drawable.bg_secondary_button_selector);
                button.setFocusable(true);
                button.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { resolveAndPlay(line, episode); } });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(92), dp(52));
                params.rightMargin = dp(10);
                row.addView(button, params);
            }
        }
        if (lines.isEmpty()) play.setEnabled(false);
        else play.setEnabled(true);
    }

    private void playFirst() {
        if (playbackState != null && playbackState.canResume()) {
            for (PlayLine candidate : lines) {
                if (!playbackState.flag.equals(candidate.name)) continue;
                for (Episode episode : candidate.episodes) {
                    if (playbackState.episodeId.equals(episode.id)) {
                        resolveAndPlay(candidate, episode);
                        return;
                    }
                }
            }
        }
        PlayLine line = TVBoxContentParser.preferredLine(lines);
        if (line == null || line.episodes.isEmpty()) return;
        resolveAndPlay(line, line.episodes.get(0));
    }

    private void resolveAndPlay(final PlayLine line, final Episode episode) {
        play.setEnabled(false);
        ContentRepository.get(getActivity()).resolvePlayer(entry, line.name, episode.id, new ContentRepository.Callback<PlayResult>() {
            public void onSuccess(PlayResult result) {
                if (!isAdded() || getActivity() == null) return;
                play.setEnabled(true);
                Intent intent = new Intent(getActivity(), PlayerActivity.class);
                intent.putExtra("media", entry);
                intent.putExtra("play", result);
                intent.putExtra("episode", episode.name);
                intent.putExtra("episode_id", episode.id);
                intent.putExtra("flag", line.name);
                intent.putExtra("episodes", new ArrayList<Episode>(line.episodes));
                intent.putExtra("episode_index", line.episodes.indexOf(episode));
                boolean resume = playbackState != null && playbackState.canResume()
                        && playbackState.flag.equals(line.name)
                        && playbackState.episodeId.equals(episode.id);
                intent.putExtra("resume_position", resume ? playbackState.positionMs : 0L);
                startActivity(intent);
            }
            public void onError(Exception error) { if (isAdded() && getActivity() != null) { play.setEnabled(true); Toast.makeText(getActivity(), error.getMessage(), Toast.LENGTH_LONG).show(); } }
        });
    }

    private void toggleFavorite() {
        boolean enabled = LibraryDatabase.get(getActivity()).toggleFavorite(entry);
        favorite.setText(enabled ? "已收藏" : "收藏");
    }

    @Override
    public void onResume() {
        super.onResume();
        if (entry != null && lines != null && play != null && episodes != null) buildEpisodes();
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private static String formatTime(long millis) {
        long seconds = Math.max(0L, millis) / 1000L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long remainder = seconds % 60L;
        return hours > 0L
                ? String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, remainder)
                : String.format(java.util.Locale.US, "%02d:%02d", minutes, remainder);
    }
}
