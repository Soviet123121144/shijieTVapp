package com.shijie.tv.net;

import org.junit.Test;

import java.security.Provider;
import java.security.Security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LegacyTlsProviderTest {
    @Test
    public void installsProviderAtHighestPriority() {
        Provider provider = new Provider("ShijieTlsTest", 1.0, "test provider") {};
        try {
            assertTrue(LegacyTlsProvider.install(provider));
            assertEquals("ShijieTlsTest", Security.getProviders()[0].getName());
        } finally {
            Security.removeProvider("ShijieTlsTest");
        }
    }
}
