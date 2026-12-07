package com.shijie.tv.tvbox;

import org.junit.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TVBoxConfigNormalizerTest {
    @Test
    public void acceptsCommentsTrailingCommasAndKeepsUrlStrings() throws Exception {
        TVBoxConfigNormalizer.Result result = TVBoxConfigNormalizer.normalize(
                "{/* note */\n\"sites\":[{\"api\":\"https://example.com/api\",},],// end\n}");

        assertFalse(result.pointsToUrl());
        assertTrue(result.json.contains("https://example.com/api"));
        assertFalse(result.json.contains("/* note */"));
        assertTrue(result.format.contains("relaxed"));
    }

    @Test
    public void unwrapsBase64DataUriAndScriptResponses() throws Exception {
        TVBoxConfigNormalizer.Result base64 = TVBoxConfigNormalizer.normalize(
                "eyJzaXRlcyI6W3sia2V5IjoiZGVtbyIsImFwaSI6Imh0dHBzOi8vZXhhbXBsZS5jb20vYXBpIn1dfQ==");
        TVBoxConfigNormalizer.Result data = TVBoxConfigNormalizer.normalize(
                "data:application/json,%7B%22sites%22%3A%5B%5D%7D");
        TVBoxConfigNormalizer.Result script = TVBoxConfigNormalizer.normalize(
                "window.tvbox = {\"sites\":[]};");
        TVBoxConfigNormalizer.Result scriptTag = TVBoxConfigNormalizer.normalize(
                "<script type=\"application/javascript\">window.tvbox = {\"sites\":[]};</script>");

        assertTrue(base64.json.contains("demo"));
        assertEquals("{\"sites\":[]}", data.json);
        assertEquals("{\"sites\":[]}", script.json);
        assertEquals("{\"sites\":[]}", scriptTag.json);
    }

    @Test
    public void unwrapsPlainQuotedAndObjectUrlPointers() throws Exception {
        assertEquals("https://example.com/no-suffix",
                TVBoxConfigNormalizer.normalize("https://example.com/no-suffix").nextUrl);
        assertEquals("https://example.com/config.txt",
                TVBoxConfigNormalizer.normalize("\"https://example.com/config.txt\"").nextUrl);
        assertEquals("https://example.com/config.api",
                TVBoxConfigNormalizer.normalize("{\"data\":\"https://example.com/config.api\"}").nextUrl);
        assertEquals("http://饭太硬.net/配置/入口",
                TVBoxConfigNormalizer.normalize("\"http://饭太硬.net/配置/入口\"").nextUrl);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsHtmlAndUnrelatedText() throws Exception {
        TVBoxConfigNormalizer.normalize("<html><body>not a config</body></html>");
    }

    @Test
    public void recognizesUnicodeAndAsciiHttpUrls() {
        assertTrue(TVBoxConfigNormalizer.isHttpUrl("http://饭太硬.net/tv"));
        assertTrue(TVBoxConfigNormalizer.isHttpUrl("https://example.com/a.json?x=1"));
        assertFalse(TVBoxConfigNormalizer.isHttpUrl("file:///tmp/config.json"));
        assertFalse(TVBoxConfigNormalizer.isHttpUrl("https://example.com/a b"));
    }

    @Test
    public void decryptsTvBoxHexCbcEnvelope() throws Exception {
        String json = "{\"sites\":[{\"key\":\"encrypted\",\"api\":\"https://example.com/api\"}]}";
        String header = "$#123456#$";
        String tail = "1784006728382";
        byte[] encrypted = encrypt(json, "1234560000000000", "1784006728382000");
        String envelope = hex(header.getBytes("ISO-8859-1")) + hex(encrypted) + hex(tail.getBytes("ISO-8859-1"));

        TVBoxConfigNormalizer.Result result = TVBoxConfigNormalizer.normalize(envelope);

        assertTrue(result.json.contains("encrypted"));
        assertTrue(result.format.contains("tvbox-encrypted"));
    }

    @Test
    public void decryptsPkKeyEcbEnvelope() throws Exception {
        String json = "{\"sites\":[]}";
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec("secret0000000000".getBytes("UTF-8"), "AES"));
        String encrypted = hex(cipher.doFinal(json.getBytes("UTF-8")));

        assertEquals(json, TVBoxConfigNormalizer.normalize(encrypted, "secret").json);
    }

    private static byte[] encrypt(String value, String key, String iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key.getBytes("UTF-8"), "AES"),
                new IvParameterSpec(iv.getBytes("UTF-8")));
        return cipher.doFinal(value.getBytes("UTF-8"));
    }

    private static String hex(byte[] value) {
        StringBuilder result = new StringBuilder(value.length * 2);
        for (byte item : value) result.append(String.format("%02x", item & 0xff));
        return result.toString();
    }
}
