package com.shijie.tv.pairing;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CastServerTest {
    @Test
    public void acceptsHttpMediaUrlsOnly() {
        assertTrue(CastServer.isValidMediaUrl("https://media.example/video.m3u8?token=a"));
        assertTrue(CastServer.isValidMediaUrl("http://192.168.1.5:8000/video.mp4"));
        assertFalse(CastServer.isValidMediaUrl("file:///sdcard/video.mp4"));
        assertFalse(CastServer.isValidMediaUrl("javascript:alert(1)"));
        assertFalse(CastServer.isValidMediaUrl("https://user:password@media.example/video.mp4"));
        assertFalse(CastServer.isValidMediaUrl("https:///missing-host"));
    }

    @Test
    public void statusEscapesTitle() {
        CastController.deactivate(new Object());
        CastController.activate(this, "A\"B", "https://media.example/a.mp4");
        String status = CastController.statusJson();
        assertTrue(status.contains("A\\\"B"));
        assertTrue(status.contains("\"active\":true"));
        CastController.deactivate(this);
    }
}
