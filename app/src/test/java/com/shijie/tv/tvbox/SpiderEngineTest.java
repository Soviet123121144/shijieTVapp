package com.shijie.tv.tvbox;

import org.junit.Test;

import java.lang.reflect.InvocationTargetException;

import static org.junit.Assert.assertTrue;

public class SpiderEngineTest {
    @Test
    public void reportsDalvikVerifierFailuresAsSourceCompatibilityErrors() {
        Exception error = SpiderEngine.asException(
                "Spider 内容请求失败",
                new InvocationTargetException(new VerifyError("rejected class")));

        assertTrue(SpiderEngine.isLegacyCompatibilityError(error));
        assertTrue(error.getMessage().contains("Android 5.0+ ART 字节码"));
        assertTrue(error.getMessage().contains("API 16"));
    }
}
