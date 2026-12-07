package com.shijie.tv.net;

import android.content.Context;

import okhttp3.Dns;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.IDN;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class DnsApiResolver {
    private static final int DNS_PORT = 53;
    private static final int DNS_TIMEOUT_MS = 2500;
    private static final long CACHE_TTL_MS = 60 * 1000L;
    private static final int MAX_CACHE_ENTRIES = 64;
    private static final Random RANDOM = new Random();
    private static final Map<String, CacheEntry> CACHE =
            new LinkedHashMap<String, CacheEntry>(16, 0.75f, true) {
                protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };
    private static final ExecutorService CALLBACK_EXECUTOR = Executors.newCachedThreadPool();

    public interface Callback {
        void onResolved(List<String> addresses);
        void onError(Exception error);
    }

    private static final class CacheEntry {
        final List<InetAddress> addresses;
        final long expiresAt;

        CacheEntry(List<InetAddress> addresses, long expiresAt) {
            this.addresses = addresses;
            this.expiresAt = expiresAt;
        }
    }

    private DnsApiResolver() {}

    /** DNS used by the request-level OkHttp client. */
    public static Dns requestDns(final Context context) {
        final Context appContext = context == null ? null : context.getApplicationContext();
        return new Dns() {
            public List<InetAddress> lookup(String hostname) throws java.net.UnknownHostException {
                if (hostname == null || hostname.trim().length() == 0) {
                    throw new java.net.UnknownHostException(hostname);
                }
                if (isIpLiteral(hostname)) return Collections.singletonList(parseLiteral(hostname));

                String primary = DnsApiSettings.getPrimary(appContext);
                String secondary = DnsApiSettings.getSecondary(appContext);
                if (appContext == null || (primary.length() == 0 && secondary.length() == 0)) {
                    return Dns.SYSTEM.lookup(hostname);
                }

                try {
                    List<InetAddress> cached = getCached(primary, secondary, hostname);
                    if (cached != null) return cached;
                    List<InetAddress> resolved = lookupConfigured(primary, secondary, hostname);
                    if (!resolved.isEmpty()) {
                        putCached(primary, secondary, hostname, resolved);
                        return resolved;
                    }
                } catch (Exception ignored) {
                    // A request-level override must not make a working system DNS unusable.
                }
                return Dns.SYSTEM.lookup(hostname);
            }
        };
    }

    private static List<InetAddress> lookupConfigured(String primary, String secondary,
                                                      String hostname) throws Exception {
        Exception lastError = null;
        String[] servers = new String[]{primary, secondary};
        for (String server : servers) {
            if (server.length() == 0) continue;
            try {
                List<InetAddress> resolved = lookupServer(server, hostname);
                if (!resolved.isEmpty()) return resolved;
            } catch (Exception error) {
                lastError = error;
            }
        }
        if (lastError != null) throw lastError;
        return Collections.emptyList();
    }

    private static List<InetAddress> lookupServer(String server, String hostname) throws Exception {
        InetAddress dnsServer = parseLiteral(server);
        ArrayList<InetAddress> result = new ArrayList<InetAddress>();
        Exception lastError = null;
        try { query(dnsServer, hostname, 1, result); }
        catch (Exception error) { lastError = error; }
        try { query(dnsServer, hostname, 28, result); }
        catch (Exception error) { if (lastError == null) lastError = error; }
        if (!result.isEmpty()) return Collections.unmodifiableList(result);
        if (lastError != null) throw lastError;
        return Collections.emptyList();
    }

    private static void query(InetAddress server, String hostname, int type,
                              List<InetAddress> result) throws Exception {
        int id;
        synchronized (RANDOM) { id = RANDOM.nextInt(0x10000); }
        byte[] request = buildQuery(id, hostname, type);
        byte[] response = queryUdp(server, request);
        if (response.length >= 4 && (readU16(response, 2) & 0x0200) != 0) {
            response = queryTcp(server, request);
        }
        parseResponse(response, id, type, result);
    }

    private static byte[] queryUdp(InetAddress server, byte[] request) throws Exception {
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setSoTimeout(DNS_TIMEOUT_MS);
            DatagramPacket outgoing = new DatagramPacket(request, request.length, server, DNS_PORT);
            socket.send(outgoing);
            byte[] buffer = new byte[4096];
            DatagramPacket incoming = new DatagramPacket(buffer, buffer.length);
            socket.receive(incoming);
            byte[] response = new byte[incoming.getLength()];
            System.arraycopy(incoming.getData(), incoming.getOffset(), response, 0, incoming.getLength());
            return response;
        } finally {
            socket.close();
        }
    }

    private static byte[] queryTcp(InetAddress server, byte[] request) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(server, DNS_PORT), DNS_TIMEOUT_MS);
            socket.setSoTimeout(DNS_TIMEOUT_MS);
            OutputStream output = socket.getOutputStream();
            output.write((request.length >> 8) & 0xff);
            output.write(request.length & 0xff);
            output.write(request);
            output.flush();
            InputStream input = socket.getInputStream();
            int high = input.read();
            int low = input.read();
            if (high < 0 || low < 0) throw new EOFException("DNS TCP response length missing");
            int length = (high << 8) | low;
            byte[] response = new byte[length];
            readFully(input, response);
            return response;
        } finally {
            socket.close();
        }
    }

    private static byte[] buildQuery(int id, String hostname, int type) throws Exception {
        String ascii = IDN.toASCII(hostname.trim().replaceAll("\\.$", ""));
        ByteArrayOutputStream output = new ByteArrayOutputStream(256);
        writeU16(output, id);
        writeU16(output, 0x0100); // recursion desired
        writeU16(output, 1);
        writeU16(output, 0);
        writeU16(output, 0);
        writeU16(output, 0);
        String[] labels = ascii.split("\\.");
        for (String label : labels) {
            byte[] bytes = label.getBytes("US-ASCII");
            if (bytes.length == 0 || bytes.length > 63) throw new IllegalArgumentException("Invalid DNS name");
            output.write(bytes.length);
            output.write(bytes);
        }
        output.write(0);
        writeU16(output, type);
        writeU16(output, 1); // IN
        return output.toByteArray();
    }

    private static void parseResponse(byte[] response, int expectedId, int requestedType,
                                      List<InetAddress> result) throws Exception {
        if (response == null || response.length < 12) throw new IOException("Invalid DNS response");
        if (readU16(response, 0) != expectedId) throw new IOException("DNS response ID mismatch");
        int flags = readU16(response, 2);
        if ((flags & 0x8000) == 0) throw new IOException("DNS response flag missing");
        int rcode = flags & 0x000f;
        if (rcode != 0) throw new java.net.UnknownHostException("DNS response code " + rcode);
        int questionCount = readU16(response, 4);
        int answerCount = readU16(response, 6);
        int offset = 12;
        for (int index = 0; index < questionCount; index++) {
            offset = skipName(response, offset);
            ensure(response, offset, 4);
            offset += 4;
        }
        for (int index = 0; index < answerCount; index++) {
            offset = skipName(response, offset);
            ensure(response, offset, 10);
            int type = readU16(response, offset);
            int dataLength = readU16(response, offset + 8);
            offset += 10;
            ensure(response, offset, dataLength);
            if (type == requestedType && ((type == 1 && dataLength == 4) || (type == 28 && dataLength == 16))) {
                byte[] address = new byte[dataLength];
                System.arraycopy(response, offset, address, 0, dataLength);
                InetAddress parsed = InetAddress.getByAddress(address);
                boolean duplicate = false;
                for (InetAddress existing : result) {
                    if (existing.getHostAddress().equalsIgnoreCase(parsed.getHostAddress())) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) result.add(parsed);
            }
            offset += dataLength;
        }
    }

    private static int skipName(byte[] data, int offset) throws Exception {
        ensure(data, offset, 1);
        int current = offset;
        int jumps = 0;
        while (true) {
            ensure(data, current, 1);
            int length = data[current] & 0xff;
            if ((length & 0xc0) == 0xc0) {
                ensure(data, current, 2);
                return current + 2;
            }
            if (length == 0) return current + 1;
            if ((length & 0xc0) != 0 || ++jumps > 128) throw new IOException("Invalid DNS name");
            current += length + 1;
            ensure(data, current, 1);
        }
    }

    private static int readU16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static void writeU16(ByteArrayOutputStream output, int value) {
        output.write((value >> 8) & 0xff);
        output.write(value & 0xff);
    }

    private static void readFully(InputStream input, byte[] data) throws Exception {
        int offset = 0;
        while (offset < data.length) {
            int count = input.read(data, offset, data.length - offset);
            if (count < 0) throw new EOFException("DNS response truncated");
            offset += count;
        }
    }

    private static void ensure(byte[] data, int offset, int length) throws Exception {
        if (offset < 0 || length < 0 || offset > data.length - length) throw new IOException("Invalid DNS packet");
    }

    private static List<InetAddress> getCached(String primary, String secondary, String hostname) {
        String key = cacheKey(primary, secondary, hostname);
        synchronized (CACHE) {
            CacheEntry entry = CACHE.get(key);
            if (entry == null) return null;
            if (entry.expiresAt <= System.currentTimeMillis()) {
                CACHE.remove(key);
                return null;
            }
            return entry.addresses;
        }
    }

    private static void putCached(String primary, String secondary, String hostname,
                                  List<InetAddress> addresses) {
        synchronized (CACHE) {
            CACHE.put(cacheKey(primary, secondary, hostname),
                    new CacheEntry(Collections.unmodifiableList(new ArrayList<InetAddress>(addresses)),
                            System.currentTimeMillis() + CACHE_TTL_MS));
        }
    }

    private static String cacheKey(String primary, String secondary, String hostname) {
        return primary + "|" + secondary + "|" + hostname.toLowerCase(Locale.US);
    }

    private static boolean isIpLiteral(String value) {
        String host = value.trim();
        if (host.indexOf(':') >= 0) return DnsApiSettings.isValid(host);
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        return DnsApiSettings.isValid(host);
    }

    private static InetAddress parseLiteral(String value) throws java.net.UnknownHostException {
        if (!isIpLiteral(value)) throw new java.net.UnknownHostException(value);
        return InetAddress.getByName(value);
    }

    public static void resolve(final Context context, final String sourceUrl, final Callback callback) {
        CALLBACK_EXECUTOR.execute(new Runnable() {
            public void run() {
                try {
                    String host = new URL(sourceUrl).getHost();
                    List<InetAddress> addresses = requestDns(context).lookup(host);
                    ArrayList<String> values = new ArrayList<String>();
                    for (InetAddress address : addresses) values.add(address.getHostAddress());
                    callback.onResolved(values);
                } catch (Exception error) {
                    callback.onError(error);
                }
            }
        });
    }
}
