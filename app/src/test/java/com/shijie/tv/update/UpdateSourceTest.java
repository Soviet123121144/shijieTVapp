package com.shijie.tv.update;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateSourceTest {
    @Test
    public void addsHttpSchemeToLocalComputerAddress() throws Exception {
        assertEquals("http://192.168.31.241:8000/dist", UpdateSource.normalize("192.168.31.241:8000/dist"));
    }

    @Test
    public void triesDirectoryManifestAfterOriginalAddress() throws Exception {
        assertArrayEquals(new String[]{
                        "http://192.168.31.241:8000/dist",
                        "http://192.168.31.241:8000/dist/update.json"
                },
                UpdateSource.manifestCandidates("192.168.31.241:8000/dist"));
    }

    @Test
    public void keepsCompleteJsonEndpointAsOnlyCandidate() throws Exception {
        assertArrayEquals(new String[]{"https://example.com/releases/update.json?channel=tv"},
                UpdateSource.manifestCandidates("https://example.com/releases/update.json?channel=tv"));
    }

    @Test
    public void validatesOnlyHttpSourcesWithHosts() {
        assertTrue(UpdateSource.isValid("192.168.1.2:8000/apk"));
        assertTrue(UpdateSource.isValid("https://updates.example.com/stable"));
        assertFalse(UpdateSource.isValid("file:///sdcard/update.json"));
        assertFalse(UpdateSource.isValid("not a host"));
    }
}
