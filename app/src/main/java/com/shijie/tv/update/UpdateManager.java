package com.shijie.tv.update;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import com.shijie.tv.BuildConfig;
import com.shijie.tv.net.HttpClient;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class UpdateManager {
    public interface CheckListener {
        void onStatus(String message, boolean error, boolean finished);
    }

    private static final String PREFS = "updates";
    private static final String KEY_AUTO = "auto_check";
    private static final String KEY_URL = "manifest_url";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_PENDING_APK = "pending_apk";
    private static final long AUTO_CHECK_INTERVAL = 24L * 60L * 60L * 1000L;
    private static final int REQUEST_INSTALL_PERMISSION = 7102;
    private static final ExecutorService VERIFY_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean checking;

    private UpdateManager() {}

    public static boolean isAutoCheckEnabled(Context context) {
        return preferences(context).getBoolean(KEY_AUTO, true);
    }

    public static void setAutoCheckEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_AUTO, enabled).apply();
    }

    public static String getManifestUrl(Context context) {
        SharedPreferences preferences = preferences(context);
        if (preferences.contains(KEY_URL)) return preferences.getString(KEY_URL, "").trim();
        return BuildConfig.UPDATE_MANIFEST_URL.trim();
    }

    public static void setManifestUrl(Context context, String url) {
        String value = url == null ? "" : url.trim();
        try { value = UpdateSource.normalize(value); }
        catch (Exception ignored) { }
        preferences(context).edit().putString(KEY_URL, value).apply();
    }

    public static String normalizeManifestUrl(String url) throws Exception {
        return UpdateSource.normalize(url);
    }

    public static boolean isValidManifestUrl(String url) {
        return UpdateSource.isValid(url);
    }

    public static void checkOnLaunch(Activity activity) {
        if (!isAutoCheckEnabled(activity)) return;
        if (getManifestUrl(activity).length() == 0) return;
        long lastCheck = preferences(activity).getLong(KEY_LAST_CHECK, 0);
        if (System.currentTimeMillis() - lastCheck < AUTO_CHECK_INTERVAL) return;
        check(activity, false, null);
    }

    public static void checkNow(Activity activity, CheckListener listener) {
        check(activity, true, listener);
    }

    private static void check(final Activity activity, final boolean userInitiated, final CheckListener listener) {
        if (checking) {
            notifyStatus(listener, "已有更新检查正在进行", false, true);
            return;
        }
        final String manifestUrl = getManifestUrl(activity);
        if (!UpdateSource.isValid(manifestUrl)) {
            String message = "请先配置有效的更新来源";
            notifyStatus(listener, message, true, true);
            if (userInitiated) Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            return;
        }
        checking = true;
        preferences(activity).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
        notifyStatus(listener, "正在检查更新…", false, false);
        try {
            requestManifest(activity, userInitiated, listener, UpdateSource.manifestCandidates(manifestUrl), 0);
        } catch (Exception error) {
            checking = false;
            reportCheckError(activity, userInitiated, listener, error);
        }
    }

    private static void requestManifest(final Activity activity, final boolean userInitiated,
                                        final CheckListener listener, final String[] candidates,
                                        final int index) {
        final String candidate = candidates[index];
        if (index > 0) notifyStatus(listener, "正在读取目录中的 update.json…", false, false);
        HttpClient.getTextResponse(candidate, null, new HttpClient.Callback<HttpClient.TextResponse>() {
            public void onSuccess(HttpClient.TextResponse response) {
                try {
                    UpdateInfo info = UpdateInfo.parse(response.finalUrl, response.body);
                    checking = false;
                    handleUpdateInfo(activity, userInitiated, listener, info);
                } catch (Exception error) {
                    tryNextManifest(activity, userInitiated, listener, candidates, index, error);
                }
            }

            public void onError(Exception error) {
                tryNextManifest(activity, userInitiated, listener, candidates, index, error);
            }
        });
    }

    private static void tryNextManifest(Activity activity, boolean userInitiated, CheckListener listener,
                                        String[] candidates, int index, Exception error) {
        if (index + 1 < candidates.length) {
            requestManifest(activity, userInitiated, listener, candidates, index + 1);
            return;
        }
        checking = false;
        reportCheckError(activity, userInitiated, listener, error);
    }

    private static void handleUpdateInfo(Activity activity, boolean userInitiated, CheckListener listener,
                                         UpdateInfo info) {
        if (info.minSdk > Build.VERSION.SDK_INT) {
            String message = "新版本需要 Android API " + info.minSdk + "，当前设备无法安装";
            notifyStatus(listener, message, true, true);
            if (userInitiated) Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            return;
        }
        if (!info.isNewerThan(BuildConfig.VERSION_CODE)) {
            String message = "当前已是最新版 v" + BuildConfig.VERSION_NAME;
            notifyStatus(listener, message, false, true);
            if (userInitiated) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            return;
        }
        notifyStatus(listener, "发现新版本 v" + info.versionName, false, true);
        if (!activity.isFinishing()) showUpdateDialog(activity, info);
    }

    private static void showUpdateDialog(final Activity activity, final UpdateInfo info) {
        StringBuilder message = new StringBuilder();
        message.append("当前版本：v").append(BuildConfig.VERSION_NAME)
                .append("\n新版本：v").append(info.versionName);
        if (info.size > 0) message.append("\n安装包：").append(formatBytes(info.size));
        if (info.notes.length() > 0) message.append("\n\n").append(info.notes);
        message.append("\n\n下载后将由系统安装器确认安装。");

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(info.mandatory ? "发现必须更新" : "发现新版本")
                .setMessage(message.toString())
                .setPositiveButton("下载并安装", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { downloadAndInstall(activity, info); }
                });
        if (!info.mandatory) builder.setNegativeButton("稍后", null);
        AlertDialog dialog = builder.create();
        dialog.setCancelable(!info.mandatory);
        dialog.setCanceledOnTouchOutside(!info.mandatory);
        dialog.show();
    }

    private static void downloadAndInstall(final Activity activity, final UpdateInfo info) {
        final File directory = updateDirectory(activity);
        if (!directory.exists() && !directory.mkdirs()) {
            showError(activity, "无法创建更新下载目录");
            return;
        }
        final File partial = new File(directory, "ShijieTV-update.part");
        final File apk = new File(directory, "ShijieTV-update.apk");
        partial.delete();
        apk.delete();

        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle("正在下载 v" + info.versionName);
        progress.setMessage("请保持网络连接");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setIndeterminate(true);
        progress.setCancelable(false);
        progress.show();

        HttpClient.download(info.apkUrl, partial, new HttpClient.ProgressCallback() {
            public void onProgress(long downloadedBytes, long totalBytes) {
                if (activity.isFinishing() || !progress.isShowing()) return;
                if (totalBytes > 0) {
                    progress.setIndeterminate(false);
                    progress.setMax(100);
                    progress.setProgress((int) Math.min(100, downloadedBytes * 100L / totalBytes));
                    progress.setMessage(formatBytes(downloadedBytes) + " / " + formatBytes(totalBytes));
                } else {
                    progress.setMessage("已下载 " + formatBytes(downloadedBytes));
                }
            }
        }, new HttpClient.Callback<File>() {
            public void onSuccess(File value) {
                progress.setMessage("正在校验安装包…");
                VERIFY_EXECUTOR.execute(new Runnable() {
                    public void run() {
                        try {
                            verifyDownloadedFile(activity, info, partial);
                            moveFile(partial, apk);
                            verifyArchive(activity, info, apk);
                            MAIN.post(new Runnable() {
                                public void run() {
                                    dismiss(progress);
                                    preferences(activity).edit().putString(KEY_PENDING_APK, apk.getAbsolutePath()).apply();
                                    requestInstall(activity, apk, true);
                                }
                            });
                        } catch (final Exception error) {
                            partial.delete();
                            apk.delete();
                            MAIN.post(new Runnable() {
                                public void run() {
                                    dismiss(progress);
                                    showError(activity, "更新包校验失败：" + error.getMessage());
                                }
                            });
                        }
                    }
                });
            }

            public void onError(Exception error) {
                dismiss(progress);
                showError(activity, "更新下载失败：" + readableError(error));
            }
        });
    }

    private static void verifyDownloadedFile(Context context, UpdateInfo info, File file) throws Exception {
        if (!file.isFile() || file.length() == 0) throw new IllegalStateException("下载文件为空");
        if (info.size > 0 && file.length() != info.size) {
            throw new IllegalStateException("文件大小不匹配");
        }
        if (info.sha256.length() > 0) {
            if (info.sha256.length() != 64) throw new IllegalStateException("更新接口中的 SHA-256 无效");
            String actual = sha256(file);
            if (!actual.equalsIgnoreCase(info.sha256)) throw new IllegalStateException("SHA-256 不匹配");
        }
    }

    private static void verifyArchive(Context context, UpdateInfo info, File apk) throws Exception {
        PackageManager manager = context.getPackageManager();
        PackageInfo archive = manager.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (archive == null) throw new IllegalStateException("无法识别 APK");
        if (!context.getPackageName().equals(archive.packageName)) throw new IllegalStateException("APK 包名不匹配");
        if (archive.versionCode != info.versionCode) throw new IllegalStateException("APK 版本号与更新接口不一致");
        if (archive.versionCode <= BuildConfig.VERSION_CODE) throw new IllegalStateException("APK 不是更高版本");
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
        if (!sameSignatures(installed.signatures, archive.signatures)) throw new IllegalStateException("APK 签名与当前应用不一致");
    }

    private static boolean sameSignatures(Signature[] left, Signature[] right) throws Exception {
        if (left == null || right == null || left.length == 0 || left.length != right.length) return false;
        Set<String> leftDigests = new HashSet<String>();
        Set<String> rightDigests = new HashSet<String>();
        for (Signature signature : left) leftDigests.add(sha256(signature.toByteArray()));
        for (Signature signature : right) rightDigests.add(sha256(signature.toByteArray()));
        return leftDigests.equals(rightDigests);
    }

    private static void requestInstall(Activity activity, File apk, boolean allowPermissionScreen) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            if (!allowPermissionScreen) {
                Toast.makeText(activity, "未获得安装未知应用权限", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivityForResult(permission, REQUEST_INSTALL_PERMISSION);
            } catch (ActivityNotFoundException error) {
                try {
                    activity.startActivityForResult(new Intent(Settings.ACTION_SECURITY_SETTINGS), REQUEST_INSTALL_PERMISSION);
                } catch (ActivityNotFoundException second) {
                    showError(activity, "系统没有可用的未知来源设置页面");
                }
            }
            Toast.makeText(activity, "请允许此应用安装更新，返回后会继续", Toast.LENGTH_LONG).show();
            return;
        }
        launchInstaller(activity, apk);
    }

    private static void launchInstaller(Activity activity, File apk) {
        if (Build.VERSION.SDK_INT < 24) {
            launchLegacyInstaller(activity, apk);
            return;
        }
        try {
            Uri uri = new Uri.Builder().scheme("content")
                    .authority(activity.getPackageName() + ".updates")
                    .appendPath(apk.getName()).build();
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            install.setClipData(ClipData.newRawUri("update", uri));
            activity.startActivity(install);
        } catch (ActivityNotFoundException error) {
            showError(activity, "系统没有可用的 APK 安装器");
        } catch (SecurityException error) {
            showError(activity, "无法打开系统安装器：" + readableError(error));
        }
    }

    private static File updateDirectory(Context context) {
        if (Build.VERSION.SDK_INT < 24) {
            File externalCache = context.getExternalCacheDir();
            if (externalCache != null) return new File(externalCache, "updates");
        }
        return new File(context.getCacheDir(), "updates");
    }

    private static void launchLegacyInstaller(Activity activity, File apk) {
        try {
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (ActivityNotFoundException error) {
            showError(activity, "Unable to open APK installer: no installer available");
        } catch (SecurityException error) {
            showError(activity, "Unable to open APK installer: " + readableError(error));
        } catch (RuntimeException error) {
            showError(activity, "Unable to open APK installer: " + readableError(error));
        }
    }

    public static boolean handleActivityResult(Activity activity, int requestCode) {
        if (requestCode != REQUEST_INSTALL_PERMISSION) return false;
        String path = preferences(activity).getString(KEY_PENDING_APK, "");
        File apk = new File(path);
        if (!apk.isFile()) {
            Toast.makeText(activity, "待安装的更新文件已不存在，请重新检查更新", Toast.LENGTH_LONG).show();
            return true;
        }
        requestInstall(activity, apk, false);
        return true;
    }

    private static void reportCheckError(Activity activity, boolean userInitiated, CheckListener listener, Exception error) {
        String message = "检查更新失败：" + readableError(error);
        notifyStatus(listener, message, true, true);
        if (userInitiated) Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private static void notifyStatus(CheckListener listener, String message, boolean error, boolean finished) {
        if (listener != null) listener.onStatus(message, error, finished);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String readableError(Exception error) {
        String message = error == null ? "未知错误" : error.getMessage();
        return message == null || message.trim().length() == 0 ? error.getClass().getSimpleName() : message;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024f);
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }

    private static void dismiss(ProgressDialog dialog) {
        try { if (dialog.isShowing()) dialog.dismiss(); }
        catch (Exception ignored) { }
    }

    private static void showError(Activity activity, String message) {
        if (activity.isFinishing()) return;
        new AlertDialog.Builder(activity).setTitle("更新失败").setMessage(message).setPositiveButton("知道了", null).show();
    }

    private static void moveFile(File source, File destination) throws Exception {
        if (destination.exists() && !destination.delete()) throw new IllegalStateException("无法替换旧更新包");
        if (source.renameTo(destination)) return;
        FileInputStream input = new FileInputStream(source);
        FileOutputStream output = new FileOutputStream(destination);
        byte[] buffer = new byte[32768];
        int count;
        try {
            while ((count = input.read(buffer)) >= 0) output.write(buffer, 0, count);
            output.flush();
        } finally {
            try { input.close(); } catch (Exception ignored) { }
            try { output.close(); } catch (Exception ignored) { }
        }
        if (!source.delete()) source.deleteOnExit();
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        FileInputStream input = new FileInputStream(file);
        byte[] buffer = new byte[32768];
        int count;
        try {
            while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
        } finally {
            input.close();
        }
        return hex(digest.digest());
    }

    private static String sha256(byte[] value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return hex(digest.digest(value));
    }

    private static String hex(byte[] value) {
        StringBuilder builder = new StringBuilder(value.length * 2);
        for (byte item : value) builder.append(String.format(Locale.US, "%02x", item & 0xff));
        return builder.toString();
    }
}
