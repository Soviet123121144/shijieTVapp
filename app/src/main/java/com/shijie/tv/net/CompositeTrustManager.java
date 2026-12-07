package com.shijie.tv.net;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.X509TrustManager;

final class CompositeTrustManager implements X509TrustManager {
    private final X509TrustManager system;
    private final X509TrustManager supplemental;

    CompositeTrustManager(X509TrustManager system, X509TrustManager supplemental) {
        this.system = system;
        this.supplemental = supplemental;
    }

    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        system.checkClientTrusted(chain, authType);
    }

    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        try {
            system.checkServerTrusted(chain, authType);
        } catch (CertificateException systemError) {
            try {
                supplemental.checkServerTrusted(chain, authType);
            } catch (CertificateException supplementalError) {
                if (supplementalError.getCause() == null) {
                    try { supplementalError.initCause(systemError); }
                    catch (IllegalStateException ignored) { }
                }
                throw supplementalError;
            }
        }
    }

    public X509Certificate[] getAcceptedIssuers() {
        X509Certificate[] first = system.getAcceptedIssuers();
        X509Certificate[] second = supplemental.getAcceptedIssuers();
        X509Certificate[] combined = new X509Certificate[first.length + second.length];
        System.arraycopy(first, 0, combined, 0, first.length);
        System.arraycopy(second, 0, combined, first.length, second.length);
        return combined;
    }
}
