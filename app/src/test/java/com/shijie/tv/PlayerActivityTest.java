package com.shijie.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PlayerActivityTest {
    @Test
    public void nextEpisodeStopsAtEndOfPlaylist() {
        assertEquals(1, PlayerActivity.nextEpisodeIndex(0, 3));
        assertEquals(2, PlayerActivity.nextEpisodeIndex(1, 3));
        assertEquals(-1, PlayerActivity.nextEpisodeIndex(2, 3));
        assertEquals(-1, PlayerActivity.nextEpisodeIndex(0, 0));
    }
}
