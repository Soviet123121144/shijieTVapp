package com.shijie.tv.tvbox;

import org.json.JSONTokener;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class TVBoxConfigNormalizer {
    private static final int MAX_INPUT_CHARS = 4 * 1024 * 1024;
    private static final int MAX_UNWRAP_STEPS = 6;
    private static final Pattern EMBEDDED_BASE64 = Pattern.compile("[A-Za-z0-9]{8}\\*\\*");

    public static final class Result {
        public final String json;
        public final String nextUrl;
        public final String format;

        private Result(String json, String nextUrl, String format) {
            this.json = json;
            this.nextUrl = nextUrl;
            this.format = format;
        }

        public boolean pointsToUrl() { return nextUrl.length() > 0; }
    }

    private TVBoxConfigNormalizer() {}

    public static Result normalize(String content) throws Exception {
        return normalize(content, "");
    }

    public static Result normalize(String content, String configKey) throws Exception {
        String value = clean(content);
        String format = "json";
        Exception lastError = null;

        for (int step = 0; step < MAX_UNWRAP_STEPS; step++) {
            checkSize(value);
            if (isHttpUrl(value)) return new Result("", value, appendFormat(format, "url"));

            String dataValue = decodeDataUri(value);
            if (dataValue != null) {
                value = clean(dataValue);
                format = appendFormat(format, "data-uri");
                continue;
            }

            String encryptedValue = decodeTvBoxEnvelope(value, configKey);
            if (encryptedValue != null && !encryptedValue.equals(value)) {
                value = clean(encryptedValue);
                format = appendFormat(format, "tvbox-encrypted");
                configKey = "";
                continue;
            }

            String stringValue = unwrapJsonString(value);
            if (stringValue != null) {
                value = clean(stringValue);
                format = appendFormat(format, "json-string");
                continue;
            }

            String scriptValue = unwrapScript(value);
            if (scriptValue != null && !scriptValue.equals(value)) {
                value = clean(scriptValue);
                format = appendFormat(format, "script-wrapper");
                continue;
            }

            String scriptTagValue = unwrapScriptTag(value);
            if (scriptTagValue != null && !scriptTagValue.equals(value)) {
                value = clean(scriptTagValue);
                format = appendFormat(format, "script-tag");
                continue;
            }

            String relaxed = removeCommentsAndTrailingCommas(value);
            try {
                JSONObject object = new JSONObject(relaxed);
                String objectValue = unwrapObjectWrapper(object);
                if (objectValue != null) {
                    value = clean(objectValue);
                    format = appendFormat(format, "object-wrapper");
                    continue;
                }
                if (!relaxed.equals(value)) format = appendFormat(format, "relaxed");
                return new Result(relaxed, "", format);
            } catch (Exception error) {
                lastError = error;
            }

            String decoded = decodeBase64(value);
            if (decoded != null) {
                value = clean(decoded);
                format = appendFormat(format, "base64");
                continue;
            }
            break;
        }

        String message = lastError == null ? "未找到 TVBox JSON 配置" : lastError.getMessage();
        throw new IllegalArgumentException(message == null || message.length() == 0 ? "配置格式无法识别" : message, lastError);
    }

    public static boolean isHttpUrl(String value) {
        if (value == null) return false;
        String candidate = value.trim();
        if (!(candidate.startsWith("http://") || candidate.startsWith("https://"))) return false;
        for (int i = 0; i < candidate.length(); i++) if (Character.isWhitespace(candidate.charAt(i))) return false;
        try {
            URI uri = URI.create(candidate);
            return uri.getRawAuthority() != null && uri.getRawAuthority().length() > 0;
        } catch (Exception ignored) {
            try { return new java.net.URL(candidate).getHost().length() > 0; }
            catch (Exception ignoredAgain) { return false; }
        }
    }

    private static String clean(String content) {
        if (content == null) return "";
        String value = content.trim();
        while (value.length() > 0 && value.charAt(0) == '\ufeff') value = value.substring(1).trim();
        return value;
    }

    private static void checkSize(String value) {
        if (value.length() > MAX_INPUT_CHARS) throw new IllegalArgumentException("配置内容超过 4 MB 限制");
    }

    private static String appendFormat(String current, String next) {
        return "json".equals(current) ? next : current + "+" + next;
    }

    private static String unwrapJsonString(String value) {
        if (value.length() < 2) return null;
        char first = value.charAt(0);
        if (first != '"' && first != '\'') return null;
        try {
            Object parsed = new JSONTokener(value).nextValue();
            return parsed instanceof String ? (String) parsed : null;
        } catch (Exception ignored) { return null; }
    }

    private static String unwrapScript(String value) {
        String trimmed = trimTerminalSemicolon(value);
        int firstObject = trimmed.indexOf('{');
        int lastObject = trimmed.lastIndexOf('}');
        if (firstObject < 0 || lastObject <= firstObject) return null;

        String prefix = trimmed.substring(0, firstObject).trim();
        String suffix = trimmed.substring(lastObject + 1).trim();
        boolean assignment = prefix.endsWith("=") || prefix.equalsIgnoreCase("export default");
        boolean callback = prefix.endsWith("(") && (suffix.equals(")") || suffix.equals(");"));
        if (!assignment && !callback) return null;
        return trimmed.substring(firstObject, lastObject + 1);
    }

    private static String unwrapScriptTag(String value) {
        String lower = value.toLowerCase(Locale.US);
        if (!lower.startsWith("<script")) return null;
        int openingEnd = value.indexOf('>');
        int closingStart = lower.lastIndexOf("</script>");
        if (openingEnd < 0 || closingStart <= openingEnd || closingStart + 9 != value.length()) return null;
        return value.substring(openingEnd + 1, closingStart).trim();
    }

    private static String unwrapObjectWrapper(JSONObject object) {
        String[] configKeys = {"sites", "lives", "spider", "parses", "flags", "ijk"};
        for (String key : configKeys) if (object.has(key)) return null;
        if (object.length() > 5) return null;
        String[] wrapperKeys = {"url", "config", "data", "content"};
        for (String key : wrapperKeys) {
            Object candidate = object.opt(key);
            if (candidate instanceof String && ((String) candidate).trim().length() > 0) return (String) candidate;
        }
        return null;
    }

    private static String trimTerminalSemicolon(String value) {
        String result = value.trim();
        while (result.endsWith(";")) result = result.substring(0, result.length() - 1).trim();
        return result;
    }

    private static String removeCommentsAndTrailingCommas(String value) {
        StringBuilder withoutComments = new StringBuilder(value.length());
        boolean inDouble = false;
        boolean inSingle = false;
        boolean escaped = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (inDouble || inSingle) {
                withoutComments.append(c);
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (inDouble && c == '"') inDouble = false;
                else if (inSingle && c == '\'') inSingle = false;
                continue;
            }
            if (c == '"') {
                inDouble = true;
                withoutComments.append(c);
                continue;
            }
            if (c == '\'') {
                inSingle = true;
                withoutComments.append(c);
                continue;
            }
            if (c == '/' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                if (next == '/') {
                    i += 2;
                    while (i < value.length() && value.charAt(i) != '\n' && value.charAt(i) != '\r') i++;
                    if (i < value.length()) withoutComments.append(value.charAt(i));
                    continue;
                }
                if (next == '*') {
                    i += 2;
                    while (i + 1 < value.length() && !(value.charAt(i) == '*' && value.charAt(i + 1) == '/')) i++;
                    i++;
                    withoutComments.append(' ');
                    continue;
                }
            }
            withoutComments.append(c);
        }

        String source = withoutComments.toString();
        StringBuilder result = new StringBuilder(source.length());
        inDouble = false;
        inSingle = false;
        escaped = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inDouble || inSingle) {
                result.append(c);
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (inDouble && c == '"') inDouble = false;
                else if (inSingle && c == '\'') inSingle = false;
                continue;
            }
            if (c == '"') inDouble = true;
            else if (c == '\'') inSingle = true;
            if (c == ',') {
                int next = i + 1;
                while (next < source.length() && Character.isWhitespace(source.charAt(next))) next++;
                if (next < source.length() && (source.charAt(next) == '}' || source.charAt(next) == ']')) continue;
            }
            result.append(c);
        }
        return result.toString().trim();
    }

    private static String decodeDataUri(String value) throws Exception {
        if (!value.regionMatches(true, 0, "data:", 0, 5)) return null;
        int comma = value.indexOf(',');
        if (comma < 0) throw new IllegalArgumentException("data URI 缺少正文");
        String metadata = value.substring(5, comma).toLowerCase();
        String payload = value.substring(comma + 1);
        if (metadata.contains(";base64")) {
            byte[] decoded = decodeBase64Bytes(payload);
            if (decoded == null) throw new IllegalArgumentException("data URI Base64 无效");
            return new String(decoded, "UTF-8");
        }
        return percentDecode(payload);
    }

    private static String percentDecode(String value) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' && i + 2 < value.length()) {
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                if (high >= 0 && low >= 0) {
                    output.write((high << 4) | low);
                    i += 2;
                    continue;
                }
            }
            byte[] bytes = String.valueOf(c).getBytes("UTF-8");
            output.write(bytes, 0, bytes.length);
        }
        return new String(output.toByteArray(), "UTF-8");
    }

    private static String decodeBase64(String value) throws Exception {
        String compact = value.replaceAll("\\s+", "");
        if (compact.length() < 16 || compact.length() % 4 == 1) return null;
        byte[] decoded = decodeBase64Bytes(compact);
        if (decoded == null || decoded.length == 0) return null;
        String text = clean(new String(decoded, "UTF-8"));
        if (!(text.startsWith("{") || text.startsWith("\"") || text.startsWith("'")
                || text.startsWith("http://") || text.startsWith("https://") || text.startsWith("data:"))) return null;
        return text;
    }

    private static String decodeTvBoxEnvelope(String value, String configKey) throws Exception {
        Matcher marker = EMBEDDED_BASE64.matcher(value);
        if (marker.find()) {
            byte[] decoded = decodeBase64Bytes(value.substring(marker.end()));
            if (decoded != null && decoded.length > 0) return new String(decoded, "UTF-8");
        }

        String compact = value.replaceAll("\\s+", "");
        if (compact.startsWith("2423") && isHex(compact) && compact.length() > 64) {
            int headerEnd = compact.indexOf("2324");
            if (headerEnd < 4 || compact.length() <= headerEnd + 4 + 26) {
                throw new IllegalArgumentException("TVBox 加密配置结构无效");
            }
            byte[] allBytes = hexBytes(compact);
            String all = new String(allBytes, "ISO-8859-1").toLowerCase(Locale.US);
            int keyStart = all.indexOf("$#");
            int keyEnd = all.indexOf("#$", keyStart + 2);
            if (keyStart < 0 || keyEnd <= keyStart + 2 || all.length() < 13) {
                throw new IllegalArgumentException("TVBox 加密配置缺少密钥或 IV");
            }
            String key = rightPad(all.substring(keyStart + 2, keyEnd), 16);
            String iv = rightPad(all.substring(all.length() - 13), 16);
            byte[] encrypted = hexBytes(compact.substring(headerEnd + 4, compact.length() - 26));
            return decrypt(encrypted, key, iv);
        }

        if (configKey != null && configKey.trim().length() > 0 && isHex(compact)) {
            return decrypt(hexBytes(compact), rightPad(configKey.trim(), 16), null);
        }
        return null;
    }

    private static String decrypt(byte[] encrypted, String key, String iv) throws Exception {
        String transformation = iv == null ? "AES/ECB/PKCS5Padding" : "AES/CBC/PKCS5Padding";
        Cipher cipher = Cipher.getInstance(transformation);
        SecretKeySpec keySpec = new SecretKeySpec(key.getBytes("UTF-8"), "AES");
        if (iv == null) cipher.init(Cipher.DECRYPT_MODE, keySpec);
        else cipher.init(Cipher.DECRYPT_MODE, keySpec, new IvParameterSpec(iv.getBytes("UTF-8")));
        return new String(cipher.doFinal(encrypted), "UTF-8");
    }

    private static String rightPad(String value, int length) {
        StringBuilder result = new StringBuilder(value == null ? "" : value.trim());
        if (result.length() > length) return result.substring(0, length);
        while (result.length() < length) result.append('0');
        return result.toString();
    }

    private static boolean isHex(String value) {
        if (value.length() < 2 || (value.length() & 1) != 0) return false;
        for (int i = 0; i < value.length(); i++) if (Character.digit(value.charAt(i), 16) < 0) return false;
        return true;
    }

    private static byte[] hexBytes(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            int high = Character.digit(value.charAt(i * 2), 16);
            int low = Character.digit(value.charAt(i * 2 + 1), 16);
            if (high < 0 || low < 0) throw new IllegalArgumentException("十六进制配置内容无效");
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private static byte[] decodeBase64Bytes(String value) {
        String compact = value.replaceAll("\\s+", "").replace('-', '+').replace('_', '/');
        while (compact.length() % 4 != 0) compact += "=";
        ByteArrayOutputStream output = new ByteArrayOutputStream(compact.length() * 3 / 4);
        int[] block = new int[4];
        for (int i = 0; i < compact.length(); i += 4) {
            int padding = 0;
            for (int j = 0; j < 4; j++) {
                char c = compact.charAt(i + j);
                if (c == '=') {
                    block[j] = 0;
                    padding++;
                } else {
                    block[j] = base64Value(c);
                    if (block[j] < 0 || padding > 0) return null;
                }
            }
            int bits = (block[0] << 18) | (block[1] << 12) | (block[2] << 6) | block[3];
            output.write((bits >> 16) & 0xff);
            if (padding < 2) output.write((bits >> 8) & 0xff);
            if (padding < 1) output.write(bits & 0xff);
            if (padding > 0 && i + 4 != compact.length()) return null;
        }
        return output.toByteArray();
    }

    private static int base64Value(char c) {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    }
}
