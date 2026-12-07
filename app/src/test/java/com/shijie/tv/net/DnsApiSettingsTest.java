package com.shijie.tv.net;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DnsApiSettingsTest {
    @Test public void acceptsIpv4AndIpv6Literals() {
        assertTrue(DnsApiSettings.isValid("8.8.8.8"));
        assertTrue(DnsApiSettings.isValid("114.114.114.114"));
        assertTrue(DnsApiSettings.isValid("2001:4860:4860::8888"));
        assertTrue(DnsApiSettings.isValid(""));
    }

    @Test public void rejectsHostnamesUrlsAndInvalidIpv4() {
        assertFalse(DnsApiSettings.isValid("dns.google"));
        assertFalse(DnsApiSettings.isValid("https://dns.google/resolve"));
        assertFalse(DnsApiSettings.isValid("256.1.1.1"));
        assertFalse(DnsApiSettings.isValid("8.8.8"));
    }
}
