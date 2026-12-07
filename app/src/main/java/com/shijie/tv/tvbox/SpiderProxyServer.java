package com.shijie.tv.tvbox;

import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

public final class SpiderProxyServer extends NanoHTTPD {
    private static final String TAG = "SpiderProxyServer";
    private static final int FIRST_PORT = 9978;
    private static final int LAST_PORT = 9998;
    private static SpiderProxyServer instance;

    private volatile SpiderEngine engine;

    private SpiderProxyServer(int port) {
        super("127.0.0.1", port);
    }

    public static synchronized void startServer() {
        if (instance != null) return;
        for (int port = FIRST_PORT; port <= LAST_PORT; port++) {
            SpiderProxyServer candidate = new SpiderProxyServer(port);
            try {
                candidate.start(500, false);
                instance = candidate;
                Log.i(TAG, "Spider proxy listening on 127.0.0.1:" + port);
                return;
            } catch (Exception error) {
                candidate.stop();
            }
        }
        Log.e(TAG, "No free Spider proxy port in " + FIRST_PORT + "-" + LAST_PORT);
    }

    static void attach(SpiderEngine value) {
        startServer();
        if (instance != null) instance.engine = value;
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri() == null ? "" : session.getUri().trim();
        if (!uri.startsWith("/proxy")) return text(Response.Status.OK, "OK");

        Map<String, String> params = new HashMap<String, String>();
        params.putAll(session.getParms());
        params.putAll(session.getHeaders());
        if (session.getMethod() == Method.POST || session.getMethod() == Method.PUT) {
            Map<String, String> files = new HashMap<String, String>();
            try {
                session.parseBody(files);
                params.putAll(files);
            } catch (Exception error) {
                return text(Response.Status.BAD_REQUEST, errorMessage(error));
            }
        }

        if ("ck".equals(params.get("do"))) return text(Response.Status.OK, "OK");
        SpiderEngine current = engine;
        if (current == null) return text(Response.Status.INTERNAL_ERROR, "Spider proxy is not ready");
        try {
            return fromProxyResult(current.proxy(params));
        } catch (Throwable error) {
            Log.e(TAG, "Spider proxy request failed", error);
            return text(Response.Status.INTERNAL_ERROR, errorMessage(error));
        }
    }

    private static Response fromProxyResult(Object[] result) throws Exception {
        if (result == null || result.length < 3) {
            return text(Response.Status.INTERNAL_ERROR, "Invalid Spider proxy response");
        }
        int code = result[0] instanceof Number ? ((Number) result[0]).intValue() : 500;
        String mime = result[1] == null ? "application/octet-stream" : String.valueOf(result[1]);
        InputStream body = asStream(result[2]);
        Response response = newChunkedResponse(new ProxyStatus(code), mime, body);
        if (result.length > 3 && result[3] instanceof Map) {
            Map<?, ?> headers = (Map<?, ?>) result[3];
            for (Map.Entry<?, ?> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    response.addHeader(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        return response;
    }

    private static InputStream asStream(Object body) throws Exception {
        if (body instanceof InputStream) return (InputStream) body;
        if (body instanceof byte[]) return new ByteArrayInputStream((byte[]) body);
        return new ByteArrayInputStream(String.valueOf(body == null ? "" : body).getBytes("UTF-8"));
    }

    private static Response text(Response.Status status, String value) {
        return newFixedLengthResponse(status, MIME_PLAINTEXT, value == null ? "" : value);
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        String message = cause.getMessage();
        return message == null || message.length() == 0 ? cause.getClass().getSimpleName() : message;
    }

    private static final class ProxyStatus implements Response.IStatus {
        private final int code;

        ProxyStatus(int code) {
            this.code = code >= 100 && code <= 599 ? code : 500;
        }

        public String getDescription() {
            return code + " Proxy Status";
        }

        public int getRequestStatus() {
            return code;
        }
    }
}
