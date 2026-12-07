package com.shijie.tv;

final class BootLaunchPolicy {
    static final String ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON";
    static final String ACTION_LETV_POWER_ON = "com.letv.android.str.TV_ACTION_ON";
    static final String ACTION_KUYUN_BOOT_COMPLETED = "com.kuyun.action.BOOT_COMPLETED";

    private static final long COLD_BOOT_DELAY_MS = 6000L;
    private static final long STANDBY_WAKE_DELAY_MS = 1500L;

    private BootLaunchPolicy() {}

    static boolean supports(String action) {
        return android.content.Intent.ACTION_BOOT_COMPLETED.equals(action)
                || ACTION_QUICKBOOT_POWERON.equals(action)
                || ACTION_LETV_POWER_ON.equals(action)
                || ACTION_KUYUN_BOOT_COMPLETED.equals(action);
    }

    static long delayMs(String action) {
        return ACTION_LETV_POWER_ON.equals(action)
                ? STANDBY_WAKE_DELAY_MS
                : COLD_BOOT_DELAY_MS;
    }
}
