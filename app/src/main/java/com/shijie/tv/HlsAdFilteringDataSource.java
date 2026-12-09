package com.shijie.tv;

import android.net.Uri;
import android.util.Log;

import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class HlsAdFilteringDataSource implements DataSource {
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private static final int MAX_FILTERABLE_PLAYLIST_BYTES = 4 * 1024 * 1024;

    static final class Factory implements DataSource.Factory {
        private final DataSource.Factory upstreamFactory;

        Factory(DataSource.Factory upstreamFactory) { this.upstreamFactory = upstreamFactory; }

        @Override
        public DataSource createDataSource() {
            return new HlsAdFilteringDataSource(upstreamFactory.createDataSource());
        }
    }

    private final DataSource upstream;
    private byte[] filteredData;
    private int filteredPosition;
    private Uri openedUri;
    private Map<String, List<String>> responseHeaders = Collections.emptyMap();
    private boolean upstreamOpen;

    private HlsAdFilteringDataSource(DataSource upstream) { this.upstream = upstream; }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        upstream.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        // 上一次没关干净就再开时，DefaultDataSource 会直接抛 IllegalStateException，
        // 把真正的网络错误盖掉（电视上重试时必现），这里先强制收尾。
        if (upstreamOpen) {
            try {
                upstream.close();
            } catch (Exception ignored) {
            }
            upstreamOpen = false;
        }
        filteredData = null;
        filteredPosition = 0;
        openedUri = null;
        responseHeaders = Collections.emptyMap();

        try {
            return openUpstream(dataSpec);
        } catch (IOException error) {
            closeUpstreamQuietly();
            throw error;
        } catch (RuntimeException error) {
            closeUpstreamQuietly();
            throw error;
        }
    }

    private void closeUpstreamQuietly() {
        if (!upstreamOpen) return;
        try {
            upstream.close();
        } catch (Exception ignored) {
        }
        upstreamOpen = false;
    }

    private long openUpstream(DataSpec dataSpec) throws IOException {
        long length = upstream.open(dataSpec);
        upstreamOpen = true;
        openedUri = upstream.getUri();
        if (dataSpec.position != 0L || !isM3u8(dataSpec.uri)
                || length > MAX_FILTERABLE_PLAYLIST_BYTES) return length;

        ByteArrayOutputStream output = new ByteArrayOutputStream(length > 0L && length < 1048576L
                ? (int) length : 32768);
        byte[] buffer = new byte[8192];
        int read;
        boolean tooLarge = false;
        while ((read = upstream.read(buffer, 0, buffer.length)) != -1) {
            if (output.size() > MAX_FILTERABLE_PLAYLIST_BYTES - read) {
                tooLarge = true;
                break;
            }
            output.write(buffer, 0, read);
        }
        if (tooLarge) {
            upstream.close();
            upstreamOpen = false;
            length = upstream.open(dataSpec);
            upstreamOpen = true;
            openedUri = upstream.getUri();
            return length;
        }
        responseHeaders = upstream.getResponseHeaders();
        upstream.close();
        upstreamOpen = false;

        byte[] original = output.toByteArray();
        try {
            HlsAdFilter.Result result = HlsAdFilter.filter(new String(original, UTF_8));
            filteredData = result.playlist.getBytes(UTF_8);
            if (result.removedSegments > 0) {
                Log.i("ShijieTV", "Filtered " + result.removedSegments + " HLS ad segments ("
                        + result.removedDurationMs + " ms)");
            }
        } catch (RuntimeException error) {
            Log.w("ShijieTV", "HLS ad filtering skipped", error);
            filteredData = original;
        }
        return filteredData.length;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (filteredData == null) return upstream.read(buffer, offset, length);
        if (filteredPosition >= filteredData.length) return -1;
        int count = Math.min(length, filteredData.length - filteredPosition);
        System.arraycopy(filteredData, filteredPosition, buffer, offset, count);
        filteredPosition += count;
        return count;
    }

    @Override
    public Uri getUri() {
        return upstreamOpen ? upstream.getUri() : openedUri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return upstreamOpen ? upstream.getResponseHeaders() : responseHeaders;
    }

    @Override
    public void close() throws IOException {
        filteredData = null;
        filteredPosition = 0;
        if (upstreamOpen) upstream.close();
        upstreamOpen = false;
    }

    private static boolean isM3u8(Uri uri) {
        if (uri == null) return false;
        String value = uri.toString().toLowerCase(Locale.US);
        int query = value.indexOf('?');
        if (query >= 0) value = value.substring(0, query);
        return value.endsWith(".m3u8");
    }
}
