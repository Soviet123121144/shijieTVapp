package com.shijie.tv.pairing;

import android.annotation.SuppressLint;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.net.URL;
import java.security.SecureRandom;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import fi.iki.elonen.NanoHTTPD;

public final class LanPairingServer extends NanoHTTPD {
    public interface Listener {
        void onConfigSubmitted(String configUrl);
    }

    private static final int MAX_REQUEST_BYTES = 16384;
    private static final int MAX_URL_LENGTH = 2048;
    private static final int DISCOVERY_PORT = 9977;
    private static final String DISCOVERY_REQUEST = "SHIJIE-TV-DISCOVER-V1";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private final String token;
    private final Listener listener;
    private final AtomicBoolean submitted = new AtomicBoolean(false);
    private DiscoveryResponder discoveryResponder;
    private String pairingUrl = "";

    private LanPairingServer(String lanAddress, String token, Listener listener) {
        super(lanAddress, 0);
        this.token = token;
        this.listener = listener;
    }

    public static LanPairingServer start(String lanAddress, Listener listener) throws IOException {
        if (lanAddress == null || lanAddress.length() == 0) {
            throw new IOException("电视未连接到可用的局域网");
        }
        LanPairingServer server = new LanPairingServer(lanAddress, randomToken(), listener);
        try {
            server.start(SOCKET_READ_TIMEOUT, true);
            server.pairingUrl = "http://" + lanAddress + ":" + server.getListeningPort()
                    + "/?token=" + server.token;
            server.discoveryResponder = new DiscoveryResponder(server);
            server.discoveryResponder.start();
            return server;
        } catch (IOException error) {
            server.stop();
            throw error;
        }
    }

    public String getPairingUrl() {
        return pairingUrl;
    }

    @Override
    public void stop() {
        DiscoveryResponder responder = discoveryResponder;
        discoveryResponder = null;
        if (responder != null) responder.close();
        super.stop();
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (Method.GET.equals(session.getMethod()) && "/".equals(uri)) {
            if (!secureEquals(token, session.getParms().get("token"))) return forbiddenPage();
            return html(Response.Status.OK, formPage(token));
        }
        if (Method.GET.equals(session.getMethod()) && "/discover".equals(uri)) {
            return json(Response.Status.OK, discoveryJson());
        }
        if (Method.POST.equals(session.getMethod()) && "/submit".equals(uri)) {
            return handleSubmission(session);
        }
        return html(Response.Status.NOT_FOUND, messagePage("页面不存在", "请重新扫描电视上的二维码。", false));
    }

    private Response handleSubmission(IHTTPSession session) {
        int contentLength = parseContentLength(session.getHeaders().get("content-length"));
        if (contentLength < 0 || contentLength > MAX_REQUEST_BYTES) {
            return html(Response.Status.BAD_REQUEST,
                    messagePage("提交内容无效", "请返回后重新填写配置接口。", false));
        }

        try {
            session.parseBody(new HashMap<String, String>());
        } catch (Exception error) {
            return html(Response.Status.BAD_REQUEST,
                    messagePage("无法读取提交内容", "请返回后重新提交。", false));
        }

        Map<String, String> parameters = session.getParms();
        if (!secureEquals(token, parameters.get("token"))) return forbiddenPage();
        if (submitted.get()) {
            return html(Response.Status.OK,
                    messagePage("已经提交", "配置接口已发送到电视，可回到电视继续操作。", true));
        }

        final String configInput = clean(parameters.get("configUrl"));
        final java.util.List<String> configUrls = splitConfigUrls(configInput);
        final String configUrl = configInput;
        if (configUrls.isEmpty() || !allValidConfigUrls(configUrls)) {
            return html(Response.Status.BAD_REQUEST, formPage(token,
                    "请输入完整、有效的 HTTP 或 HTTPS 配置接口。", configUrl));
        }
        if (!submitted.compareAndSet(false, true)) {
            return html(Response.Status.OK,
                    messagePage("已经提交", "配置接口已发送到电视，可回到电视继续操作。", true));
        }

        if (listener != null) listener.onConfigSubmitted(joinConfigUrls(configUrls));
        return html(Response.Status.OK,
                messagePage("提交成功", "配置接口已填入电视，请在电视上确认并同步。", true));
    }

    private Response forbiddenPage() {
        return html(Response.Status.FORBIDDEN,
                messagePage("配对链接无效", "请重新扫描电视当前显示的二维码。", false));
    }

    private static Response html(Response.Status status, String body) {
        Response response = newFixedLengthResponse(status, "text/html; charset=utf-8", body);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Content-Type-Options", "nosniff");
        response.addHeader("Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; "
                        + "form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        return response;
    }

    private static Response json(Response.Status status, String body) {
        Response response = newFixedLengthResponse(status, "application/json; charset=utf-8", body);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Content-Type-Options", "nosniff");
        return response;
    }

    private String discoveryJson() {
        return discoveryResponse(pairingUrl);
    }

    static String discoveryResponse(String pairingUrl) {
        return "{\"name\":\"视界 TV\",\"url\":\"" + jsonEscape(pairingUrl)
                + "\"}";
    }

    private static String formPage(String token) {
        return formPage(token, "", "");
    }

    private static String formPage(String token, String error, String previousValue) {
        String errorBlock = error.length() == 0 ? "" :
                "<p class=\"error\" role=\"alert\">" + escapeHtml(error) + "</p>";
        return page("填写配置接口",
                "<main><p class=\"brand\">视界 TV</p><h1>填写配置接口</h1>"
                        + "<p class=\"hint\">提交后，地址会自动填入电视端。</p>"
                        + errorBlock
                        + "<form action=\"/submit\" method=\"post\" id=\"config-form\">"
                        + "<input type=\"hidden\" name=\"token\" value=\"" + escapeHtml(token) + "\">"
                        + "<label for=\"config-url\">配置接口</label>"
                        + "<textarea id=\"config-url\" name=\"configUrl\" inputmode=\"url\" rows=\"5\" "
                        + "autocomplete=\"url\" maxlength=\"" + MAX_REQUEST_BYTES + "\" required autofocus "
                        + "placeholder=\"https://服务器/配置接口，或每行一个配置接口\">" + escapeHtml(previousValue) + "</textarea>"
                        + "<button type=\"submit\" id=\"submit-button\">确认填入电视</button>"
                        + "</form></main>"
                        + "<script>document.getElementById('config-form').addEventListener('submit',function(){"
                        + "var b=document.getElementById('submit-button');b.disabled=true;b.textContent='正在提交';});</script>");
    }

    private static String messagePage(String title, String message, boolean success) {
        return page(title,
                "<main><p class=\"brand\">视界 TV</p><div class=\"status "
                        + (success ? "success" : "warning") + "\">" + (success ? "&#10003;" : "!") + "</div>"
                        + "<h1>" + escapeHtml(title) + "</h1><p class=\"hint\">"
                        + escapeHtml(message) + "</p></main>");
    }

    private static String page(String title, String content) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + escapeHtml(title) + " - 视界 TV</title><style>"
                + ":root{color-scheme:dark;font-family:system-ui,-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif}"
                + "*{box-sizing:border-box}body{margin:0;min-height:100vh;min-height:100dvh;background:#070708;"
                + "color:#f7f7f8;display:grid;place-items:center;padding:24px}main{width:100%;max-width:520px}"
                + ".brand{margin:0 0 28px;color:#ff6575;font-size:15px;font-weight:700}h1{margin:0 0 12px;"
                + "font-size:32px;line-height:1.15;letter-spacing:0}.hint{margin:0 0 28px;"
                + "color:#b5b5bd;font-size:17px;line-height:1.6}label{display:block;margin-bottom:8px;font-size:15px;"
                + "font-weight:650;color:#f7f7f8}input,textarea{width:100%;min-height:54px;border:2px solid #3a3a42;"
                + "border-radius:6px;background:#111113;color:#f7f7f8;padding:12px 14px;font:inherit;font-size:16px;"
                + "outline:none}textarea{resize:vertical;line-height:1.5}input:focus,textarea:focus{border-color:#ff6575;box-shadow:0 0 0 3px rgba(255,77,97,.22)}"
                + "button{width:100%;min-height:52px;margin-top:16px;border:0;border-radius:6px;background:#ff4d61;"
                + "color:white;font:inherit;font-size:17px;font-weight:700;padding:12px 18px}button:focus-visible{"
                + "outline:3px solid white;outline-offset:3px}button:disabled{opacity:.55}.error{margin:0 0 16px;"
                + "padding:12px 14px;border-left:4px solid #ff6575;background:#251316;color:#ffd9dd;line-height:1.5}"
                + ".status{width:58px;height:58px;border-radius:50%;display:grid;place-items:center;margin-bottom:22px;"
                + "font-size:30px;font-weight:800}.success{background:#123326;color:#42d392}.warning{background:#3a2b10;"
                + "color:#f1b84b}@media(min-width:480px){h1{font-size:40px}}"
                + "@media(max-width:420px){body{padding:20px}.brand{margin-bottom:22px}}"
                + "@media(prefers-reduced-motion:reduce){*{scroll-behavior:auto!important}}"
                + "</style></head><body>" + content + "</body></html>";
    }

    public static boolean isValidConfigUrl(String address) {
        if (address == null || address.length() == 0 || address.length() > MAX_URL_LENGTH) return false;
        try {
            URL parsed = new URL(address);
            String protocol = parsed.getProtocol();
            return ("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol))
                    && parsed.getHost() != null && parsed.getHost().length() > 0
                    && parsed.getUserInfo() == null;
        } catch (Exception ignored) {
            return false;
        }
    }

    static java.util.List<String> splitConfigUrls(String value) {
        java.util.ArrayList<String> urls = new java.util.ArrayList<String>();
        if (value == null) return urls;
        String[] lines = value.replace('\r', '\n').split("\\n");
        for (String line : lines) {
            String address = line.trim();
            if (address.length() > 0 && !urls.contains(address)) urls.add(address);
        }
        return urls;
    }

    private static boolean allValidConfigUrls(java.util.List<String> urls) {
        for (String url : urls) if (!isValidConfigUrl(url)) return false;
        return true;
    }

    private static String joinConfigUrls(java.util.List<String> urls) {
        StringBuilder joined = new StringBuilder();
        for (String url : urls) {
            if (joined.length() > 0) joined.append('\n');
            joined.append(url);
        }
        return joined.toString();
    }

    public static String findLanIpv4Address() {
        String best = "";
        int bestScore = Integer.MIN_VALUE;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) return "";
            for (NetworkInterface network : Collections.list(interfaces)) {
                try {
                    if (!network.isUp() || network.isLoopback()) continue;
                } catch (Exception ignored) { }
                String interfaceName = network.getName() == null ? "" : network.getName().toLowerCase(Locale.US);
                Enumeration<InetAddress> addresses = network.getInetAddresses();
                for (InetAddress address : Collections.list(addresses)) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress()) continue;
                    String host = address.getHostAddress();
                    int score = address.isSiteLocalAddress() ? 20 : 0;
                    if (interfaceName.startsWith("wlan") || interfaceName.startsWith("eth")) score += 10;
                    if (address.isLinkLocalAddress()) score -= 30;
                    if (score > bestScore) {
                        best = host;
                        bestScore = score;
                    }
                }
            }
        } catch (Exception ignored) { }
        return best;
    }

    static boolean secureEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        int difference = expected.length() ^ actual.length();
        int count = Math.max(expected.length(), actual.length());
        for (int i = 0; i < count; i++) {
            char left = i < expected.length() ? expected.charAt(i) : 0;
            char right = i < actual.length() ? actual.charAt(i) : 0;
            difference |= left ^ right;
        }
        return difference == 0;
    }

    static String escapeHtml(String value) {
        if (value == null || value.length() == 0) return "";
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character == '&') escaped.append("&amp;");
            else if (character == '<') escaped.append("&lt;");
            else if (character == '>') escaped.append("&gt;");
            else if (character == '\"') escaped.append("&quot;");
            else if (character == '\'') escaped.append("&#39;");
            else escaped.append(character);
        }
        return escaped.toString();
    }

    private static String jsonEscape(String value) {
        if (value == null) return "";
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character == '\\') escaped.append("\\\\");
            else if (character == '"') escaped.append("\\\"");
            else if (character == '\n') escaped.append("\\n");
            else if (character == '\r') escaped.append("\\r");
            else if (character == '\t') escaped.append("\\t");
            else escaped.append(character);
        }
        return escaped.toString();
    }

    private static int parseContentLength(String value) {
        try { return value == null ? -1 : Integer.parseInt(value); }
        catch (NumberFormatException ignored) { return -1; }
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String randomToken() {
        byte[] bytes = new byte[18];
        fillRandomBytes(bytes);
        char[] hex = new char[bytes.length * 2];
        char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            hex[i * 2] = alphabet[value >>> 4];
            hex[i * 2 + 1] = alphabet[value & 0x0f];
        }
        return new String(hex);
    }

    @SuppressLint("TrulyRandom")
    private static void fillRandomBytes(byte[] bytes) {
        InputStream input = null;
        try {
            input = new FileInputStream("/dev/urandom");
            int offset = 0;
            while (offset < bytes.length) {
                int read = input.read(bytes, offset, bytes.length - offset);
                if (read < 0) break;
                offset += read;
            }
            if (offset == bytes.length) return;
        } catch (IOException ignored) {
        } finally {
            if (input != null) try { input.close(); } catch (IOException ignored) { }
        }

        SecureRandom fallback = new SecureRandom();
        fallback.setSeed(System.nanoTime() ^ System.currentTimeMillis() ^ Runtime.getRuntime().freeMemory());
        fallback.nextBytes(bytes);
    }

    private static final class DiscoveryResponder extends Thread {
        private final LanPairingServer server;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private DatagramSocket socket;

        DiscoveryResponder(LanPairingServer server) {
            super("tv-pairing-discovery");
            this.server = server;
            setDaemon(true);
        }

        @Override
        public void run() {
            try {
                socket = new DatagramSocket(DISCOVERY_PORT);
                socket.setBroadcast(true);
                byte[] buffer = new byte[128];
                while (running.get()) {
                    DatagramPacket request = new DatagramPacket(buffer, buffer.length);
                    socket.receive(request);
                    String value = new String(request.getData(), request.getOffset(), request.getLength(), UTF8);
                    if (!DISCOVERY_REQUEST.equals(value)) continue;
                    byte[] response = discoveryResponse(server.getPairingUrl()).getBytes(UTF8);
                    DatagramPacket packet = new DatagramPacket(response, response.length,
                            request.getAddress(), request.getPort());
                    socket.send(packet);
                }
            } catch (SocketException ignored) {
                if (running.get()) return;
            } catch (IOException ignored) {
                if (running.get()) return;
            } finally {
                if (socket != null) socket.close();
            }
        }

        void close() {
            running.set(false);
            if (socket != null) socket.close();
        }
    }
}
