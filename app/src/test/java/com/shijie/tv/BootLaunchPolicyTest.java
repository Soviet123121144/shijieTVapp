package com.shijie.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

public class BootLaunchPolicyTest {
    @Test
    public void acceptsLeTvColdBootAndStandbyWakeActions() {
        assertTrue(BootLaunchPolicy.supports(Intent.ACTION_BOOT_COMPLETED));
        assertTrue(BootLaunchPolicy.supports(BootLaunchPolicy.ACTION_QUICKBOOT_POWERON));
        assertTrue(BootLaunchPolicy.supports(BootLaunchPolicy.ACTION_LETV_POWER_ON));
        assertTrue(BootLaunchPolicy.supports(BootLaunchPolicy.ACTION_KUYUN_BOOT_COMPLETED));
        assertFalse(BootLaunchPolicy.supports(Intent.ACTION_SCREEN_OFF));
    }

    @Test
    public void waitsForTheLauncherOnColdBootButRespondsQuicklyToStandbyWake() {
        assertEquals(6000L, BootLaunchPolicy.delayMs(Intent.ACTION_BOOT_COMPLETED));
        assertEquals(6000L, BootLaunchPolicy.delayMs(BootLaunchPolicy.ACTION_KUYUN_BOOT_COMPLETED));
        assertEquals(1500L, BootLaunchPolicy.delayMs(BootLaunchPolicy.ACTION_LETV_POWER_ON));
    }
}
