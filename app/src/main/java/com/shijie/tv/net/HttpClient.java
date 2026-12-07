package com.shijie.tv.net;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.shijie.tv.BuildConfig;
import com.shijie.tv.R;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.IDN;
import java.net.URI;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class HttpClient {
    private static final String TAG = "ShijieHttp";
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 12000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 30000;
    private static final int LARGE_TEXT_READ_TIMEOUT_MS = 180000;
    private static final int RANGE_READ_TIMEOUT_MS = 20000;
    private static final int RANGE_CHUNK_BYTES = 256 * 1024;
    private static final long RANGE_DOWNLOAD_THRESHOLD_BYTES = RANGE_CHUNK_BYTES * 2L;

    private static volatile Context applicationContext;
    private static volatile OkHttpClient client;

    public static final class HttpStatusException extends IOException {
        public final int statusCode;
        public final String responseBody;

        HttpStatusException(int statusCode, String responseBody) {
            super("HTTP " + statusCode);
            this.statusCode = statusCode;
            this.responseBody = responseBody == null ? "" : responseBody;
        }
    }

    public static final class TextResponse {
        public final String finalUrl;
        public final String body;

        TextResponse(String finalUrl, String body) {
            this.finalUrl = finalUrl;
            this.body = body;
        }
    }

    public interface Callback<T> {
        void onSuccess(T value);
        void onError(Exception error);
    }

    public interface Cancellable {
        void cancel();
    }

    public interface ProgressCallback {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    private static final class RawResponse {
        final String finalUrl;
        final byte[] data;

        RawResponse(String finalUrl, byte[] data) {
            this.finalUrl = finalUrl;
            this.data = data;
        }
    }

    private static final class RequestToken implements Cancellable {
        private volatile boolean cancelled;
        private volatile Call call;

        public void cancel() {
            cancelled = true;
            final Call current = call;
            if (current != null) CANCEL_EXECUTOR.execute(new Runnable() {
                public void run() { current.cancel(); }
            });
        }

        void attach(Call value) {
            call = value;
            if (cancelled) value.cancel();
        }

        void clear(Call value) {
            if (call == value) call = null;
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4);
    private static final ExecutorService RANGE_EXECUTOR = Executors.newFixedThreadPool(4);
    private static final ExecutorService SEARCH_EXECUTOR = Executors.newFixedThreadPool(8);
    private static final ExecutorService IMAGE_EXECUTOR = Executors.newFixedThreadPool(3);
    private static final ExecutorService CANCEL_EXECUTOR = Executors.newSingleThreadExecutor();

    private HttpClient() {}

    /** Initializes the request client with an application-scoped, request-only DNS override. */
    public static void configureDns(Context context) {
        applicationContext = context == null ? null : context.getApplicationContext();
        synchronized (HttpClient.class) {
            client = buildClient(applicationContext, null, null);
        }
    }

    public static OkHttpClient okHttpClient() {
        return requestClient();
    }

    public static Dns requestDns() {
        return DnsApiResolver.requestDns(applicationContext);
    }

    public static boolean enableLegacyTls(Context context) {
        InputStream certificate = null;
        try {
            TrustManagerFactory systemFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            systemFactory.init((KeyStore) null);

            CertificateFactory certificateFactory = CertificateFactory.getInstance("X.509");
            KeyStore supplementalStore = KeyStore.getInstance(KeyStore.getDefaultType());
            supplementalStore.load(null, null);
            int[] roots = new int[]{
                    R.raw.digicert_global_root_g2,
                    R.raw.isrg_root_x1,
                    R.raw.usertrust_rsa_certification_authority,
                    R.raw.sectigo_public_server_authentication_root_r46
            };
            for (int i = 0; i < roots.length; i++) {
                certificate = context.getResources().openRawResource(roots[i]);
                Certificate root = certificateFactory.generateCertificate(certificate);
                supplementalStore.setCertificateEntry("supplemental-root-" + i, root);
                certificate.close();
                certificate = null;
            }
            TrustManagerFactory supplementalFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            supplementalFactory.init(supplementalStore);

            X509TrustManager system = findTrustManager(systemFactory.getTrustManagers());
            X509TrustManager supplemental = findTrustManager(supplementalFactory.getTrustManagers());
            CompositeTrustManager composite = new CompositeTrustManager(system, supplemental);
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, new TrustManager[]{composite}, null);
            SSLSocketFactory socketFactory = new Tls12SocketFactory(sslContext.getSocketFactory());
            HttpsURLConnection.setDefaultSSLSocketFactory(socketFactory);
            applicationContext = context.getApplicationContext();
            synchronized (HttpClient.class) {
                client = buildClient(applicationContext, socketFactory, composite);
            }
            return true;
        } catch (Exception error) {
            Log.w(TAG, "Unable to initialize legacy TLS compatibility", error);
            configureDns(context);
            return false;
        } finally {
            try { if (certificate != null) certificate.close(); } catch (Exception ignored) { }
        }
    }

    private static X509TrustManager findTrustManager(TrustManager[] managers) throws Exception {
        for (TrustManager manager : managers) {
            if (manager instanceof X509TrustManager) return (X509TrustManager) manager;
        }
        throw new IllegalStateException("No X509 trust manager");
    }

    private static OkHttpClient buildClient(Context context, SSLSocketFactory socketFactory,
                                             X509TrustManager trustManager) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .dns(DnsApiResolver.requestDns(context))
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(DEFAULT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(DEFAULT_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true);
        if (socketFactory != null && trustManager != null) {
            builder.sslSocketFactory(socketFactory, trustManager);
        }
        return builder.build();
    }

    private static OkHttpClient requestClient() {
        OkHttpClient value = client;
        if (value != null) return value;
        synchronized (HttpClient.class) {
            if (client == null) client = buildClient(applicationContext, null, null);
            return client;
        }
    }

    public static void getString(final String url, final Map<String, String> headers, final Callback<String> callback) {
        getTextResponse(url, headers, new Callback<TextResponse>() {
            public void onSuccess(TextResponse value) { callback.onSuccess(value.body); }
            public void onError(Exception error) { callback.onError(error); }
        });
    }

    public static Cancellable getStringCancellable(final String url, final Map<String, String> headers,
                                                   final Callback<String> callback) {
        return getStringCancellable(url, headers, callback, EXECUTOR);
    }

    public static Cancellable getSearchStringCancellable(final String url,
                                                         final Map<String, String> headers,
                                                         final Callback<String> callback) {
        return getStringCancellable(url, headers, callback, SEARCH_EXECUTOR);
    }

    private static Cancellable getStringCancellable(final String url, final Map<String, String> headers,
                                                    final Callback<String> callback,
                                                    ExecutorService requestExecutor) {
        final RequestToken token = new RequestToken();
        requestExecutor.execute(new Runnable() {
            public void run() {
                if (token.cancelled) return;
                try {
                    RawResponse response = request(url, headers, token);
                    if (!token.cancelled) postSuccess(callback, new String(response.data, "UTF-8"));
                } catch (Exception error) {
                    if (!token.cancelled) postError(callback, error);
                }
            }
        });
        return token;
    }

    public static void getTextResponse(final String url, final Map<String, String> headers,
                                       final Callback<TextResponse> callback) {
        getTextResponse(url, headers, DEFAULT_READ_TIMEOUT_MS, callback);
    }

    public static void getLargeTextResponse(final String url, final Map<String, String> headers,
                                            final Callback<TextResponse> callback) {
        getTextResponse(url, headers, LARGE_TEXT_READ_TIMEOUT_MS, callback);
    }

    private static void getTextResponse(final String url, final Map<String, String> headers,
                                        final int readTimeoutMs, final Callback<TextResponse> callback) {
        EXECUTOR.execute(new Runnable() {
            public void run() {
                try {
                    RawResponse response = readTimeoutMs == LARGE_TEXT_READ_TIMEOUT_MS
                            ? requestLargeText(url, headers)
                            : request(url, headers, null, readTimeoutMs);
                    postSuccess(callback, new TextResponse(response.finalUrl, new String(response.data, "UTF-8")));
                } catch (Exception error) {
                    Log.w(TAG, "Text request failed: " + url, error);
                    postError(callback, error);
                }
            }
        });
    }

    public static void getBytes(final String url, final Map<String, String> headers, final Callback<byte[]> callback) {
        IMAGE_EXECUTOR.execute(new Runnable() {
            public void run() {
                try { postSuccess(callback, request(url, headers, null, DEFAULT_READ_TIMEOUT_MS).data); }
                catch (Exception error) { postError(callback, error); }
            }
        });
    }

    public static void download(final String url, final File destination, final Callback<File> callback) {
        download(url, destination, null, callback);
    }

    public static void download(final String url, final File destination, final ProgressCallback progress,
                                final Callback<File> callback) {
        EXECUTOR.execute(new Runnable() {
            public void run() {
                Response response = null;
                InputStream input = null;
                FileOutputStream output = null;
                try {
                    response = execute(url, null, null, DEFAULT_READ_TIMEOUT_MS);
                    int code = response.code();
                    ResponseBody body = response.body();
                    if (code < 200 || code >= 400) {
                        throw new HttpStatusException(code, body == null ? "" : body.string());
                    }
                    File parent = destination.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new IOException("Unable to create download directory");
                    }
                    if (body == null) throw new IOException("Empty response body");
                    input = body.byteStream();
                    output = new FileOutputStream(destination);
                    byte[] buffer = new byte[32768];
                    long downloaded = 0;
                    long total = body.contentLength();
                    long lastProgress = 0;
                    int count;
                    while ((count = input.read(buffer)) >= 0) {
                        output.write(buffer, 0, count);
                        downloaded += count;
                        long now = System.currentTimeMillis();
                        if (progress != null && now - lastProgress >= 250) {
                            postProgress(progress, downloaded, total);
                            lastProgress = now;
                        }
                    }
                    output.flush();
                    if (progress != null) postProgress(progress, downloaded, total);
                    postSuccess(callback, destination);
                } catch (Exception error) {
                    if (destination.exists()) destination.delete();
                    postError(callback, error);
                } finally {
                    try { if (input != null) input.close(); } catch (Exception ignored) { }
                    try { if (output != null) output.close(); } catch (Exception ignored) { }
                    if (response != null) response.close();
                }
            }
        });
    }

    private static RawResponse request(String address, Map<String, String> headers, RequestToken token,
                                       int readTimeoutMs) throws Exception {
        Response response = execute(address, headers, token, readTimeoutMs);
        try {
            int code = response.code();
            ResponseBody body = response.body();
            byte[] data = body == null ? new byte[0] : body.bytes();
            if (code < 200 || code >= 400) {
                throw new HttpStatusException(code, new String(data, "UTF-8"));
            }
            return new RawResponse(response.request().url().toString(), data);
        } finally {
            if (token != null) token.clear(token.call);
            response.close();
        }
    }

    private static RawResponse request(String address, Map<String, String> headers,
                                       RequestToken token) throws Exception {
        return request(address, headers, token, DEFAULT_READ_TIMEOUT_MS);
    }

    private static RawResponse requestLargeText(String address, Map<String, String> headers) throws Exception {
        Log.i(TAG, "Large text probe: " + address);
        Map<String, String> probeHeaders = new LinkedHashMap<String, String>();
        if (headers != null) probeHeaders.putAll(headers);
        probeHeaders.put("Range", "bytes=0-0");
        Response probe = execute(address, probeHeaders, null, DEFAULT_READ_TIMEOUT_MS);
        long contentLength;
        String finalUrl;
        boolean supportsRanges;
        try {
            int code = probe.code();
            if (code < 200 || code >= 400) throw new HttpStatusException(code, bodyString(probe));
            contentLength = parseContentRangeTotal(probe.header("Content-Range"));
            if (contentLength < 0) contentLength = parseContentLength(probe.header("Content-Length"));
            finalUrl = probe.request().url().toString();
            supportsRanges = code == 206 || "bytes".equalsIgnoreCase(probe.header("Accept-Ranges"));
        } finally {
            probe.close();
        }

        Log.i(TAG, "Large text probe result: bytes=" + contentLength + ", ranges=" + supportsRanges);
        if (!supportsRanges || contentLength < RANGE_DOWNLOAD_THRESHOLD_BYTES) {
            return request(address, headers, null, LARGE_TEXT_READ_TIMEOUT_MS);
        }

        int count = (int) ((contentLength + RANGE_CHUNK_BYTES - 1L) / RANGE_CHUNK_BYTES);
        @SuppressWarnings("unchecked")
        Future<RawResponse>[] futures = new Future[count];
        for (int i = 0; i < count; i++) {
            final long start = (long) i * RANGE_CHUNK_BYTES;
            final long end = Math.min(contentLength - 1L, start + RANGE_CHUNK_BYTES - 1L);
            final String rangeUrl = finalUrl;
            final Map<String, String> rangeHeaders = new LinkedHashMap<String, String>();
            if (headers != null) rangeHeaders.putAll(headers);
            rangeHeaders.put("Range", "bytes=" + start + "-" + end);
            futures[i] = RANGE_EXECUTOR.submit(new Callable<RawResponse>() {
                public RawResponse call() throws Exception {
                    return requestRange(rangeUrl, rangeHeaders, start, end);
                }
            });
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream((int) Math.min(contentLength, Integer.MAX_VALUE));
        for (Future<RawResponse> future : futures) output.write(future.get().data);
        return new RawResponse(finalUrl, output.toByteArray());
    }

    private static RawResponse requestRange(String address, Map<String, String> headers,
                                            long start, long end) throws Exception {
        Exception lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try { return requestRangeOnce(address, headers, start, end); }
            catch (Exception error) {
                lastError = error;
                if (attempt < 2) {
                    try { Thread.sleep(250L); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw interrupted;
                    }
                }
            }
        }
        throw lastError;
    }

    private static RawResponse requestRangeOnce(String address, Map<String, String> headers,
                                                long start, long end) throws Exception {
        Response response = execute(address, headers, null, RANGE_READ_TIMEOUT_MS);
        try {
            if (response.code() != 206) {
                throw new IOException("HTTP range response " + response.code() + " for bytes=" + start + "-" + end);
            }
            ResponseBody body = response.body();
            return new RawResponse(response.request().url().toString(), body == null ? new byte[0] : body.bytes());
        } finally {
            response.close();
        }
    }

    private static Response execute(String address, Map<String, String> headers, RequestToken token,
                                    int readTimeoutMs) throws Exception {
        Request.Builder builder = new Request.Builder()
                .url(networkUrl(address).toString())
                .header("User-Agent", "Mozilla/5.0 (Linux; Android TV) ShijieTV/" + BuildConfig.VERSION_NAME)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-cache")
                .header("Pragma", "no-cache")
                .get();
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) builder.header(entry.getKey(), entry.getValue());
            }
        }
        OkHttpClient requestClient = readTimeoutMs == DEFAULT_READ_TIMEOUT_MS
                ? requestClient()
                : requestClient().newBuilder().readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).build();
        Call call = requestClient.newCall(builder.build());
        if (token != null) token.attach(call);
        try {
            return call.execute();
        } catch (Exception error) {
            if (token != null) token.clear(call);
            throw error;
        }
    }

    public static URL networkUrl(String address) throws Exception {
        URL parsed = new URL(address);
        String host = parsed.getHost();
        if (host == null || host.length() == 0) return parsed;
        String asciiHost = host.indexOf(':') >= 0 ? host : IDN.toASCII(host);
        boolean needsEncoding = !asciiHost.equals(host);
        for (int i = 0; i < address.length() && !needsEncoding; i++) {
            char value = address.charAt(i);
            needsEncoding = value > 127 || value == ' ';
        }
        if (!needsEncoding) return parsed;
        URI normalized = new URI(parsed.getProtocol(), parsed.getUserInfo(), asciiHost, parsed.getPort(),
                parsed.getPath(), parsed.getQuery(), parsed.getRef());
        return new URL(normalized.toASCIIString());
    }

    private static long parseContentLength(String value) {
        try { return value == null ? -1L : Long.parseLong(value); }
        catch (Exception ignored) { return -1L; }
    }

    private static long parseContentRangeTotal(String value) {
        if (value == null) return -1L;
        int slash = value.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= value.length()) return -1L;
        return parseContentLength(value.substring(slash + 1).trim());
    }

    private static String bodyString(Response response) {
        try {
            return response.body() == null ? "" : response.body().string();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static <T> void postSuccess(final Callback<T> callback, final T value) {
        mainHandler().post(new Runnable() { public void run() { callback.onSuccess(value); } });
    }

    private static <T> void postError(final Callback<T> callback, final Exception error) {
        mainHandler().post(new Runnable() { public void run() { callback.onError(error); } });
    }

    private static void postProgress(final ProgressCallback callback, final long downloaded, final long total) {
        mainHandler().post(new Runnable() { public void run() { callback.onProgress(downloaded, total); } });
    }

    private static Handler mainHandler() {
        return MainHandlerHolder.INSTANCE;
    }

    private static final class MainHandlerHolder {
        static final Handler INSTANCE = new Handler(Looper.getMainLooper());
    }
}
