package com.shijie.tv.update;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateInfoTest {
    @Test
    public void parsesNestedManifestAliasesAndRelativeApkUrl() throws Exception {
        String json = "{\"data\":{\"version_code\":7,\"version\":\"1.4.0\",\"download_url\":\"../apk/app.apk\",\"sha_256\":\"AA BB\",\"file_size\":1024,\"min_sdk\":16,\"force\":true}}";
        UpdateInfo info = UpdateInfo.parse("https://example.com/releases/channel", json);
        assertEquals(7, info.versionCode);
        assertEquals("1.4.0", info.versionName);
        assertEquals("https://example.com/apk/app.apk", info.apkUrl);
        assertEquals("aabb", info.sha256);
        assertEquals(1024, info.size);
        assertEquals(16, info.minSdk);
        assertTrue(info.mandatory);
    }

    @Test
    public void comparesOnlyMonotonicVersionCode() throws Exception {
        UpdateInfo info = UpdateInfo.parse("https://example.com/update", "{\"versionCode\":2,\"versionName\":\"0.0.1\",\"apkUrl\":\"app.apk\"}");
        assertTrue(info.isNewerThan(1));
        assertFalse(info.isNewerThan(2));
        assertFalse(info.isNewerThan(3));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsManifestWithoutVersionCode() throws Exception {
        UpdateInfo.parse("https://example.com/update", "{\"apkUrl\":\"app.apk\"}");
    }
}
