package com.shijie.tv;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.PlaybackParameters;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;
import com.google.android.exoplayer2.upstream.DefaultDataSource;
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoSize;
import com.shijie.tv.data.LibraryDatabase;
import com.shijie.tv.data.PlaybackPreferences;
import com.shijie.tv.model.MediaEntry;
import com.shijie.tv.model.Episode;
import com.shijie.tv.model.PlayResult;
import com.shijie.tv.model.PlayLine;
import com.shijie.tv.tvbox.TVBoxContentParser;
import com.shijie.tv.data.ContentRepository;
import com.shijie.tv.pairing.CastController;

import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends Activity {
    private ExoPlayer player;
    private PlayResult playResult;
    private MediaEntry media;
    private SeekBar seekBar;
    private TextView current, total;
    private View top, controls;
    private ProgressBar loading;
    private Button toggle;
    private Button aspectButton;
    private Button speedButton;
    private Button decoderButton;
    private Button skipButton;
    private Button introButton;
    private Button outroButton;
    private Button skipResetButton;
    private TextView playerMeta;
    private FrameLayout videoContainer;
    private SurfaceView videoSurface;
    private ArrayList<Episode> episodes;
    private int episodeIndex;
    private String flag;
    private String forcedMimeType = "";
    private int mimeFallbackAttempt;
    private int vodNetworkRetryAttempts;
    private boolean vodRetryScheduled;
    private long retryPosition;
    private final Handler handler = new Handler();
    private boolean controlsVisible = true;
    private boolean live;
    private boolean liveReconnectScheduled;
    private int liveReconnectAttempts;
    private boolean wasStopped;
    private boolean resumeOnStart;
    private float videoAspectRatio;
    private String configuredDecoderMode = PlaybackPreferences.AUTO;
    private String activeDecoderMode = PlaybackPreferences.HARDWARE;
    private boolean autoSoftwareFallbackAttempted;
    private long lastProgressSaveAt;
    private boolean resumeNoticeShown;
    private boolean playbackEndedHandled;
    private boolean episodeSwitchInProgress;
    private boolean pendingEpisodeInitialize;
    private boolean destroyed;
    private boolean castSession;
    private BroadcastReceiver castReceiver;
    private float playbackSpeed = 1f;
    private boolean introSkipApplied;
    private boolean outroSkipApplied;
    private static final float[] PLAYBACK_SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final String[] DECODER_MODES = {
            PlaybackPreferences.AUTO, PlaybackPreferences.HARDWARE, PlaybackPreferences.SOFTWARE
    };
    private static final long SEEK_INCREMENT_MS = 5000L;
    private static final long PROGRESS_SAVE_INTERVAL_MS = 5000L;
    private static final int VOD_MIN_BUFFER_MS = 25000;
    private static final int VOD_MAX_BUFFER_MS = 90000;
    private static final int VOD_BUFFER_FOR_PLAYBACK_MS = 3000;
    private static final int VOD_BUFFER_FOR_REBUFFER_MS = 8000;
    private static final int LIVE_MIN_BUFFER_MS = 3000;
    private static final int LIVE_MAX_BUFFER_MS = 12000;
    private static final int LIVE_BUFFER_FOR_PLAYBACK_MS = 1500;
    private static final int LIVE_BUFFER_FOR_REBUFFER_MS = 3000;
    private static final ExecutorService PLAYBACK_WRITER = Executors.newSingleThreadExecutor();
    private long droppedFramesTotal;
    private long stallCount;
    private int autoSwitchCount;
    private boolean autoSwitching;
    private long lastAutoSwitchAt;
    private com.google.android.exoplayer2.upstream.BandwidthMeter bandwidthMeter;
    private final Runnable statsTicker = new Runnable() {
        public void run() {
            if (player == null) return;
            logPlaybackStats();
            handler.postDelayed(this, 5000L);
        }
    };

    private void logPlaybackStats() {
        if (player == null) return;
        com.google.android.exoplayer2.Format video = player.getVideoFormat();
        String videoInfo = video == null ? "-"
                : video.width + "x" + video.height + " " + (video.bitrate / 1000) + "kbps " + video.codecs;
        com.google.android.exoplayer2.Format audio = player.getAudioFormat();
        String audioInfo = audio == null ? "-" : (audio.bitrate / 1000) + "kbps " + audio.codecs;
        long bufferedMs = player.getTotalBufferedDuration();
        long bandwidth = bandwidthMeter == null ? 0L : bandwidthMeter.getBitrateEstimate();
        Log.i("ShijieTV", "Stats: state=" + player.getPlaybackState()
                + " pos=" + (Math.max(0L, player.getCurrentPosition()) / 1000) + "s"
                + " buffered=" + (Math.max(0L, bufferedMs) / 1000) + "s"
                + " bw=" + (bandwidth / 1024) + "KB/s"
                + " video=[" + videoInfo + "]"
                + " audio=[" + audioInfo + "]"
                + " drops=" + droppedFramesTotal
                + " stalls=" + stallCount);
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_player);
        playResult = (PlayResult) getIntent().getSerializableExtra("play");
        media = (MediaEntry) getIntent().getSerializableExtra("media");
        episodes = (ArrayList<Episode>) getIntent().getSerializableExtra("episodes");
        episodeIndex = getIntent().getIntExtra("episode_index", 0);
        flag = getIntent().getStringExtra("flag");
        live = getIntent().getBooleanExtra("live", false);
        castSession = getIntent().getBooleanExtra("cast_session", false);
        if (media == null || playResult == null || playResult.url == null || playResult.url.length() == 0) {
            Toast.makeText(this, "播放信息无效，请返回后重试", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (castSession) {
            CastController.activate(this, media.name, playResult.url);
            registerCastReceiver();
        }
        configuredDecoderMode = PlaybackPreferences.decoderMode(this);
        playbackSpeed = PlaybackPreferences.playbackSpeed(this);
        activeDecoderMode = PlaybackPreferences.SOFTWARE.equals(configuredDecoderMode)
                ? PlaybackPreferences.SOFTWARE : PlaybackPreferences.HARDWARE;
        retryPosition = live ? 0L : Math.max(0L, getIntent().getLongExtra("resume_position", 0L));
        bindViews();
        initializePlayer();
        if (!live) LibraryDatabase.get(this).addHistory(media);
    }

    private void bindViews() {
        top = findViewById(R.id.player_top);
        controls = findViewById(R.id.player_controls);
        loading = (ProgressBar) findViewById(R.id.player_loading);
        seekBar = (SeekBar) findViewById(R.id.player_seek);
        seekBar.setKeyProgressIncrement((int) SEEK_INCREMENT_MS);
        current = (TextView) findViewById(R.id.time_current);
        total = (TextView) findViewById(R.id.time_total);
        toggle = (Button) findViewById(R.id.player_toggle);
        aspectButton = (Button) findViewById(R.id.player_aspect);
        speedButton = (Button) findViewById(R.id.player_speed);
        decoderButton = (Button) findViewById(R.id.player_decoder);
        skipButton = (Button) findViewById(R.id.player_skip);
        introButton = (Button) findViewById(R.id.player_intro);
        outroButton = (Button) findViewById(R.id.player_outro);
        skipResetButton = (Button) findViewById(R.id.player_skip_reset);
        playerMeta = (TextView) findViewById(R.id.player_meta);
        videoContainer = (FrameLayout) findViewById(R.id.video_container);
        videoSurface = (SurfaceView) findViewById(R.id.video_surface);
        videoContainer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                    applyVideoLayout();
                }
            }
        });
        String episodeName = getIntent().getStringExtra("episode");
        ((TextView) findViewById(R.id.player_title)).setText(live || castSession || episodeName == null || episodeName.length() == 0
                ? media.name : media.name + " · " + episodeName);
        updatePlayerMeta();
        toggle.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { togglePlayback(); } });
        findViewById(R.id.player_retry).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { retryPlayback(); } });
        findViewById(R.id.player_previous).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { switchEpisode(-1, false); } });
        findViewById(R.id.player_next).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { switchEpisode(1, false); } });
        if (live) {
            findViewById(R.id.player_timeline).setVisibility(View.GONE);
            findViewById(R.id.player_previous).setVisibility(View.GONE);
            findViewById(R.id.player_next).setVisibility(View.GONE);
            skipButton.setVisibility(View.GONE);
            introButton.setVisibility(View.GONE);
            outroButton.setVisibility(View.GONE);
            skipResetButton.setVisibility(View.GONE);
        }
        aspectButton.setText("\u81ea\u9002\u5e94");
        aspectButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                applyVideoLayout();
                Toast.makeText(PlayerActivity.this, aspectDescription(), Toast.LENGTH_SHORT).show();
            }
        });
        updateSpeedButton();
        updateDecoderButton();
        updateSkipButton();
        aspectButton.setNextFocusRightId(R.id.player_speed);
        speedButton.setNextFocusLeftId(R.id.player_aspect);
        speedButton.setNextFocusRightId(R.id.player_decoder);
        decoderButton.setNextFocusLeftId(R.id.player_speed);
        decoderButton.setNextFocusRightId(R.id.player_skip);
        skipButton.setNextFocusLeftId(R.id.player_decoder);
        skipButton.setNextFocusRightId(R.id.player_intro);
        introButton.setNextFocusLeftId(R.id.player_skip);
        introButton.setNextFocusRightId(R.id.player_outro);
        outroButton.setNextFocusLeftId(R.id.player_intro);
        outroButton.setNextFocusRightId(R.id.player_skip_reset);
        skipResetButton.setNextFocusLeftId(R.id.player_outro);
        skipResetButton.setNextFocusRightId(R.id.player_retry);
        findViewById(R.id.player_retry).setNextFocusLeftId(R.id.player_skip_reset);
        speedButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cyclePlaybackSpeed(); }
        });
        decoderButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cycleDecoderMode(); }
        });
        skipButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSkipIntroOutroPicker(); }
        });
        introButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSkipSecondsPicker(true); }
        });
        outroButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showSkipSecondsPicker(false); }
        });
        skipResetButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { resetSkipTimes(); }
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { if (fromUser && player != null) player.seekTo(progress); }
            public void onStartTrackingTouch(SeekBar bar) { handler.removeCallbacks(hideControls); }
            public void onStopTrackingTouch(SeekBar bar) { scheduleHide(); }
        });
        toggle.requestFocus();
    }

    private void initializePlayer() {
        handler.removeCallbacks(updateProgress);
        handler.removeCallbacks(hideControls);
        handler.removeCallbacks(liveReconnect);
        liveReconnectScheduled = false;
        if (player != null) {
            player.clearVideoSurface();
            player.release();
        }
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("ShijieTV/" + BuildConfig.VERSION_NAME)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(20000);
        if (playResult != null && !playResult.headers.isEmpty()) http.setDefaultRequestProperties(playResult.headers);
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        com.google.android.exoplayer2.mediacodec.MediaCodecSelector baseSelector =
                com.google.android.exoplayer2.mediacodec.MediaCodecSelector.DEFAULT;
        if (android.os.Build.VERSION.SDK_INT <= 16) {
            LegacyMediaCodecSelector.installFrameSizeWorkaround();
            baseSelector = new LegacyMediaCodecSelector();
        }
        renderers.setMediaCodecSelector(new PreferredMediaCodecSelector(
                activeDecoderMode, baseSelector));
        DefaultDataSource.Factory defaultDataSource = new DefaultDataSource.Factory(this, http);
        HlsAdFilteringDataSource.Factory dataSource =
                new HlsAdFilteringDataSource.Factory(defaultDataSource);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(live ? LIVE_MIN_BUFFER_MS : VOD_MIN_BUFFER_MS,
                        live ? LIVE_MAX_BUFFER_MS : VOD_MAX_BUFFER_MS,
                        live ? LIVE_BUFFER_FOR_PLAYBACK_MS : VOD_BUFFER_FOR_PLAYBACK_MS,
                        live ? LIVE_BUFFER_FOR_REBUFFER_MS : VOD_BUFFER_FOR_REBUFFER_MS)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();
        bandwidthMeter = new com.google.android.exoplayer2.upstream.DefaultBandwidthMeter.Builder(this).build();
        player = new ExoPlayer.Builder(this, renderers)
                .setLoadControl(loadControl)
                .setBandwidthMeter(bandwidthMeter)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSource))
                .build();
        player.setHandleAudioBecomingNoisy(true);
        player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        videoAspectRatio = 0f;
        applyVideoLayout();
        player.setVideoSurfaceView(videoSurface);
        player.addListener(new Player.Listener() {
            public void onVideoSizeChanged(VideoSize videoSize) {
                videoAspectRatio = VideoLayoutCalculator.displayAspectRatio(
                        videoSize.width,
                        videoSize.height,
                        videoSize.pixelWidthHeightRatio);
                applyVideoLayout();
                Log.i("ShijieTV", "Video layout: " + videoSize.width + "x" + videoSize.height
                        + ", rotation=" + videoSize.unappliedRotationDegrees
                        + ", aspect=" + videoAspectRatio);
            }

            public void onPlaybackStateChanged(int state) {
                loading.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                publishCastState();
                if (state == Player.STATE_BUFFERING && player != null && player.getCurrentPosition() > 1500L) {
                    stallCount++;
                    Log.w("ShijieTV", "Stall #" + stallCount + " at "
                            + (player.getCurrentPosition() / 1000) + "s, buffered="
                            + (Math.max(0L, player.getTotalBufferedDuration()) / 1000) + "s");
                    maybeSwitchForStutter();
                }
                if (state == Player.STATE_READY) {
                    playbackEndedHandled = false;
                    Log.i("ShijieTV", "Player ready: " + mediaHost(playResult.url));
                    vodRetryScheduled = false;
                    if (!live) {
                        applyIntroSkip();
                        handler.removeCallbacks(updateProgress);
                        updateProgress.run();
                    }
                    scheduleHide();
                } else if (live && state == Player.STATE_ENDED) {
                    scheduleLiveReconnect("直播流已到当前末尾");
                } else if (!live && state == Player.STATE_ENDED) {
                    if (!playbackEndedHandled) {
                        playbackEndedHandled = true;
                        savePlaybackProgress(true);
                        switchEpisode(1, true);
                    }
                }
            }
            public void onPlayerError(PlaybackException error) {
                Log.e("ShijieTV", "Player failed: " + mediaHost(playResult == null ? "" : playResult.url), error);
                if (retryWithMimeFallback(error)) return;
                if (retryWithAutomaticSoftwareDecoder(error)) return;
                if (live) {
                    scheduleLiveReconnect("直播连接中断");
                    return;
                }
                if (retryVodNetworkError(error)) return;
                loading.setVisibility(View.GONE);
                showControls();
                Toast.makeText(PlayerActivity.this, playbackErrorMessage(error), Toast.LENGTH_LONG).show();
            }
            public void onIsPlayingChanged(boolean playing) {
                if (playing) Log.i("ShijieTV", "Player started");
                if (playing) {
                    vodNetworkRetryAttempts = 0;
                    vodRetryScheduled = false;
                    updatePlayerMeta();
                    if (!live) {
                        handler.removeCallbacks(updateProgress);
                        updateProgress.run();
                    }
                } else if (!live) {
                    handler.removeCallbacks(updateProgress);
                }
                if (live && playing) {
                    handler.removeCallbacks(liveReconnect);
                    liveReconnectScheduled = false;
                    liveReconnectAttempts = 0;
                    playerMeta.setText(media.sourceName + " · 正在直播");
                }
                toggle.setText(playing ? "暂停" : "播放");
                publishCastState();
            }
        });
        player.addAnalyticsListener(new com.google.android.exoplayer2.analytics.AnalyticsListener() {
            public void onDroppedVideoFrames(com.google.android.exoplayer2.analytics.AnalyticsListener.EventTime eventTime,
                                             int dropped, long elapsedMs) {
                droppedFramesTotal += dropped;
                if (dropped > 0) {
                    Log.w("ShijieTV", "Dropped " + dropped + " frames in " + elapsedMs + "ms, total=" + droppedFramesTotal);
                }
            }
        });
        handler.removeCallbacks(statsTicker);
        handler.postDelayed(statsTicker, 5000L);
        prepare();
    }

    private void prepare() {
        if (playResult == null || playResult.url.length() == 0) return;
        loading.setVisibility(View.VISIBLE);
        introSkipApplied = false;
        outroSkipApplied = false;
        if (live) playerMeta.setText(media.sourceName + " · 正在连接直播");
        Log.i("ShijieTV", "Play url: " + playResult.url + (playResult.headers.isEmpty() ? "" : " headers=" + playResult.headers.keySet()));
        MediaItem.Builder media = new MediaItem.Builder().setUri(playResult.url);
        String mimeType = forcedMimeType.length() > 0 ? forcedMimeType : inferredMimeType(playResult.url);
        if (mimeType.length() > 0) media.setMimeType(mimeType);
        if (!live && retryPosition > 0) player.setMediaItem(media.build(), retryPosition);
        else player.setMediaItem(media.build());
        player.prepare();
        player.play();
    }

    private void applyIntroSkip() {
        if (live || introSkipApplied || player == null) return;
        int seconds = PlaybackPreferences.skipIntroSeconds(this);
        if (seconds <= 0) {
            introSkipApplied = true;
            return;
        }
        long target = seconds * 1000L;
        long duration = player.getDuration();
        if (duration > 0L && target >= duration) {
            introSkipApplied = true;
            return;
        }
        if (player.getCurrentPosition() < target) {
            player.seekTo(target);
            Toast.makeText(this, "\u5df2\u8df3\u8fc7\u7247\u5934", Toast.LENGTH_SHORT).show();
        }
        introSkipApplied = true;
    }

    private void applyOutroSkip(long position, long duration) {
        if (live || outroSkipApplied || duration <= 0L) return;
        int seconds = PlaybackPreferences.skipOutroSeconds(this);
        if (seconds <= 0 || duration <= seconds * 1000L) return;
        if (position < duration - seconds * 1000L) return;
        if (nextEpisodeIndex(episodeIndex, episodes == null ? 0 : episodes.size()) < 0) {
            outroSkipApplied = true;
            return;
        }
        outroSkipApplied = true;
        savePlaybackProgress(true);
        switchEpisode(1, true);
    }

    private void cyclePlaybackSpeed() {
        int currentIndex = 0;
        for (int i = 0; i < PLAYBACK_SPEEDS.length; i++) {
            if (Math.abs(PLAYBACK_SPEEDS[i] - playbackSpeed) < 0.01f) {
                currentIndex = i;
                break;
            }
        }
        setPlaybackSpeed(PLAYBACK_SPEEDS[(currentIndex + 1) % PLAYBACK_SPEEDS.length]);
    }

    private void setPlaybackSpeed(float speed) {
        playbackSpeed = speed;
        PlaybackPreferences.setPlaybackSpeed(this, speed);
        if (player != null) player.setPlaybackParameters(new PlaybackParameters(speed));
        updateSpeedButton();
        Toast.makeText(this, "\u64ad\u653e\u500d\u901f " + formatSpeed(speed), Toast.LENGTH_SHORT).show();
    }

    private void updateSpeedButton() {
        if (speedButton != null) speedButton.setText(formatSpeed(playbackSpeed));
    }

    private void cycleDecoderMode() {
        int currentIndex = 0;
        for (int i = 0; i < DECODER_MODES.length; i++) {
            if (DECODER_MODES[i].equals(configuredDecoderMode)) {
                currentIndex = i;
                break;
            }
        }
        configuredDecoderMode = DECODER_MODES[(currentIndex + 1) % DECODER_MODES.length];
        PlaybackPreferences.setDecoderMode(this, configuredDecoderMode);
        activeDecoderMode = PlaybackPreferences.SOFTWARE.equals(configuredDecoderMode)
                ? PlaybackPreferences.SOFTWARE : PlaybackPreferences.HARDWARE;
        autoSoftwareFallbackAttempted = false;
        retryPosition = live || player == null ? 0L : Math.max(0L, player.getCurrentPosition());
        updateDecoderButton();
        updatePlayerMeta();
        Toast.makeText(this, PlaybackPreferences.decoderLabel(configuredDecoderMode), Toast.LENGTH_SHORT).show();
        initializePlayer();
    }

    private void updateDecoderButton() {
        if (decoderButton == null) return;
        decoderButton.setText(PlaybackPreferences.decoderLabel(configuredDecoderMode));
    }

    private void showSkipIntroOutroPicker() {
        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, 0);

        final EditText intro = new EditText(this);
        intro.setSingleLine(true);
        intro.setInputType(InputType.TYPE_CLASS_NUMBER);
        intro.setHint("\u7247\u5934\u79d2\u6570\uff080-600\uff09");
        intro.setText(String.valueOf(PlaybackPreferences.skipIntroSeconds(this)));
        content.addView(intro, new LinearLayout.LayoutParams(-1, -2));

        final EditText outro = new EditText(this);
        outro.setSingleLine(true);
        outro.setInputType(InputType.TYPE_CLASS_NUMBER);
        outro.setHint("\u7247\u5c3e\u79d2\u6570\uff080-600\uff09");
        outro.setText(String.valueOf(PlaybackPreferences.skipOutroSeconds(this)));
        LinearLayout.LayoutParams outroParams = new LinearLayout.LayoutParams(-1, -2);
        outroParams.topMargin = padding / 2;
        content.addView(outro, outroParams);

        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle("\u7247\u5934\u7247\u5c3e")
                .setMessage("\u8bbe\u4e3a 0 \u79d2\u5373\u5173\u95ed\u81ea\u52a8\u8df3\u8fc7")
                .setView(content)
                .setNegativeButton("\u53d6\u6d88", null)
                .setPositiveButton("\u4fdd\u5b58", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            public void onShow(android.content.DialogInterface ignored) {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        Integer introSeconds = parseSkipSeconds(intro.getText().toString());
                        Integer outroSeconds = parseSkipSeconds(outro.getText().toString());
                        if (introSeconds == null || outroSeconds == null) {
                            Toast.makeText(PlayerActivity.this, "\u8bf7\u8f93\u5165 0-600 \u7684\u6574\u6570\u79d2\u6570", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        PlaybackPreferences.setSkipIntroSeconds(PlayerActivity.this, introSeconds);
                        PlaybackPreferences.setSkipOutroSeconds(PlayerActivity.this, outroSeconds);
                        updateSkipButton();
                        dialog.dismiss();
                    }
                });
            }
        });
        dialog.show();
    }

    private Integer parseSkipSeconds(String value) {
        try {
            int seconds = Integer.parseInt(value.trim());
            return seconds < 0 || seconds > PlaybackPreferences.MAX_SKIP_SECONDS ? null : seconds;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void resetSkipTimes() {
        PlaybackPreferences.setSkipIntroSeconds(this, 0);
        PlaybackPreferences.setSkipOutroSeconds(this, 0);
        updateSkipButton();
        Toast.makeText(this, "\u7247\u5934\u7247\u5c3e\u5df2\u91cd\u7f6e", Toast.LENGTH_SHORT).show();
    }

    private void updateSkipButton() {
        if (skipButton == null) return;
        int intro = PlaybackPreferences.skipIntroSeconds(this);
        int outro = PlaybackPreferences.skipOutroSeconds(this);
        skipButton.setText("\u7247\u5934\u5c3e");
        introButton.setText(formatSeconds(intro));
        outroButton.setText(formatSeconds(outro));
    }

    private void showSkipSecondsPicker(final boolean intro) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("\u79d2\u6570\uff080-600\uff09");
        input.setText(String.valueOf(intro
                ? PlaybackPreferences.skipIntroSeconds(this) : PlaybackPreferences.skipOutroSeconds(this)));
        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(intro ? "\u7247\u5934\u8df3\u8fc7" : "\u7247\u5c3e\u8df3\u8fc7")
                .setMessage("\u8bbe\u4e3a 0 \u79d2\u5373\u5173\u95ed")
                .setView(input)
                .setNegativeButton("\u53d6\u6d88", null)
                .setPositiveButton("\u4fdd\u5b58", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            public void onShow(android.content.DialogInterface ignored) {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    public void onClick(View view) {
                        Integer seconds = parseSkipSeconds(input.getText().toString());
                        if (seconds == null) {
                            Toast.makeText(PlayerActivity.this, "\u8bf7\u8f93\u5165 0-600 \u7684\u6574\u6570\u79d2\u6570", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (intro) PlaybackPreferences.setSkipIntroSeconds(PlayerActivity.this, seconds);
                        else PlaybackPreferences.setSkipOutroSeconds(PlayerActivity.this, seconds);
                        updateSkipButton();
                        dialog.dismiss();
                    }
                });
            }
        });
        dialog.show();
    }

    private String formatSeconds(int seconds) {
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String formatSpeed(float speed) {
        if (Math.abs(speed - Math.round(speed)) < 0.01f) {
            return String.format(Locale.US, "%.0fx", speed);
        }
        if (Math.abs(speed * 10f - Math.round(speed * 10f)) < 0.01f) {
            return String.format(Locale.US, "%.1fx", speed);
        }
        return String.format(Locale.US, "%.2fx", speed);
    }

    private void togglePlayback() {
        if (player.isPlaying()) {
            player.pause();
            savePlaybackProgress(true);
        } else if (live) {
            if (player.getPlaybackState() == Player.STATE_ENDED || player.getPlaybackState() == Player.STATE_IDLE) {
                retryPlayback();
            } else {
                player.seekToDefaultPosition();
                player.play();
            }
        } else {
            player.play();
        }
        showControls();
    }

    private void registerCastReceiver() {
        castReceiver = new BroadcastReceiver() {
            public void onReceive(Context context, Intent intent) {
                String command = intent.getStringExtra(CastController.EXTRA_COMMAND);
                if (command == null || player == null || !CastController.isOwner(PlayerActivity.this)) return;
                if ("stop".equals(command)) {
                    finish();
                    return;
                }
                if ("play".equals(command)) player.play();
                else if ("pause".equals(command)) player.pause();
                else if ("toggle".equals(command)) togglePlayback();
                else if ("seek".equals(command)) {
                    long target = Math.max(0L, intent.getLongExtra(CastController.EXTRA_POSITION, 0L));
                    long length = player.getDuration();
                    if (length > 0L && length != com.google.android.exoplayer2.C.TIME_UNSET) {
                        target = Math.min(length, target);
                    }
                    player.seekTo(target);
                }
                publishCastState();
                showControls();
            }
        };
        registerReceiver(castReceiver, new IntentFilter(CastController.ACTION_CONTROL));
    }

    private void publishCastState() {
        if (!castSession || player == null || !CastController.isOwner(this)) return;
        long length = player.getDuration();
        if (length < 0L || length == com.google.android.exoplayer2.C.TIME_UNSET) length = 0L;
        CastController.publish(this, player.isPlaying(), player.getCurrentPosition(), length);
    }

    private void retryPlayback() {
        if (!live && playbackEndedHandled && nextEpisodeIndex(episodeIndex,
                episodes == null ? 0 : episodes.size()) >= 0) {
            switchEpisode(1, true);
            return;
        }
        handler.removeCallbacks(liveReconnect);
        liveReconnectScheduled = false;
        liveReconnectAttempts = 0;
        vodNetworkRetryAttempts = 0;
        vodRetryScheduled = false;
        retryPosition = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        prepare();
    }

    private void applyVideoLayout() {
        if (videoContainer == null || videoSurface == null) return;
        int containerWidth = videoContainer.getWidth();
        int containerHeight = videoContainer.getHeight();
        if (containerWidth <= 0 || containerHeight <= 0) return;
        int[] size = VideoLayoutCalculator.fit(containerWidth, containerHeight, videoAspectRatio);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size[0], size[1]);
        params.gravity = android.view.Gravity.CENTER;
        videoSurface.setLayoutParams(params);
    }

    private String aspectDescription() {
        if (videoAspectRatio <= 0f) return "\u753b\u9762\u6bd4\u4f8b\uff1a\u6b63\u5728\u68c0\u6d4b";
        return videoAspectRatio < 1f
                ? "\u753b\u9762\u6bd4\u4f8b\uff1a\u7ad6\u5c4f\u77ed\u5267\u81ea\u9002\u5e94"
                : "\u753b\u9762\u6bd4\u4f8b\uff1a\u6a2a\u5c4f\u81ea\u9002\u5e94";
    }

    private void switchEpisode(int delta, final boolean automatic) {
        if (live || episodeSwitchInProgress) return;
        if (episodes == null || episodes.isEmpty()) return;
        final int target = delta == 1
                ? nextEpisodeIndex(episodeIndex, episodes.size()) : episodeIndex + delta;
        if (target < 0 || target >= episodes.size()) {
            if (automatic) {
                playerMeta.setText(media.siteName + " · 已播放完最后一集");
                showControls();
            } else {
                Toast.makeText(this, delta < 0 ? "已经是第一集" : "已经是最后一集", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        final Episode episode = episodes.get(target);
        episodeSwitchInProgress = true;
        if (!automatic) savePlaybackProgress(true);
        loading.setVisibility(View.VISIBLE);
        if (automatic) playerMeta.setText(media.siteName + " · 正在自动播放下一集");
        ContentRepository.get(this).resolvePlayer(media, flag, episode.id, new ContentRepository.Callback<PlayResult>() {
            public void onSuccess(PlayResult value) {
                if (destroyed || isFinishing()) return;
                episodeSwitchInProgress = false;
                episodeIndex = target;
                playResult = value;
                forcedMimeType = "";
                mimeFallbackAttempt = 0;
                vodNetworkRetryAttempts = 0;
                vodRetryScheduled = false;
                retryPosition = 0;
                autoSoftwareFallbackAttempted = false;
                activeDecoderMode = PlaybackPreferences.SOFTWARE.equals(configuredDecoderMode)
                        ? PlaybackPreferences.SOFTWARE : PlaybackPreferences.HARDWARE;
                ((TextView) findViewById(R.id.player_title)).setText(media.name + " · " + episode.name);
                if (wasStopped) {
                    pendingEpisodeInitialize = true;
                } else {
                    initializePlayer();
                }
            }
            public void onError(Exception error) {
                if (destroyed || isFinishing()) return;
                episodeSwitchInProgress = false;
                loading.setVisibility(View.GONE);
                showControls();
                String message = automatic ? "下一集加载失败，请点击重试或手动切集" : error.getMessage();
                Toast.makeText(PlayerActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    static int nextEpisodeIndex(int currentIndex, int episodeCount) {
        int next = currentIndex + 1;
        return next >= 0 && next < episodeCount ? next : -1;
    }

    /**
     * 播着播着老断（60 秒内卡两次）：多半是这条线路慢/分段有问题，
     * 与其让用户干等，不如自己换到别的站点同名影片，并从当前进度接着播。
     */
    private void maybeSwitchForStutter() {
        if (live || media == null || destroyed || autoSwitching) return;
        if (stallCount < 2) return;
        if (autoSwitchCount >= 2) return;
        long now = System.currentTimeMillis();
        if (now - lastAutoSwitchAt < 60000L && lastAutoSwitchAt > 0) return;
        autoSwitching = true;
        autoSwitchCount++;
        lastAutoSwitchAt = now;
        final long position = player == null ? retryPosition : Math.max(0L, player.getCurrentPosition());
        Log.w("ShijieTV", "卡顿达到阈值（" + stallCount + " 次），尝试换源续播 @" + (position / 1000) + "s");
        Toast.makeText(this, "线路太卡，正在自动换源…", Toast.LENGTH_SHORT).show();
        ContentRepository.get(this).findFasterAlternative(media,
                playResult == null ? "" : playResult.url,
                new ContentRepository.Callback<MediaEntry>() {
            public void onSuccess(final MediaEntry detail) {
                if (destroyed || isFinishing()) { autoSwitching = false; return; }
                if (detail == null || media.siteKey.equals(detail.siteKey)) { autoSwitching = false; return; }
                java.util.List<PlayLine> lines = TVBoxContentParser.parseLines(detail);
                final PlayLine line = TVBoxContentParser.preferredLine(lines);
                if (line == null || line.episodes.isEmpty()) { autoSwitching = false; return; }
                int index = episodeIndex < line.episodes.size() ? episodeIndex : 0;
                final Episode episode = line.episodes.get(index);
                final int target = index;
                ContentRepository.get(PlayerActivity.this).resolvePlayer(detail, line.name, episode.id,
                        new ContentRepository.Callback<PlayResult>() {
                            public void onSuccess(PlayResult value) {
                                if (destroyed || isFinishing()) { autoSwitching = false; return; }
                                autoSwitching = false;
                                Log.i("ShijieTV", "卡顿换源成功：" + detail.siteName + " → " + value.url);
                                media = detail;
                                flag = line.name;
                                episodes = new ArrayList<Episode>(line.episodes);
                                episodeIndex = target;
                                playResult = value;
                                forcedMimeType = "";
                                mimeFallbackAttempt = 0;
                                vodNetworkRetryAttempts = 0;
                                vodRetryScheduled = false;
                                autoSoftwareFallbackAttempted = false;
                                stallCount = 0;
                                droppedFramesTotal = 0;
                                retryPosition = position;
                                ((TextView) findViewById(R.id.player_title)).setText(media.name + " · " + episode.name);
                                Toast.makeText(PlayerActivity.this,
                                        "已切到 " + detail.siteName + "，从 " + format(position) + " 继续",
                                        Toast.LENGTH_SHORT).show();
                                if (wasStopped) pendingEpisodeInitialize = true;
                                else initializePlayer();
                            }

                            public void onError(Exception error) {
                                autoSwitching = false;
                                Log.w("ShijieTV", "卡顿换源失败：" + error.getMessage());
                                Toast.makeText(PlayerActivity.this,
                                        "当前线路带宽不足，没有找到更顺畅的片源", Toast.LENGTH_SHORT).show();
                            }
                        });
            }

            public void onError(Exception error) {
                autoSwitching = false;
                Log.w("ShijieTV", "卡顿换源失败：" + error.getMessage());
                Toast.makeText(PlayerActivity.this,
                        "当前线路带宽不足，没有找到更顺畅的片源", Toast.LENGTH_SHORT).show();
            }
        });
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        boolean directional = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
        if (controlsVisible && directional) {
            handler.removeCallbacks(hideControls);
            if (!controls.hasFocus()) {
                toggle.requestFocus();
                scheduleHide();
                return true;
            }
            if (!live && getCurrentFocus() == seekBar
                    && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                seekBy(keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -SEEK_INCREMENT_MS : SEEK_INCREMENT_MS);
                scheduleHide();
                return true;
            }
            if (moveControlFocus(keyCode)) {
                scheduleHide();
                return true;
            }
            if (live && (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                scheduleHide();
                return true;
            }
            scheduleHide();
            return super.onKeyDown(keyCode, event);
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && player != null) {
            if (!live) seekBy(-SEEK_INCREMENT_MS);
            showControls();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && player != null) {
            if (!live) seekBy(SEEK_INCREMENT_MS);
            showControls();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { togglePlayback(); return true; }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (!live) seekBy(SEEK_INCREMENT_MS);
            showControls();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (!live) seekBy(-SEEK_INCREMENT_MS);
            showControls();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (!controlsVisible) {
                showControls();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { showControls(); return true; }
        return super.onKeyDown(keyCode, event);
    }

    private boolean moveControlFocus(int keyCode) {
        View focused = getCurrentFocus();
        if (focused == null) return toggle.requestFocus();

        int targetId = 0;
        int focusedId = focused.getId();
        if (!live && keyCode == KeyEvent.KEYCODE_DPAD_UP && focused != seekBar) {
            targetId = R.id.player_seek;
        } else if (!live && keyCode == KeyEvent.KEYCODE_DPAD_DOWN && focused == seekBar) {
            targetId = R.id.player_toggle;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (focusedId == R.id.player_toggle) targetId = live ? 0 : R.id.player_previous;
            else if (focusedId == R.id.player_next) targetId = R.id.player_toggle;
            else if (focusedId == R.id.player_aspect) targetId = live ? R.id.player_toggle : R.id.player_next;
            else if (focusedId == R.id.player_speed) targetId = R.id.player_aspect;
            else if (focusedId == R.id.player_decoder) targetId = R.id.player_speed;
            else if (focusedId == R.id.player_skip) targetId = R.id.player_decoder;
            else if (focusedId == R.id.player_intro) targetId = R.id.player_skip;
            else if (focusedId == R.id.player_outro) targetId = R.id.player_intro;
            else if (focusedId == R.id.player_skip_reset) targetId = R.id.player_outro;
            else if (focusedId == R.id.player_retry) targetId = live ? R.id.player_decoder : R.id.player_skip_reset;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (focusedId == R.id.player_previous) targetId = R.id.player_toggle;
            else if (focusedId == R.id.player_toggle) targetId = live ? R.id.player_aspect : R.id.player_next;
            else if (focusedId == R.id.player_next) targetId = R.id.player_aspect;
            else if (focusedId == R.id.player_aspect) targetId = R.id.player_speed;
            else if (focusedId == R.id.player_speed) targetId = R.id.player_decoder;
            else if (focusedId == R.id.player_decoder) targetId = live ? R.id.player_retry : R.id.player_skip;
            else if (focusedId == R.id.player_skip) targetId = R.id.player_intro;
            else if (focusedId == R.id.player_intro) targetId = R.id.player_outro;
            else if (focusedId == R.id.player_outro) targetId = R.id.player_skip_reset;
            else if (focusedId == R.id.player_skip_reset) targetId = R.id.player_retry;
        }
        if (targetId == 0) return false;
        View target = findViewById(targetId);
        return target != null && target.requestFocus();
    }

    private void seekBy(long deltaMs) {
        if (player == null || live) return;
        long target = Math.max(0L, player.getCurrentPosition() + deltaMs);
        long duration = player.getDuration();
        if (duration > 0L) target = Math.min(duration, target);
        player.seekTo(target);
        current.setText(format(target));
        seekBar.setProgress((int) Math.min(Integer.MAX_VALUE, target));
    }

    private final Runnable updateProgress = new Runnable() {
        public void run() {
            if (player == null || live) return;
            long position = Math.max(0, player.getCurrentPosition());
            long duration = Math.max(0, player.getDuration());
            seekBar.setMax((int) Math.min(Integer.MAX_VALUE, duration));
            seekBar.setProgress((int) Math.min(Integer.MAX_VALUE, position));
            current.setText(format(position));
            total.setText(format(duration));
            applyOutroSkip(position, duration);
            if (!resumeNoticeShown && retryPosition >= 5000L && position >= retryPosition) {
                resumeNoticeShown = true;
                Toast.makeText(PlayerActivity.this, "已从 " + format(retryPosition) + " 继续播放", Toast.LENGTH_SHORT).show();
            }
            if (System.currentTimeMillis() - lastProgressSaveAt >= PROGRESS_SAVE_INTERVAL_MS) {
                savePlaybackProgress(false);
            }
            publishCastState();
            int state = player.getPlaybackState();
            if (player.getPlayWhenReady() && state != Player.STATE_IDLE && state != Player.STATE_ENDED
                    && !destroyed && !isFinishing()) {
                handler.postDelayed(this, 1000);
            }
        }
    };

    private final Runnable liveReconnect = new Runnable() {
        public void run() {
            liveReconnectScheduled = false;
            if (!live || player == null || isFinishing()) return;
            prepare();
        }
    };

    private void scheduleLiveReconnect(String reason) {
        if (!live || liveReconnectScheduled || isFinishing()) return;
        long delay = Math.min(5000L, 500L << Math.min(liveReconnectAttempts, 3));
        liveReconnectAttempts++;
        liveReconnectScheduled = true;
        loading.setVisibility(View.VISIBLE);
        playerMeta.setText(media.sourceName + " · " + reason + "，" + Math.max(1L, delay / 1000L) + " 秒后重连");
        handler.postDelayed(liveReconnect, delay);
    }

    private final Runnable hideControls = new Runnable() {
        public void run() {
            controls.clearFocus();
            top.setVisibility(View.GONE);
            controls.setVisibility(View.GONE);
            controlsVisible = false;
        }
    };
    private void showControls() {
        boolean restoreFocus = !controlsVisible || !controls.hasFocus();
        top.setVisibility(View.VISIBLE);
        controls.setVisibility(View.VISIBLE);
        controlsVisible = true;
        if (restoreFocus) toggle.requestFocus();
        scheduleHide();
    }
    private void scheduleHide() { handler.removeCallbacks(hideControls); handler.postDelayed(hideControls, 10000); }

    private String format(long millis) {
        long seconds = millis / 1000;
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String mediaHost(String value) {
        if (value != null && value.startsWith("data:")) return "data";
        try {
            URL url = new URL(value);
            String host = url.getHost();
            return host.length() == 0 ? url.getProtocol() : host;
        }
        catch (Exception ignored) { return "unknown-host"; }
    }

    private static String dataUriMimeType(String value) {
        if (value == null || !value.startsWith("data:")) return "";
        int end = value.indexOf(';');
        if (end < 0) end = value.indexOf(',');
        if (end <= 5) return "";
        String declared = value.substring(5, end).toLowerCase(Locale.US);
        if (declared.contains("mpegurl") || declared.contains("m3u8")) return MimeTypes.APPLICATION_M3U8;
        if (declared.contains("dash") || declared.contains("mpd")) return MimeTypes.APPLICATION_MPD;
        return declared;
    }

    private boolean retryWithMimeFallback(Throwable error) {
        if (!hasCause(error, "UnrecognizedInputFormatException") || mimeFallbackAttempt >= 2) return false;
        forcedMimeType = mimeFallbackAttempt++ == 0 ? MimeTypes.APPLICATION_M3U8 : MimeTypes.APPLICATION_MPD;
        Log.i("ShijieTV", "Retrying media with MIME " + forcedMimeType + ": " + mediaHost(playResult.url));
        prepare();
        return true;
    }

    private boolean retryVodNetworkError(Throwable error) {
        if (!hasCause(error, "SocketTimeoutException")
                && !hasCause(error, "ConnectException")
                && !hasCause(error, "UnknownHostException")
                && !isRetryableHttpError(error)) return false;
        if (vodNetworkRetryAttempts >= 2 || vodRetryScheduled) return false;
        vodNetworkRetryAttempts++;
        vodRetryScheduled = true;
        retryPosition = player == null ? 0 : Math.max(0, player.getCurrentPosition());
        long delay = vodNetworkRetryAttempts * 1000L;
        playerMeta.setText(media.siteName + " · 网络波动，正在第 " + vodNetworkRetryAttempts + " 次重试");
        loading.setVisibility(View.VISIBLE);
        handler.postDelayed(new Runnable() {
            public void run() {
                vodRetryScheduled = false;
                if (!isFinishing()) prepare();
            }
        }, delay);
        return true;
    }

    private boolean retryWithAutomaticSoftwareDecoder(Throwable error) {
        if (!PlaybackPreferences.AUTO.equals(configuredDecoderMode)
                || PlaybackPreferences.SOFTWARE.equals(activeDecoderMode)
                || autoSoftwareFallbackAttempted || !isDecoderError(error)) return false;
        retryPosition = player == null ? retryPosition : Math.max(0L, player.getCurrentPosition());
        autoSoftwareFallbackAttempted = true;
        activeDecoderMode = PlaybackPreferences.SOFTWARE;
        Log.w("ShijieTV", "Hardware decoder failed; retrying with software decoder");
        Toast.makeText(this, "硬件解码不兼容，已自动切换软件解码", Toast.LENGTH_SHORT).show();
        initializePlayer();
        return true;
    }

    private static boolean isDecoderError(Throwable error) {
        if (error instanceof PlaybackException) {
            int code = ((PlaybackException) error).errorCode;
            if (code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                    || code == PlaybackException.ERROR_CODE_DECODING_FAILED
                    || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) return true;
        }
        return hasCause(error, "DecoderInitializationException")
                || hasCause(error, "MediaCodecDecoderException")
                || hasCause(error, "MediaCodecVideoDecoderException")
                || hasCause(error, "MediaCodecAudioDecoderException");
    }

    private static boolean isRetryableHttpError(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof HttpDataSource.InvalidResponseCodeException)) continue;
            int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
            return code == 408 || code == 429 || code >= 500 && code <= 599;
        }
        return false;
    }

    private void updatePlayerMeta() {
        if (playerMeta == null || media == null) return;
        if (live) {
            playerMeta.setText(media.sourceName + " · 正在直播");
            return;
        }
        String decoder = PlaybackPreferences.decoderLabel(configuredDecoderMode);
        if (PlaybackPreferences.AUTO.equals(configuredDecoderMode)) {
            decoder += PlaybackPreferences.SOFTWARE.equals(activeDecoderMode) ? "（当前软件）" : "（当前硬件）";
        }
        playerMeta.setText(media.siteName + " · " + decoder);
    }

    private Episode currentEpisode() {
        if (episodes != null && episodeIndex >= 0 && episodeIndex < episodes.size()) return episodes.get(episodeIndex);
        String id = getIntent().getStringExtra("episode_id");
        String name = getIntent().getStringExtra("episode");
        return id == null || id.length() == 0 ? null : new Episode(name == null ? "" : name, id);
    }

    private void savePlaybackProgress(boolean force) {
        if (live || player == null || media == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastProgressSaveAt < PROGRESS_SAVE_INTERVAL_MS) return;
        Episode episode = currentEpisode();
        if (episode == null) return;
        long duration = player.getDuration();
        if (duration < 0 || duration == com.google.android.exoplayer2.C.TIME_UNSET) duration = 0L;
        final MediaEntry savedMedia = media;
        final String savedFlag = flag;
        final Episode savedEpisode = episode;
        final int savedEpisodeIndex = episodeIndex;
        final long savedPosition = Math.max(0L, player.getCurrentPosition());
        final long savedDuration = duration;
        final android.content.Context appContext = getApplicationContext();
        PLAYBACK_WRITER.execute(new Runnable() {
            public void run() {
                LibraryDatabase.get(appContext).savePlayback(savedMedia, savedFlag, savedEpisode,
                        savedEpisodeIndex, savedPosition, savedDuration);
            }
        });
        lastProgressSaveAt = now;
    }

    private static String playbackErrorMessage(Throwable error) {
        if (hasCause(error, "SocketTimeoutException")) return "播放地址响应超时，请重试或选择其他影片";
        if (hasCause(error, "UnknownHostException")) return "播放地址已失效或域名无法访问";
        if (hasCause(error, "SSLHandshakeException") || hasCause(error, "CertPathValidatorException")) {
            return "播放地址证书无效，请更换播放源";
        }
        if (hasCause(error, "DecoderInitializationException") || hasCause(error, "MediaCodecDecoderException")) {
            return "当前解码方式不兼容，请在设置中切换硬件/软件解码";
        }
        return "播放失败：" + (error == null || error.getMessage() == null ? "播放源不可用" : error.getMessage());
    }

    private static boolean hasCause(Throwable error, String simpleName) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (simpleName.equals(cause.getClass().getSimpleName())) return true;
        }
        return false;
    }

    private static String inferredMimeType(String value) {
        String declared = dataUriMimeType(value);
        if (declared.length() > 0) return declared;
        if (value == null) return "";
        String lower = value.toLowerCase(Locale.US);
        if (lower.contains(".m3u8") || lower.contains("type=m3u8") || lower.contains("format=m3u8")) return MimeTypes.APPLICATION_M3U8;
        if (lower.contains(".mpd") || lower.contains("type=mpd") || lower.contains("format=mpd")) return MimeTypes.APPLICATION_MPD;
        return "";
    }

    protected void onStart() {
        super.onStart();
        if (wasStopped && live && player != null) {
            liveReconnectAttempts = 0;
            if (player.getPlaybackState() == Player.STATE_ENDED || player.getPlaybackState() == Player.STATE_IDLE) {
                prepare();
            } else {
                player.seekToDefaultPosition();
                player.play();
            }
        } else if (wasStopped && !live && player != null) {
            if (pendingEpisodeInitialize) {
                pendingEpisodeInitialize = false;
                initializePlayer();
                wasStopped = false;
                return;
            }
            handler.removeCallbacks(updateProgress);
            updateProgress.run();
            if (resumeOnStart) player.play();
        }
        wasStopped = false;
    }

    protected void onStop() {
        wasStopped = true;
        resumeOnStart = player != null && player.getPlayWhenReady();
        handler.removeCallbacks(statsTicker);
        handler.removeCallbacks(liveReconnect);
        handler.removeCallbacks(updateProgress);
        handler.removeCallbacks(hideControls);
        liveReconnectScheduled = false;
        savePlaybackProgress(true);
        if (player != null) {
            player.pause();
            publishCastState();
        }
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        savePlaybackProgress(true);
        finish();
    }

    protected void onDestroy() {
        destroyed = true;
        if (castReceiver != null) {
            unregisterReceiver(castReceiver);
            castReceiver = null;
        }
        if (castSession) CastController.deactivate(this);
        savePlaybackProgress(true);
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.clearVideoSurface();
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
