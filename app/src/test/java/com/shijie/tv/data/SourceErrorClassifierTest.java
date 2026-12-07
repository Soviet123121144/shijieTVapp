package com.shijie.tv.data;

import org.junit.Test;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateExpiredException;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLProtocolException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SourceErrorClassifierTest {
    @Test public void distinguishesCertificateFailuresFromProtocolFailures() throws Exception {
        SSLHandshakeException expired = new SSLHandshakeException("handshake failed");
        expired.initCause(new CertificateExpiredException("certificate expired"));

        assertEquals("证书已过期", SourceErrorClassifier.network(expired).state);
        assertEquals("TLS\u4e0d\u517c\u5bb9", SourceErrorClassifier.network(
                new SSLProtocolException("handshake_failure")).state);
    }

    @Test public void reportsCertificateHostnameMismatchSeparately() {
        assertEquals("证书域名不匹配", SourceErrorClassifier.network(
                new SSLHandshakeException("No subject alternative DNS name matching host found")).state);
    }

    @Test public void classifiesNxogIframeAsWebVerification() {
        SourceErrorClassifier.Result result = SourceErrorClassifier.http(404,
                "<iframe src=\"https://example.com/index1\"></iframe>");
        assertEquals("需网页验证", result.state);
        assertTrue(result.message.contains("TVBox 配置"));
    }

    @Test public void classifiesHtmlAndNetworkFailures() {
        assertEquals("不是配置内容", SourceErrorClassifier.http(200, "<html>landing page</html>").state);
        assertEquals("不是配置内容", SourceErrorClassifier.http(200, "<!-- gateway page --><head></head>").state);
        assertEquals("地址已失效", SourceErrorClassifier.http(404, "not found").state);
        assertEquals("域名失效", SourceErrorClassifier.network(new UnknownHostException()).state);
        assertEquals("连接超时", SourceErrorClassifier.network(new SocketTimeoutException()).state);
    }
}
