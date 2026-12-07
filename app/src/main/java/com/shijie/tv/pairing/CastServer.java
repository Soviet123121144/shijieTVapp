package com.shijie.tv.pairing;

import java.io.IOException;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import fi.iki.elonen.NanoHTTPD;

/** Token-protected mobile web remote for media playback on the TV. */
public final class CastServer extends NanoHTTPD {
    public interface Listener {
        void onCastRequested(String title, String url);
        void onControl(String command, long position);
    }

    private static final int MAX_REQUEST_BYTES = 8192;
    private static final int MAX_URL_LENGTH = 4096;
    private static final int MAX_TITLE_LENGTH = 120;
    private final String token;
    private final Listener listener;
    private final String pairingUrl;

    private CastServer(String address, String token, Listener listener) {
        super(address, 0);
        this.token = token;
        this.listener = listener;
        this.pairingUrl = "http://" + address + ":" + getListeningPort() + "/?token=" + token;
    }

    public static CastServer start(String lanAddress, Listener listener) throws IOException {
        if (lanAddress == null || lanAddress.length() == 0) {
            throw new IOException("电视未连接到可用的局域网");
        }
        CastServer server = new CastServer(lanAddress, randomToken(), listener);
        try {
            server.start(SOCKET_READ_TIMEOUT, true);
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
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (Method.GET.equals(session.getMethod()) && "/".equals(uri)) {
            if (!authorized(session)) return forbiddenPage();
            return html(Response.Status.OK, remotePage(token));
        }
        if (Method.GET.equals(session.getMethod()) && "/status".equals(uri)) {
            if (!authorized(session)) return json(Response.Status.FORBIDDEN, "{\"error\":\"forbidden\"}");
            return json(Response.Status.OK, CastController.statusJson());
        }
        if (Method.POST.equals(session.getMethod()) && "/cast".equals(uri)) {
            return handleCast(session);
        }
        if (Method.POST.equals(session.getMethod()) && "/control".equals(uri)) {
            return handleControl(session);
        }
        return html(Response.Status.NOT_FOUND, messagePage("页面不存在", "请重新打开电视上的投屏二维码。"));
    }

    private Response handleCast(IHTTPSession session) {
        Map<String, String> parameters = parseForm(session);
        if (!authorized(parameters.get("token"))) return forbiddenPage();
        String url = clean(parameters.get("url"));
        String title = clean(parameters.get("title"));
        if (!isValidMediaUrl(url)) {
            return html(Response.Status.BAD_REQUEST,
                    remotePage(token, "请输入完整的 HTTP 或 HTTPS 视频地址。", title, url));
        }
        if (title.length() == 0) title = "手机投屏";
        if (title.length() > MAX_TITLE_LENGTH) title = title.substring(0, MAX_TITLE_LENGTH);
        CastController.setPending(title, url);
        if (listener != null) listener.onCastRequested(title, url);
        return html(Response.Status.OK, messagePage("已发送到电视", "电视正在打开「" + CastControllerHtml.escape(title)
                + "」，可以返回投屏控制页继续操作。"));
    }

    private Response handleControl(IHTTPSession session) {
        Map<String, String> parameters = parseForm(session);
        if (!authorized(parameters.get("token"))) return forbiddenPage();
        String command = clean(parameters.get("command"));
        if (!("play".equals(command) || "pause".equals(command) || "toggle".equals(command)
                || "stop".equals(command) || "seek".equals(command))) {
            return json(Response.Status.BAD_REQUEST, "{\"error\":\"invalid command\"}");
        }
        long position = parseLong(parameters.get("position"));
        if ("seek".equals(command) && position < 0L) {
            return json(Response.Status.BAD_REQUEST, "{\"error\":\"invalid position\"}");
        }
        if (listener != null) listener.onControl(command, position);
        return json(Response.Status.OK, CastController.statusJson());
    }

    private Map<String, String> parseForm(IHTTPSession session) {
        int contentLength = parseContentLength(session.getHeaders().get("content-length"));
        if (contentLength < 0 || contentLength > MAX_REQUEST_BYTES) return new HashMap<String, String>();
        try {
            session.parseBody(new HashMap<String, String>());
        } catch (Exception ignored) {
            return new HashMap<String, String>();
        }
        return session.getParms();
    }

    private boolean authorized(IHTTPSession session) {
        return authorized(session.getParms().get("token"));
    }

    private boolean authorized(String value) {
        return LanPairingServer.secureEquals(token, value);
    }

    private Response forbiddenPage() {
        return html(Response.Status.FORBIDDEN, messagePage("投屏链接已失效", "请重新扫描电视上的二维码。"));
    }

    private static Response html(Response.Status status, String body) {
        Response response = newFixedLengthResponse(status, "text/html; charset=utf-8", body);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Content-Type-Options", "nosniff");
        response.addHeader("Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; "
                        + "connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        return response;
    }

    private static Response json(Response.Status status, String body) {
        Response response = newFixedLengthResponse(status, "application/json; charset=utf-8", body);
        response.addHeader("Cache-Control", "no-store");
        response.addHeader("X-Content-Type-Options", "nosniff");
        return response;
    }

    private static String remotePage(String token) {
        return remotePage(token, "", "", "");
    }

    private static String remotePage(String token, String error, String title, String url) {
        String errorBlock = error.length() == 0 ? "" : "<p class=\"error\">"
                + CastControllerHtml.escape(error) + "</p>";
        return page("手机投屏", "<main><p class=\"brand\">视界 TV</p><h1>手机投屏</h1>"
                + "<p class=\"hint\">将视频地址发送到电视播放，手机和电视需连接同一 Wi-Fi。</p>"
                + errorBlock + "<form action=\"/cast\" method=\"post\">"
                + "<input type=\"hidden\" name=\"token\" value=\"" + CastControllerHtml.escape(token) + "\">"
                + "<label for=\"title\">视频名称</label><input id=\"title\" name=\"title\" maxlength=\"120\""
                + " placeholder=\"正在播放\" value=\"" + CastControllerHtml.escape(title) + "\">"
                + "<label for=\"url\">视频地址</label><input id=\"url\" name=\"url\" type=\"url\""
                + " inputmode=\"url\" maxlength=\"4096\" required autofocus placeholder=\"https://.../video.m3u8\" value=\""
                + CastControllerHtml.escape(url) + "\"><button type=\"submit\">发送到电视</button></form>"
                + "<section class=\"remote\"><h2>当前播放</h2><p id=\"now\">正在读取...</p>"
                + "<div class=\"actions\"><button type=\"button\" onclick=\"control('play')\">播放</button>"
                + "<button type=\"button\" onclick=\"control('pause')\">暂停</button>"
                + "<button type=\"button\" onclick=\"control('stop')\">停止</button></div>"
                + "<input id=\"seek\" type=\"range\" min=\"0\" max=\"0\" value=\"0\" disabled></section></main>"
                + "<script>var t='" + CastControllerHtml.escape(token) + "',s=document.getElementById('seek'),n=document.getElementById('now');"
                + "function control(c){fetch('/control',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},"
                + "body:'token='+encodeURIComponent(t)+'&command='+c}).then(refresh)}"
                + "s.addEventListener('change',function(){fetch('/control',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},"
                + "body:'token='+encodeURIComponent(t)+'&command=seek&position='+s.value}).then(refresh)});"
                + "function refresh(){fetch('/status?token='+encodeURIComponent(t)).then(function(r){return r.json()}).then(function(v){"
                + "n.textContent=v.active?(v.title+' · '+(v.playing?'播放中':'已暂停')):'暂无播放';s.disabled=!v.active||!v.duration;"
                + "s.max=v.duration||0;s.value=v.position||0}).catch(function(){n.textContent='电视暂时无法连接';})}refresh();setInterval(refresh,2000);</script>");
    }

    private static String messagePage(String title, String message) {
        return page(title, "<main><p class=\"brand\">视界 TV</p><div class=\"status\">&#10003;</div><h1>"
                + CastControllerHtml.escape(title) + "</h1><p class=\"hint\">" + CastControllerHtml.escape(message)
                + "</p><a href=\"javascript:history.back()\">返回投屏控制</a></main>");
    }

    private static String page(String title, String content) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>"
                + CastControllerHtml.escape(title) + " - 视界 TV</title><style>"
                + ":root{color-scheme:dark;font-family:system-ui,-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif}*{box-sizing:border-box}body{margin:0;min-height:100vh;background:#070708;color:#f7f7f8;display:grid;place-items:center;padding:24px}main{width:100%;max-width:560px}.brand{margin:0 0 24px;color:#ff6575;font-weight:700}h1{margin:0 0 12px;font-size:34px}h2{margin:0 0 10px;font-size:18px}.hint{color:#b5b5bd;font-size:16px;line-height:1.6;margin:0 0 24px}label{display:block;margin:14px 0 7px;font-size:14px}input{width:100%;min-height:52px;border:2px solid #3a3a42;border-radius:6px;background:#111113;color:#fff;padding:11px 13px;font:inherit;font-size:16px}input:focus{border-color:#ff4d61;outline:none}button{min-height:48px;border:0;border-radius:6px;background:#ff4d61;color:#fff;font:inherit;font-weight:700;padding:10px 18px;cursor:pointer}form button{width:100%;margin-top:18px}.remote{margin-top:26px;padding-top:22px;border-top:1px solid #2a2a2f}.remote p{color:#b5b5bd;min-height:24px}.actions{display:flex;gap:10px;flex-wrap:wrap;margin:14px 0}.actions button{flex:1;min-width:100px;background:#25252b}.remote input[type=range]{accent-color:#ff4d61;min-height:30px;padding:0}.error{border-left:4px solid #ff6575;background:#251316;padding:12px;color:#ffd9dd}.status{color:#42d392;font-size:46px;margin-bottom:14px}a{color:#ff8190}@media(max-width:420px){body{padding:20px}h1{font-size:30px}}</style></head><body>" + content + "</body></html>";
    }

    public static boolean isValidMediaUrl(String value) {
        if (value == null || value.length() == 0 || value.length() > MAX_URL_LENGTH) return false;
        try {
            URL parsed = new URL(value);
            String protocol = parsed.getProtocol();
            return ("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol))
                    && parsed.getHost() != null && parsed.getHost().length() > 0
                    && parsed.getUserInfo() == null;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static int parseContentLength(String value) {
        try { return value == null ? -1 : Integer.parseInt(value); }
        catch (NumberFormatException ignored) { return -1; }
    }

    private static long parseLong(String value) {
        try { return value == null ? -1L : Long.parseLong(value); }
        catch (NumberFormatException ignored) { return -1L; }
    }

    private static String clean(String value) { return value == null ? "" : value.trim(); }

    private static String randomToken() { return UUID.randomUUID().toString().replace("-", ""); }

    private static final class CastControllerHtml {
        static String escape(String value) {
            if (value == null) return "";
            StringBuilder result = new StringBuilder(value.length() + 16);
            for (int i = 0; i < value.length(); i++) {
                char character = value.charAt(i);
                if (character == '&') result.append("&amp;");
                else if (character == '<') result.append("&lt;");
                else if (character == '>') result.append("&gt;");
                else if (character == '"') result.append("&quot;");
                else if (character == '\'') result.append("&#39;");
                else result.append(character);
            }
            return result.toString();
        }
    }
}
