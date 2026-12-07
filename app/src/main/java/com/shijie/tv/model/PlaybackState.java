package com.shijie.tv.model;

public class PlaybackState {
    public String flag = "";
    public String episodeId = "";
    public String episodeName = "";
    public int episodeIndex;
    public long positionMs;
    public long durationMs;

    public boolean canResume() {
        return episodeId.length() > 0 && positionMs >= 5000L;
    }
}
