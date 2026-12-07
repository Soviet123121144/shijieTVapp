package com.shijie.tv.net;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import com.shijie.tv.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ImageLoader {
    private static final int DEFAULT_DECODE_DIMENSION = 640;
    private static final int MAX_DECODE_DIMENSION = 720;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(16 * 1024) {
        protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount() / 1024; }
    };
    private static final Map<String, List<WeakReference<ImageView>>> IN_FLIGHT =
            new HashMap<String, List<WeakReference<ImageView>>>();
    private static final ExecutorService DECODE_EXECUTOR = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 解码结果先攒着，每帧只在主线程刷一次，避免一批图片同时回来把列表刷成帧风暴。 */
    private static final Map<String, Bitmap> READY_IMAGES = new HashMap<String, Bitmap>();
    private static final Map<String, List<WeakReference<ImageView>>> READY_TARGETS =
            new HashMap<String, List<WeakReference<ImageView>>>();
    private static boolean drainScheduled;
    private static final Runnable DRAIN = new Runnable() {
        public void run() {
            drainScheduled = false;
            if (READY_IMAGES.isEmpty()) return;
            Map<String, Bitmap> images = new HashMap<String, Bitmap>(READY_IMAGES);
            Map<String, List<WeakReference<ImageView>>> targets =
                    new HashMap<String, List<WeakReference<ImageView>>>(READY_TARGETS);
            READY_IMAGES.clear();
            READY_TARGETS.clear();
            for (Map.Entry<String, Bitmap> entry : images.entrySet()) {
                List<WeakReference<ImageView>> list = targets.get(entry.getKey());
                if (list == null) continue;
                apply(entry.getKey(), entry.getValue(), list);
            }
        }
    };

    private ImageLoader() {}

    public static void clearMemoryCache() { CACHE.evictAll(); }

    public static long memoryCacheBytes() { return (long) CACHE.size() * 1024L; }

    public static void load(final ImageView view, final String url) {
        view.setTag(url);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (url == null || url.length() == 0) {
            showPlaceholder(view);
            return;
        }
        Bitmap cached = CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        showPlaceholder(view);
        List<WeakReference<ImageView>> targets = IN_FLIGHT.get(url);
        if (targets != null) {
            addTarget(targets, view);
            return;
        }
        targets = new ArrayList<WeakReference<ImageView>>();
        targets.add(new WeakReference<ImageView>(view));
        IN_FLIGHT.put(url, targets);
        request(url, url, false, decodeDimension(view));
    }

    private static void request(final String cacheKey, final String requestUrl,
                                final boolean retried, final int targetDimension) {
        HttpClient.getBytes(requestUrl, Collections.<String, String>emptyMap(), new HttpClient.Callback<byte[]>() {
            public void onSuccess(final byte[] value) {
                DECODE_EXECUTOR.execute(new Runnable() {
                    public void run() {
                        final Bitmap bitmap = decode(value, targetDimension);
                        MAIN.post(new Runnable() {
                            public void run() {
                                if (bitmap == null && retryHttps(cacheKey, requestUrl, retried,
                                        targetDimension)) return;
                                complete(cacheKey, bitmap);
                            }
                        });
                    }
                });
            }

            public void onError(Exception error) {
                if (!retryHttps(cacheKey, requestUrl, retried, targetDimension)) complete(cacheKey, null);
            }
        });
    }

    private static boolean retryHttps(String cacheKey, String requestUrl, boolean retried,
                                      int targetDimension) {
        if (retried || !requestUrl.startsWith("http://")) return false;
        request(cacheKey, "https://" + requestUrl.substring(7), true, targetDimension);
        return true;
    }

    private static void addTarget(List<WeakReference<ImageView>> targets, ImageView view) {
        for (WeakReference<ImageView> target : targets) {
            if (target.get() == view) return;
        }
        targets.add(new WeakReference<ImageView>(view));
    }

    private static int decodeDimension(ImageView view) {
        int width = view.getWidth();
        int height = view.getHeight();
        int largest = Math.max(width, height);
        if (largest <= 0) return DEFAULT_DECODE_DIMENSION;
        return Math.max(320, Math.min(MAX_DECODE_DIMENSION, largest * 2));
    }

    private static Bitmap decode(byte[] value, int targetDimension) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(value, 0, value.length, bounds);
        int sample = 1;
        int largest = Math.max(bounds.outWidth, bounds.outHeight);
        int target = targetDimension <= 0 ? DEFAULT_DECODE_DIMENSION : targetDimension;
        while (largest / sample > target) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, sample);
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeByteArray(value, 0, value.length, options);
    }

    private static void complete(String url, Bitmap bitmap) {
        List<WeakReference<ImageView>> targets = IN_FLIGHT.remove(url);
        if (bitmap != null) CACHE.put(url, bitmap);
        if (targets == null || targets.isEmpty()) return;
        READY_IMAGES.put(url, bitmap);
        READY_TARGETS.put(url, targets);
        if (drainScheduled) return;
        drainScheduled = true;
        MAIN.post(DRAIN);
    }

    private static void apply(String url, Bitmap bitmap, List<WeakReference<ImageView>> targets) {
        for (WeakReference<ImageView> target : targets) {
            ImageView view = target.get();
            if (view == null || !url.equals(view.getTag())) continue;
            if (bitmap != null) {
                view.setScaleType(ImageView.ScaleType.CENTER_CROP);
                view.setImageBitmap(bitmap);
            } else showPlaceholder(view);
        }
    }

    private static void showPlaceholder(ImageView view) {
        view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        view.setBackgroundColor(0xFF1B1B1F);
        view.setImageResource(R.mipmap.ic_launcher);
    }
}
