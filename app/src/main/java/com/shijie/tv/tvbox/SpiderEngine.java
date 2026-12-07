package com.shijie.tv.tvbox;

import android.content.Context;
import android.os.Build;
import android.os.FileObserver;
import android.util.Log;

import com.shijie.tv.model.TVBoxConfig;
import com.shijie.tv.model.TVBoxSite;
import com.shijie.tv.net.HttpClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dalvik.system.DexClassLoader;

public class SpiderEngine {
    // Dalvik/API 16 cannot safely initialize several dynamic DEX class loaders at once.
    // Search can request multiple sources together, so serialize the heavyweight phase.
    private static final ExecutorService PREPARE_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final String BLACKLIST_PREFS = "spider_blacklist";
    private static volatile String lastSpiderKey;

    /** 最近一次准备加载的 Spider 标识（md5），用于崩溃兜底时记录不兼容 jar。 */
    static String spiderKey(String spider) {
        return spider == null ? "" : md5(spider);
    }

    /** 指定 Spider 是否已被标记为与当前设备不兼容（崩溃后自动加入黑名单）。 */
    public static boolean isBlacklisted(Context context, String spider) {
        String key = spiderKey(spider);
        if (key.length() == 0) return false;
        try {
            java.util.Set<String> set = context.getSharedPreferences(BLACKLIST_PREFS, Context.MODE_PRIVATE)
                    .getStringSet("items", null);
            return set != null && set.contains(key);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 主线程 Spider 崩溃兜底：把正在加载的 Spider 记入黑名单，避免每次启动反复崩溃。 */
    public static void rememberCrash(Context context) {
        String key = lastSpiderKey;
        if (key == null || key.length() == 0) return;
        try {
            java.util.Set<String> set = new java.util.HashSet<String>(context
                    .getSharedPreferences(BLACKLIST_PREFS, Context.MODE_PRIVATE)
                    .getStringSet("items", new java.util.HashSet<String>()));
            set.add(key);
            context.getSharedPreferences(BLACKLIST_PREFS, Context.MODE_PRIVATE)
                    .edit().putStringSet("items", set).apply();
        } catch (Throwable ignored) {
        }
    }

    public interface Callback {
        void onReady(SpiderEngine engine);
        void onError(Exception error);
    }

    private final Context context;
    private final DexClassLoader classLoader;
    private final Method proxyMethod;
    private final HashMap<String, Object> instances = new HashMap<String, Object>();
    private File capturedLegacyDex;

    private SpiderEngine(Context context, File jar) throws Exception {
        this.context = context.getApplicationContext();
        File optimized = context.getDir("spider_dex", Context.MODE_PRIVATE);
        classLoader = new DexClassLoader(jar.getAbsolutePath(), optimized.getAbsolutePath(), null, context.getClassLoader());
        proxyMethod = findProxyMethod();
        LegacyDexCapture capture = startLegacyCapture();
        try {
            initializeJar();
        } finally {
            if (capture != null) {
                capture.stopAndWait();
                if (capture.captured) capturedLegacyDex = capture.destination;
            }
        }
        repairLegacyLoader();
    }

    public void activate() { SpiderProxyServer.attach(this); }

    public static void prepare(final Context context, TVBoxConfig config, final Callback callback) {
        if (config.spider == null || config.spider.length() == 0) {
            callback.onError(new IllegalStateException("配置没有 spider 地址"));
            return;
        }
        if (isBlacklisted(context, config.spider)) {
            callback.onError(new IllegalStateException("该 Spider 与当前设备不兼容，已自动停用；请更换其他线路或删除该配置源后重新添加"));
            return;
        }
        lastSpiderKey = spiderKey(config.spider);
        File directory = context.getDir("spiders", Context.MODE_PRIVATE);
        String prefix = md5(config.spider);
        final File jar = new File(directory, prefix + "-" + config.sourceRevision + ".jar");
        File legacy = new File(directory, prefix + ".jar");
        if (legacy.exists()) legacy.delete();
        File[] cached = directory.listFiles();
        if (cached != null) {
            for (File file : cached) {
                if (!file.equals(jar) && file.getName().startsWith(prefix + "-") && file.getName().endsWith(".jar")) {
                    file.delete();
                }
            }
        }
        if (jar.exists() && jar.length() > 0) {
            prepareEngine(context, jar, callback);
            return;
        }
        HttpClient.download(config.spider, jar, new HttpClient.Callback<File>() {
            public void onSuccess(File value) {
                prepareEngine(context, value, callback);
            }
            public void onError(Exception error) { callback.onError(error); }
        });
    }

    private static void prepareEngine(final Context context, final File jar, final Callback callback) {
        PREPARE_EXECUTOR.execute(new Runnable() {
            public void run() {
                try { callback.onReady(new SpiderEngine(context, jar)); }
                catch (Throwable error) { callback.onError(asException("Spider 初始化失败", error)); }
            }
        });
    }

    public String home(TVBoxSite site) throws Exception {
        String home = invoke(site, "homeContent", new Class[]{boolean.class}, new Object[]{Boolean.TRUE});
        if (hasHomeItems(home)) return home;
        String videos = invoke(site, "homeVideoContent", new Class[0], new Object[0]);
        return mergeHomeContent(home, videos);
    }

    public String category(TVBoxSite site, String category, int page) throws Exception {
        return category(site, category, page, new HashMap<String, String>());
    }

    public String category(TVBoxSite site, String category, int page,
                           Map<String, String> filters) throws Exception {
        HashMap<String, String> extend = new HashMap<String, String>();
        if (filters != null) extend.putAll(filters);
        return invoke(site, "categoryContent",
                new Class[]{String.class, String.class, boolean.class, HashMap.class},
                new Object[]{category, String.valueOf(page), Boolean.TRUE, extend});
    }

    public String detail(TVBoxSite site, String id) throws Exception {
        List<String> ids = new ArrayList<String>();
        ids.add(id);
        return invoke(site, "detailContent", new Class[]{List.class}, new Object[]{ids});
    }

    public String search(TVBoxSite site, String keyword) throws Exception {
        return invoke(site, "searchContent", new Class[]{String.class, boolean.class}, new Object[]{keyword, Boolean.FALSE});
    }

    public String player(TVBoxSite site, String flag, String id, List<String> vipFlags) throws Exception {
        return invoke(site, "playerContent", new Class[]{String.class, String.class, List.class}, new Object[]{flag, id, vipFlags});
    }

    Object[] proxy(Map<String, String> params) throws Exception {
        if (proxyMethod == null) return null;
        Object result = proxyMethod.invoke(null, params);
        return result instanceof Object[] ? (Object[]) result : null;
    }

    static String mergeHomeContent(String home, String videos) throws Exception {
        JSONObject videoRoot = new JSONObject(videos);
        JSONArray list = videoRoot.optJSONArray("list");
        if (list == null || list.length() == 0) return home;
        try {
            JSONObject homeRoot = new JSONObject(home);
            homeRoot.put("list", list);
            return homeRoot.toString();
        } catch (Exception ignored) {
            return videos;
        }
    }

    private static boolean hasHomeItems(String value) {
        try {
            JSONArray list = new JSONObject(value).optJSONArray("list");
            return list != null && list.length() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String invoke(TVBoxSite site, String methodName, Class<?>[] types, Object[] args) throws Exception {
        Object spider = instance(site);
        Method method = spider.getClass().getMethod(methodName, types);
        Object result = method.invoke(spider, args);
        return result == null ? "{}" : String.valueOf(result);
    }

    private Object instance(TVBoxSite site) throws Exception {
        String instanceKey = site.key + "\n" + site.api + "\n" + site.extString();
        Object cached = instances.get(instanceKey);
        if (cached != null) return cached;
        String api = site.api.startsWith("csp_") ? site.api.substring(4) : site.api;
        String[] names = new String[]{api, "com.github.catvod.spider." + api, "com.github.catvod.crawler." + api};
        Exception last = null;
        for (String name : names) {
            try {
                Class<?> type = classLoader.loadClass(name);
                Object object = type.newInstance();
                try {
                    Method init = type.getMethod("init", Context.class, String.class);
                    init.invoke(object, context, site.extString());
                } catch (NoSuchMethodException ignored) {
                    Method init = type.getMethod("init", Context.class);
                    init.invoke(object, context);
                }
                instances.put(instanceKey, object);
                return object;
            } catch (Throwable error) {
                Exception failure = asException("Spider " + site.name + " 加载失败", error);
                if (!(error instanceof ClassNotFoundException) || last == null) last = failure;
            }
        }
        throw last == null ? new ClassNotFoundException(api) : last;
    }

    private void initializeJar() throws Exception {
        try {
            Class<?> init = classLoader.loadClass("com.github.catvod.spider.Init");
            Method method = init.getMethod("init", Context.class);
            if (Modifier.isStatic(method.getModifiers())) method.invoke(null, context);
        } catch (ClassNotFoundException ignored) {
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable error) {
            throw asException("Spider 全局初始化失败", error);
        }
    }

    private Method findProxyMethod() {
        try {
            Class<?> proxy = classLoader.loadClass("com.github.catvod.spider.Proxy");
            Method method = proxy.getMethod("proxy", Map.class);
            return Modifier.isStatic(method.getModifiers()) ? method : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void repairLegacyLoader() throws Exception {
        if (Build.VERSION.SDK_INT >= 21) return;
        if (capturedLegacyDex == null || !capturedLegacyDex.isFile() || capturedLegacyDex.length() == 0) return;
        File loadable = makeLoadable(capturedLegacyDex);
        if (loadable == null) return;
        File optimized = context.getDir("spider_hidden_opt", Context.MODE_PRIVATE);
        DexClassLoader repaired = new DexClassLoader(loadable.getAbsolutePath(), optimized.getAbsolutePath(), null, classLoader);

        Class<?> init = classLoader.loadClass("com.github.catvod.spider.Init");
        Object singleton = init.getMethod("get").invoke(null);
        for (Field field : init.getDeclaredFields()) {
            if (DexClassLoader.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                field.set(singleton, repaired);
                return;
            }
        }
        throw new NoSuchFieldException("Spider DexClassLoader");
    }

    private LegacyDexCapture startLegacyCapture() {
        if (Build.VERSION.SDK_INT >= 21) return null;
        File sharedDirectory = new File(context.getDir("code_cache", Context.MODE_PRIVATE), "sharedb");
        if (!sharedDirectory.exists()) sharedDirectory.mkdirs();
        File source = new File(sharedDirectory, "config.db");
        if (source.exists()) source.delete();
        File destination = new File(context.getDir("spider_hidden", Context.MODE_PRIVATE), "config.bin");
        if (destination.exists()) destination.delete();
        try {
            LegacyDexCapture capture = new LegacyDexCapture(source, destination);
            capture.start();
            return capture;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static File makeLoadable(File captured) throws Exception {
        RandomAccessFile input = new RandomAccessFile(captured, "r");
        String suffix;
        try {
            if (input.length() < 4) return null;
            int first = input.readUnsignedByte();
            int second = input.readUnsignedByte();
            int third = input.readUnsignedByte();
            int fourth = input.readUnsignedByte();
            if (first == 'd' && second == 'e' && third == 'x' && fourth == '\n') suffix = ".dex";
            else if (first == 'P' && second == 'K' && third == 3 && fourth == 4) suffix = ".jar";
            else return null;
        } finally {
            input.close();
        }
        File loadable = new File(captured.getParentFile(), "config" + suffix);
        copy(captured, loadable);
        return loadable;
    }

    private static void copy(File source, File destination) throws Exception {
        FileInputStream input = new FileInputStream(source);
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(destination);
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            output.flush();
        } finally {
            try { input.close(); } catch (Exception ignored) { }
            try { if (output != null) output.close(); } catch (Exception ignored) { }
        }
    }

    private static final class LegacyDexCapture {
        private final File source;
        private final File destination;
        private final List<RandomAccessFile> inputs = new ArrayList<RandomAccessFile>();
        private final FileObserver observer;
        private volatile boolean captured;

        LegacyDexCapture(File source, File destination) throws Exception {
            this.source = source;
            this.destination = destination;
            FileOutputStream seed = new FileOutputStream(source);
            seed.close();
            pinSource();
            observer = new FileObserver(source.getParent(), FileObserver.CREATE | FileObserver.MOVED_TO) {
                public void onEvent(int event, String path) {
                    if (source.getName().equals(path)) pinSource();
                }
            };
        }

        void start() { observer.startWatching(); }

        private synchronized void pinSource() {
            try {
                if (source.isFile()) inputs.add(new RandomAccessFile(source, "r"));
            } catch (Exception ignored) {
            }
        }

        private static boolean isLoadable(RandomAccessFile input) throws Exception {
            if (input.length() < 4) return false;
            input.seek(0);
            int first = input.readUnsignedByte();
            int second = input.readUnsignedByte();
            int third = input.readUnsignedByte();
            int fourth = input.readUnsignedByte();
            return (first == 'd' && second == 'e' && third == 'x' && fourth == '\n')
                    || (first == 'P' && second == 'K' && third == 3 && fourth == 4);
        }

        void stopAndWait() {
            try { Thread.sleep(50); }
            catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            observer.stopWatching();
            synchronized (this) {
                RandomAccessFile selected = null;
                try {
                    for (RandomAccessFile input : inputs) {
                        if (isLoadable(input) && (selected == null || input.length() > selected.length())) selected = input;
                    }
                    if (selected != null) {
                        selected.seek(0);
                        FileOutputStream output = new FileOutputStream(destination);
                        try {
                            byte[] buffer = new byte[32768];
                            int count;
                            while ((count = selected.read(buffer)) >= 0) output.write(buffer, 0, count);
                            output.flush();
                        } finally {
                            output.close();
                        }
                        captured = destination.length() > 0;
                        Log.d("ShijieTV", "Captured legacy Spider DEX: " + destination.length() + " bytes");
                    }
                } catch (Exception error) {
                    Log.w("ShijieTV", "Legacy Spider DEX capture failed", error);
                } finally {
                    for (RandomAccessFile input : inputs) {
                        try { input.close(); } catch (Exception ignored) { }
                    }
                    inputs.clear();
                    if (source.exists()) source.delete();
                }
            }
        }
    }

    public static Exception asException(String action, Throwable error) {
        Throwable cause = error;
        while ((cause instanceof InvocationTargetException || cause instanceof ExceptionInInitializerError)
                && cause.getCause() != null) cause = cause.getCause();
        if (cause instanceof ThreadDeath) throw (ThreadDeath) cause;
        if (cause instanceof VirtualMachineError) throw (VirtualMachineError) cause;
        String detail;
        if (isLegacyCompatibilityError(cause)) {
            detail = "当前 Spider 使用 Android 5.0+ ART 字节码，无法在 Android 4.1/Dalvik 上运行；请更换支持 API 16 的配置源";
        } else {
            detail = cause.getMessage();
        }
        if (detail == null || detail.length() == 0) detail = cause.getClass().getSimpleName();
        return new IllegalStateException(action + "：" + detail, cause);
    }

    public static boolean isLegacyCompatibilityError(Throwable error) {
        if (Build.VERSION.SDK_INT >= 21) return false;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof VerifyError) return true;
            String message = cause.getMessage();
            if (message != null && (message.contains("Verifier rejected") || message.contains("ART 字节码"))) return true;
        }
        return false;
    }

    private static String md5(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("MD5").digest(value.getBytes("UTF-8"));
            StringBuilder result = new StringBuilder();
            for (byte b : bytes) result.append(String.format("%02x", b & 0xff));
            return result.toString();
        } catch (Exception ignored) { return String.valueOf(value.hashCode()); }
    }
}
