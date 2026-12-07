package com.shijie.tv.net;

import org.junit.Test;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.X509TrustManager;

import static org.junit.Assert.assertSame;

public class CompositeTrustManagerTest {
    @Test
    public void preservesSupplementalFailureWhenItsCauseIsAlreadySet() {
        final CertificateException systemError = new CertificateException("system");
        final CertificateException supplementalError = new CertificateException(
                "supplemental", new IllegalStateException("existing cause"));
        CompositeTrustManager manager = new CompositeTrustManager(
                failing(systemError), failing(supplementalError));

        try {
            manager.checkServerTrusted(new X509Certificate[0], "RSA");
        } catch (CertificateException error) {
            assertSame(supplementalError, error);
            return;
        }
        throw new AssertionError("Expected CertificateException");
    }

    private static X509TrustManager failing(final CertificateException error) {
        return new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw error;
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw error;
            }

            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
    }
}
