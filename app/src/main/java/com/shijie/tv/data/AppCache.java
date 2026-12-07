package com.shijie.tv.data;

import android.content.Context;

import com.shijie.tv.net.ImageLoader;

import java.io.File;
import java.util.Locale;

public final class AppCache {
    private AppCache() {}

    public static long diskSize(Context context) { return sizeOf(context.getCacheDir()); }

    public static long totalSize(Context context) {
        return diskSize(context) + ImageLoader.memoryCacheBytes();
    }

    public static long clearDisk(Context context) {
        File directory = context.getCacheDir();
        long bytes = sizeOf(directory);
        File[] children = directory == null ? null : directory.listFiles();
        if (children != null) for (File child : children) delete(child);
        return bytes;
    }

    public static void clearMemory(Context context) {
        ImageLoader.clearMemoryCache();
        ContentRepository.get(context).clearMemoryCache();
        LiveRepository.get(context).clearMemoryCache();
    }

    public static String format(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double value = bytes / 1024.0;
        if (value < 1024.0) return String.format(Locale.US, "%.1f KB", value);
        value /= 1024.0;
        if (value < 1024.0) return String.format(Locale.US, "%.1f MB", value);
        return String.format(Locale.US, "%.2f GB", value / 1024.0);
    }

    private static long sizeOf(File file) {
        if (file == null || !file.exists()) return 0L;
        if (file.isFile()) return file.length();
        long size = 0L;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) size += sizeOf(child);
        return size;
    }

    private static boolean delete(File file) {
        if (file == null || !file.exists()) return true;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        return file.delete();
    }
}
