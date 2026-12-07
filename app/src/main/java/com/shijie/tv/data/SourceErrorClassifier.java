package com.shijie.tv.data;

import java.util.Locale;

public final class SourceErrorClassifier {
    public static final class Result {
        public final String state;
        public final String message;

        Result(String state, String message) {
            this.state = state;
            this.message = message;
        }
    }

    private SourceErrorClassifier() {}

    public static boolean looksLikeHtml(String body) {
        String value = normalize(body);
        if (!value.startsWith("<")) return false;
        return value.startsWith("<!doctype html") || value.startsWith("<!--")
                || value.startsWith("<html") || value.startsWith("<head")
                || value.startsWith("<body") || value.startsWith("<iframe")
                || value.startsWith("<script");
    }

    public static Result http(int statusCode, String body) {
        String value = normalize(body);
        if (looksLikeHtml(body)) {
            if (value.contains("<iframe") || value.contains("验证码") || value.contains("verification")) {
                return new Result("需网页验证", "该地址返回多仓或网页验证入口，不是可直接加载的 TVBox 配置。请先在浏览器完成验证并取得真实接口地址。");
            }
            return new Result("不是配置内容", "该地址返回的是网页，不是可直接同步的 TVBox 配置接口。");
        }
        if (statusCode == 404) return new Result("地址已失效", "配置地址已失效（HTTP 404）。");
        return new Result("HTTP " + statusCode, "配置服务器返回 HTTP " + statusCode + "。");
    }

    public static Result network(Exception error) {
        String type = error == null ? "" : error.getClass().getName().toLowerCase(Locale.US);
        String detail = error == null || error.getMessage() == null ? "" : error.getMessage();
        String lowerDetail = detail.toLowerCase(Locale.US);
        String causeText = collectCauseText(error);
        if (containsAny(causeText, "certificateexpired", "certificate expired", "certificate has expired", "not yet valid")) {
            return new Result("证书已过期", "远端 HTTPS 证书已过期或尚未生效，请更换配置地址。");
        }
        if (containsAny(causeText, "no subject alternative dns name", "hostname mismatch", "hostname verification", "does not match", "not verified")) {
            return new Result("证书域名不匹配", "HTTPS 证书与域名不匹配，请更换配置地址。");
        }
        if (containsAny(causeText, "unable to find valid certification path", "trust anchor", "unknown_ca", "certificate_unknown", "certpath")) {
            return new Result("证书不受信任", "HTTPS 证书链不受信任，请更新证书或更换配置地址。");
        }
        if (type.contains("unknownhost")) return new Result("域名失效", "无法解析域名，配置地址可能已经失效。");
        if (type.contains("timeout")) return new Result("连接超时", "连接超时，请检查电视网络或更换配置地址。");
        if (type.contains("ssl") || type.contains("certpath")) return new Result("TLS不兼容", "HTTPS 证书或 TLS 与 Android 4.1 不兼容。");
        if (type.contains("socket") && (lowerDetail.contains("reset") || lowerDetail.contains("broken pipe"))) {
            return new Result("服务器拒绝", "连接被配置服务器中断，地址可能已经停用。");
        }
        return new Result("连接失败", detail.length() == 0 ? "配置地址连接失败。" : "配置地址连接失败：" + detail);
    }

    private static String collectCauseText(Throwable error) {
        StringBuilder result = new StringBuilder();
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 16) {
            result.append(' ').append(current.getClass().getName()).append(' ');
            if (current.getMessage() != null) result.append(current.getMessage());
            current = current.getCause();
        }
        return result.toString().toLowerCase(Locale.US);
    }

    private static boolean containsAny(String value, String... candidates) {
        for (String candidate : candidates) if (value.contains(candidate)) return true;
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.US);
    }
}
