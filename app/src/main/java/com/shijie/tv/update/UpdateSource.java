package com.shijie.tv.update;

import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

public final class UpdateSource {
    private static final String DEFAULT_MANIFEST = "update.json";

    private UpdateSource() {}

    public static String normalize(String address) throws Exception {
        String value = address == null ? "" : address.trim();
        if (value.length() == 0) return "";
        if (!value.matches("^[A-Za-z][A-Za-z0-9+.-]*://.*$")) value = "http://" + value;

        URI uri = new URI(value);
        URL parsed = uri.toURL();
        String protocol = parsed.getProtocol();
        if (!("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol))
                || parsed.getHost().length() == 0) {
            throw new IllegalArgumentException("更新来源必须是 HTTP 或 HTTPS 地址");
        }
        return parsed.toString();
    }

    public static boolean isValid(String address) {
        try { return normalize(address).length() > 0; }
        catch (Exception ignored) { return false; }
    }

    static String[] manifestCandidates(String address) throws Exception {
        String normalized = normalize(address);
        List<String> candidates = new ArrayList<String>();
        candidates.add(normalized);

        URL parsed = new URL(normalized);
        String path = parsed.getPath() == null ? "" : parsed.getPath();
        String lowerPath = path.toLowerCase();
        if (!lowerPath.endsWith(".json")) {
            if (!path.endsWith("/")) path += "/";
            URI manifest = new URI(parsed.getProtocol(), parsed.getUserInfo(), parsed.getHost(), parsed.getPort(),
                    path + DEFAULT_MANIFEST, null, null);
            String fallback = manifest.toString();
            if (!fallback.equals(normalized)) candidates.add(fallback);
        }
        return candidates.toArray(new String[candidates.size()]);
    }
}
