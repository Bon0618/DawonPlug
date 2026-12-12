package com.bon.dawonplug;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * AIPM 제품 목록 화면과 같은 방식의 실시간 수신 (외부 라이브러리 없는 최소 웹소켓, RFC 6455).
 * wss://dwws.dawonai.com:18444/mqreceiver/v1/devices/webSocket 에 접속해 화면과 같은 첫 메시지를 한 번 보내면,
 * 서버가 기기 값이 바뀔 때마다 JSON(device_id, value_power, value_watt, value_watth, value_product_temp, conn_status)을 보낸다.
 * 스레드 하나로 읽고, 30초 동안 아무것도 오지 않으면 핑을 보내 연결을 확인한다. 메시지 원문과 로그인 값은 기록하지 않는다.
 */
final class Live {
    interface Listener {
        /** 우리 기기에 대한 값. */
        void onValues(JSONObject j);
        /** 연결 상태. 우리가 직접 닫을 때는 부르지 않는다. */
        void onState(boolean connected, String why);
    }

    private static final String URL = "wss://dwws.dawonai.com:18444/mqreceiver/v1/devices/webSocket";
    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36";
    private static final int MAX_FRAME = 1 << 20;
    private static final SecureRandom RNG = new SecureRandom();

    private volatile SSLSocket sock;
    private volatile OutputStream out;
    private volatile boolean open, connecting;
    /** 연결 세대. close() 마다 올라가서, 이전 연결의 스레드는 공유 상태를 건드리지 않고 조용히 끝난다. */
    private volatile int gen;
    private int msgCount;

    boolean isOpen() { return open; }

    /** 연결됐거나 연결 중이면 true (중복 접속 방지). */
    boolean isBusy() { return open || connecting; }

    void connect(String userId, Api.WebSession sess, String devId, Listener l) {
        close();
        final int my = gen;
        connecting = true;
        msgCount = 0;
        final String first = sess.wsMessage != null ? sess.wsMessage
                : "userInfo;" + userId + sess.wsSuffix + "deviceInfo;productList";
        final String url = sess.wsUri != null ? sess.wsUri : URL;
        final String origin = sess.origin, cookie = sess.cookieHeader();
        L.d("웹소켓 접속 시도");
        Thread t = new Thread(() -> run(my, url, origin, cookie, first, devId, l), "live");
        t.setDaemon(true);
        t.start();
    }

    private boolean mine(int my) { return gen == my; }

    private void run(int my, String url, String origin, String cookie, String first, String devId, Listener l) {
        SSLSocket s = null;
        boolean notified = false;
        try {
            URI u = new URI(url);
            String host = u.getHost();
            int port = u.getPort() > 0 ? u.getPort() : 443;
            String path = (u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath())
                    + (u.getRawQuery() != null ? "?" + u.getRawQuery() : "");
            s = (SSLSocket) SSLSocketFactory.getDefault().createSocket(host, port);
            if (!mine(my)) return;
            sock = s;
            s.setSoTimeout(15000);
            s.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.getSession()))
                throw new java.io.IOException("hostname");
            OutputStream o = s.getOutputStream();
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 8192));

            byte[] nonce = new byte[16];
            RNG.nextBytes(nonce);
            String key = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP);
            StringBuilder req = new StringBuilder(256)
                    .append("GET ").append(path).append(" HTTP/1.1\r\n")
                    .append("Host: ").append(host).append(port == 443 ? "" : ":" + port).append("\r\n")
                    .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    .append("Sec-WebSocket-Version: 13\r\n")
                    .append("User-Agent: ").append(UA).append("\r\n");
            if (origin != null) req.append("Origin: ").append(origin).append("\r\n");
            if (cookie != null && !cookie.isEmpty()) req.append("Cookie: ").append(cookie).append("\r\n");
            req.append("\r\n");
            o.write(req.toString().getBytes(StandardCharsets.UTF_8));
            o.flush();

            String status = readLine(in);
            String accept = null, line;
            while (!(line = readLine(in)).isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Sec-WebSocket-Accept")) accept = line.substring(c + 1).trim();
            }
            String code = status.length() >= 12 ? status.substring(9, 12) : status;
            byte[] sha = MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            if (!"101".equals(code) || !android.util.Base64.encodeToString(sha, android.util.Base64.NO_WRAP).equals(accept))
                throw new java.io.IOException("handshake " + code);

            if (!mine(my)) return;
            out = o;
            open = true;
            connecting = false;
            L.d("웹소켓 연결됨 (101)");
            send(o, 0x1, first.getBytes(StandardCharsets.UTF_8));
            L.d("첫 메시지 보냄 (" + first.length() + "자)");
            l.onState(true, "연결됨");
            notified = true;

            s.setSoTimeout(30000);
            ByteArrayOutputStream msg = new ByteArrayOutputStream(512);
            int idle = 0;
            while (mine(my)) {
                int b0;
                try {
                    b0 = in.read();
                } catch (SocketTimeoutException te) {
                    if (++idle > 2) throw new java.io.IOException("응답 없음");
                    send(o, 0x9, new byte[0]);
                    continue;
                }
                if (b0 < 0) throw new EOFException();
                idle = 0;
                int b1 = in.readUnsignedByte();
                boolean fin = (b0 & 0x80) != 0;
                int op = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) len = in.readUnsignedShort();
                else if (len == 127) len = in.readLong();
                if (len < 0 || len > MAX_FRAME) throw new java.io.IOException("frame");
                byte[] mask = null;
                if ((b1 & 0x80) != 0) { mask = new byte[4]; in.readFully(mask); }
                byte[] p = new byte[(int) len];
                in.readFully(p);
                if (mask != null) for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];

                if (op == 0x8) {
                    int cc = p.length >= 2 ? ((p[0] & 0xFF) << 8) | (p[1] & 0xFF) : 1005;
                    L.d("서버가 닫음 " + cc + ", 받은 메시지 " + msgCount + "개");
                    try { send(o, 0x8, p.length >= 2 ? new byte[]{p[0], p[1]} : new byte[0]); } catch (Exception ignored) { }
                    break;
                } else if (op == 0x9) {
                    send(o, 0xA, p);
                } else if (op == 0x1 || op == 0x0) {
                    if (msg.size() + p.length > MAX_FRAME) throw new java.io.IOException("message");
                    msg.write(p, 0, p.length);
                    if (fin) {
                        handle(msg.toString("UTF-8"), devId, l);
                        msg.reset();
                    }
                }
            }
        } catch (Exception e) {
            if (mine(my)) L.d("웹소켓 " + (open ? "끊김 " : "실패 ") + e.getClass().getSimpleName()
                    + (e.getMessage() != null && e.getMessage().length() < 30 ? " " + e.getMessage() : ""));
        } finally {
            try { if (s != null) s.close(); } catch (Exception ignored) { }
            if (mine(my)) {
                open = false;
                connecting = false;
                out = null;
                sock = null;
                l.onState(false, notified ? "끊김" : "실패");
            }
        }
    }

    private void handle(String text, String devId, Listener l) {
        try {
            JSONObject j = new JSONObject(text);
            String did = j.optString("device_id", "");
            msgCount++;
            if (did.equals(devId)) l.onValues(j);
        } catch (Exception e) {
            if (msgCount < 3) L.d("웹소켓 메시지 해석 실패 (" + text.length() + "자)");
            msgCount++;
        }
    }

    /** 클라이언트 프레임은 규약상 반드시 마스크한다. */
    private static void send(OutputStream o, int op, byte[] p) throws java.io.IOException {
        if (o == null) throw new java.io.IOException("closed");
        ByteArrayOutputStream f = new ByteArrayOutputStream(p.length + 14);
        f.write(0x80 | op);
        if (p.length < 126) f.write(0x80 | p.length);
        else if (p.length < 65536) { f.write(0x80 | 126); f.write(p.length >> 8); f.write(p.length); }
        else { f.write(0x80 | 127); for (int i = 7; i >= 0; i--) f.write((int) ((long) p.length >> (8 * i))); }
        byte[] m = new byte[4];
        RNG.nextBytes(m);
        f.write(m, 0, 4);
        for (int i = 0; i < p.length; i++) f.write(p[i] ^ m[i & 3]);
        synchronized (o) {
            o.write(f.toByteArray());
            o.flush();
        }
    }

    private static String readLine(InputStream in) throws java.io.IOException {
        StringBuilder b = new StringBuilder(64);
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.append((char) c);
            if (b.length() > 4096) throw new java.io.IOException("header");
        }
        if (c < 0 && b.length() == 0) throw new EOFException();
        return b.toString();
    }

    /** 우리가 닫는다 (리스너에 알리지 않음). 네트워크 작업이라 별도 스레드에서 처리한다. */
    void close() {
        gen++;
        final SSLSocket s = sock;
        final OutputStream o = out;
        boolean was = open || connecting;
        open = false;
        connecting = false;
        sock = null;
        out = null;
        if (s == null) return;
        new Thread(() -> {
            try { send(o, 0x8, new byte[]{0x03, (byte) 0xE8}); } catch (Exception ignored) { }
            try { s.close(); } catch (Exception ignored) { }
        }, "live-close").start();
        if (was) L.d("웹소켓 닫음");
    }
}
