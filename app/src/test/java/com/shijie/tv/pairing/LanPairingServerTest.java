package com.shijie.tv.pairing;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LanPairingServerTest {
    @Test
    public void validatesOnlyHttpAndHttpsUrlsWithoutCredentials() {
        assertTrue(LanPairingServer.isValidConfigUrl("https://example.com/config/sync.php?token=abc"));
        assertTrue(LanPairingServer.isValidConfigUrl("http://192.168.1.8:8080/api"));
        assertFalse(LanPairingServer.isValidConfigUrl("file:///sdcard/config.json"));
        assertFalse(LanPairingServer.isValidConfigUrl("https://user:pass@example.com/config"));
        assertFalse(LanPairingServer.isValidConfigUrl("not a url"));
    }

    @Test
    public void comparesPairingTokensWithoutPrefixMatches() {
        assertTrue(LanPairingServer.secureEquals("abc123", "abc123"));
        assertFalse(LanPairingServer.secureEquals("abc123", "abc12"));
        assertFalse(LanPairingServer.secureEquals("abc123", "abc1234"));
        assertFalse(LanPairingServer.secureEquals("abc123", null));
    }

    @Test
    public void splitsAndDeduplicatesMultipleConfigUrls() {
        assertEquals(Arrays.asList(
                        "https://example.com/one",
                        "http://192.168.1.8:8080/two"),
                LanPairingServer.splitConfigUrls(
                        "\nhttps://example.com/one\nhttp://192.168.1.8:8080/two\nhttps://example.com/one\n"));
    }

    @Test
    public void escapesSubmittedValuesBeforeRenderingHtml() {
        assertEquals("&lt;tag a=&quot;x&quot;&gt;Tom &amp; &#39;Sue&#39;&lt;/tag&gt;",
                LanPairingServer.escapeHtml("<tag a=\"x\">Tom & 'Sue'</tag>"));
    }

    @Test
    public void servesPhoneFormAndDeliversOneSubmission() throws Exception {
        final String[] received = new String[1];
        LanPairingServer server = LanPairingServer.start("127.0.0.1", new LanPairingServer.Listener() {
            public void onConfigSubmitted(String configUrl) { received[0] = configUrl; }
        });
        try {
            String pairingUrl = server.getPairingUrl();
            String discovery = read(new URL("http://127.0.0.1:" + server.getListeningPort()
                    + "/discover").openStream());
            assertTrue(discovery.contains("\"url\":\""));
            assertTrue(discovery.contains(pairingUrl));
            String form = read(new URL(pairingUrl).openStream());
            assertTrue(form.contains("填写配置接口"));
            assertTrue(form.contains("<textarea id=\"config-url\""));

            String token = pairingUrl.substring(pairingUrl.indexOf("token=") + "token=".length());
            String configUrl = "https://example.com/config/sync.php?key=one&mode=tv";
            String body = "token=" + URLEncoder.encode(token, "UTF-8")
                    + "&configUrl=" + URLEncoder.encode(configUrl, "UTF-8");
            byte[] bytes = body.getBytes("UTF-8");
            HttpURLConnection connection = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + server.getListeningPort() + "/submit").openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setDoOutput(true);
            OutputStream output = connection.getOutputStream();
            output.write(bytes);
            output.close();

            assertEquals(200, connection.getResponseCode());
            assertTrue(read(connection.getInputStream()).contains("提交成功"));
            assertEquals(configUrl, received[0]);
            connection.disconnect();
        } finally {
            server.stop();
        }
    }

    @Test
    public void servesPhoneFormAndDeliversMultipleSubmissionsAsLines() throws Exception {
        final String[] received = new String[1];
        LanPairingServer server = LanPairingServer.start("127.0.0.1", new LanPairingServer.Listener() {
            public void onConfigSubmitted(String configUrl) { received[0] = configUrl; }
        });
        try {
            String pairingUrl = server.getPairingUrl();
            String token = pairingUrl.substring(pairingUrl.indexOf("token=") + "token=".length());
            String configUrls = "https://example.com/one\nhttp://192.168.1.8:8080/two";
            String body = "token=" + URLEncoder.encode(token, "UTF-8")
                    + "&configUrl=" + URLEncoder.encode(configUrls, "UTF-8");
            byte[] bytes = body.getBytes("UTF-8");
            HttpURLConnection connection = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + server.getListeningPort() + "/submit").openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setFixedLengthStreamingMode(bytes.length);
            connection.setDoOutput(true);
            OutputStream output = connection.getOutputStream();
            output.write(bytes);
            output.close();

            assertEquals(200, connection.getResponseCode());
            assertEquals(configUrls, received[0]);
            connection.disconnect();
        } finally {
            server.stop();
        }
    }

    private static String read(InputStream input) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, "UTF-8"));
        StringBuilder content = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) content.append(line);
        reader.close();
        return content.toString();
    }
}
