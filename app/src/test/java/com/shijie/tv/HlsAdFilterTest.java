package com.shijie.tv;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HlsAdFilterTest {
    @Test
    public void removesNumberingOutlierIslandBetweenContentGroups() {
        StringBuilder playlist = header();
        appendGroup(playlist, "clip", 0, 10, 6);
        appendGroup(playlist, "clip", 425339, 4, 7);
        appendGroup(playlist, "clip", 10, 12, 6);
        playlist.append("#EXT-X-ENDLIST\n");

        HlsAdFilter.Result result = HlsAdFilter.filter(playlist.toString());

        assertEquals(4, result.removedSegments);
        assertEquals(16000L, result.removedDurationMs);
        assertFalse(result.playlist.contains("clip0425339.ts"));
        assertTrue(result.playlist.contains("clip000009.ts"));
        assertTrue(result.playlist.contains("clip000010.ts"));
        assertFalse(result.playlist.contains("#EXT-X-DISCONTINUITY\n#EXT-X-DISCONTINUITY"));
    }

    @Test
    public void preservesOrdinaryDiscontinuityGroups() {
        StringBuilder playlist = header();
        appendGroup(playlist, "clip", 0, 10, 6);
        appendGroup(playlist, "clip", 10, 5, 6);
        appendGroup(playlist, "clip", 15, 10, 6);
        playlist.append("#EXT-X-ENDLIST\n");

        HlsAdFilter.Result result = HlsAdFilter.filter(playlist.toString());

        assertEquals(0, result.removedSegments);
        assertEquals(playlist.toString(), result.playlist);
    }

    @Test
    public void preservesMasterPlaylistAndLowConfidenceMediaPlaylist() {
        String master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nvideo.m3u8\n";
        assertEquals(master, HlsAdFilter.filter(master).playlist);

        StringBuilder shortPlaylist = header();
        appendGroup(shortPlaylist, "clip", 0, 4, 6);
        appendGroup(shortPlaylist, "clip", 425339, 3, 7);
        appendGroup(shortPlaylist, "clip", 4, 4, 6);
        assertEquals(0, HlsAdFilter.filter(shortPlaylist.toString()).removedSegments);
    }

    private static StringBuilder header() {
        return new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-PLAYLIST-TYPE:VOD\n");
    }

    private static void appendGroup(StringBuilder playlist, String prefix, int start,
                                    int count, int digits) {
        playlist.append("#EXT-X-DISCONTINUITY\n");
        for (int i = 0; i < count; i++) {
            playlist.append("#EXTINF:4.000,\n");
            playlist.append(prefix).append(pad(start + i, digits)).append(".ts\n");
        }
    }

    private static String pad(int value, int digits) {
        String result = String.valueOf(value);
        while (result.length() < digits) result = "0" + result;
        return result;
    }
}
