package com.shijie.tv.net;

import android.os.Build;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class Tls12SocketFactory extends SSLSocketFactory {
    private final SSLSocketFactory delegate;

    public Tls12SocketFactory(SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    private Socket enable(Socket socket) {
        if (socket instanceof SSLSocket && Build.VERSION.SDK_INT < 21) {
            SSLSocket ssl = (SSLSocket) socket;
            List<String> supported = Arrays.asList(ssl.getSupportedProtocols());
            List<String> enabled = new ArrayList<String>();
            for (String protocol : new String[]{"TLSv1.2", "TLSv1.1", "TLSv1"}) if (supported.contains(protocol)) enabled.add(protocol);
            if (!enabled.isEmpty()) ssl.setEnabledProtocols(enabled.toArray(new String[enabled.size()]));
        }
        return socket;
    }

    public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
    public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException { return enable(delegate.createSocket(s, host, port, autoClose)); }
    public Socket createSocket(String host, int port) throws IOException { return enable(delegate.createSocket(host, port)); }
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException { return enable(delegate.createSocket(host, port, localHost, localPort)); }
    public Socket createSocket(InetAddress host, int port) throws IOException { return enable(delegate.createSocket(host, port)); }
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException { return enable(delegate.createSocket(address, port, localAddress, localPort)); }
}
