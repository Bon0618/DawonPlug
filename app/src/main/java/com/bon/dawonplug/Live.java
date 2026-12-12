package com.bon.dawonplug;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * AIPM 제품 목록 화면과 같은 방식의 실시간 수신.
 * wss://dwws.dawonai.com:18444/mqreceiver/v1/devices/webSocket 에 접속해
 * "userInfo;" + 아이디 + (웹 인증 부분) + "deviceInfo;productList" 를 한 번 보내면,
 * 서버가 기기 값이 바뀔 때마다 JSON(device_id, value_watt, value_watth …)을 보내 준다.
 * 메시지 원문과 로그인 값은 로그에 남기지 않는다.
 */
final class Live {
    interface Listener {
        /** 우리 기기에 대한 값. 없는 항목은 null. */
        void onValues(String watt, String watth, JSONObject raw);
        void onState(boolean connected, String why);
    }

    private static final String URL = "wss://dwws.dawonai.com:18444/mqreceiver/v1/devices/webSocket";
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .pingInterval(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build();

    private WebSocket ws;
    private volatile boolean open;
    private int msgCount;

    boolean isOpen() { return open; }

    void connect(String userId, Api.WebSession sess, String devId, Listener l) {
        close();
        msgCount = 0;
        final String first = sess.wsMessage != null ? sess.wsMessage
                : "userInfo;" + userId + sess.wsSuffix + "deviceInfo;productList";
        Request.Builder rb = new Request.Builder().url(sess.wsUri != null ? sess.wsUri : URL);
        if (sess.origin != null) rb.header("Origin", sess.origin);
        String ck = sess.cookieHeader();
        if (sess.sendCookie && !ck.isEmpty()) rb.header("Cookie", ck);
        if (sess.webviewUa) {
            rb.header("User-Agent", "Mozilla/5.0 (Linux; Android 14; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36");
            rb.header("X-Requested-With", "com.dawon.aipm");
        } else rb.header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
        Request req = rb.build();
        L.d("웹소켓 접속 시도");
        ws = CLIENT.newWebSocket(req, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket w, Response r) {
                open = true;
                L.d("웹소켓 연결됨 (" + r.code() + ")");
                L.d("첫 메시지 보냄 (" + (sess.wsMessage != null ? "페이지 형식" : "조립 형식") + ", " + first.length() + "자)");
                w.send(first);
                l.onState(true, "연결됨");
            }

            @Override
            public void onMessage(WebSocket w, String text) {
                try {
                    JSONObject j = new JSONObject(text);
                    String did = j.optString("device_id", "");
                    if (msgCount < 3) {
                        // 처음 몇 개만 키 이름을 기록해 형식을 확인한다 (값은 기록하지 않음).
                        StringBuilder k = new StringBuilder();
                        org.json.JSONArray n = j.names();
                        for (int i = 0; n != null && i < n.length() && i < 30; i++) k.append(n.optString(i)).append(' ');
                        L.d("웹소켓 메시지 키: " + k.toString().trim() + (did.equals(devId) ? " (내 기기)" : ""));
                    }
                    msgCount++;
                    if (!did.equals(devId)) return;
                    String watt = j.has("value_watt") ? j.optString("value_watt") : null;
                    String watth = j.has("value_watth") ? j.optString("value_watth") : null;
                    l.onValues(watt, watth, j);
                } catch (Exception e) {
                    if (msgCount < 3) L.d("웹소켓 메시지 해석 실패 (" + text.length() + "자)");
                    msgCount++;
                }
            }

            @Override
            public void onClosing(WebSocket w, int code, String reason) {
                L.d("서버가 닫음 " + code + (reason == null || reason.isEmpty() ? "" : " 사유: " + reason) + ", 받은 메시지 " + msgCount + "개");
                w.close(1000, null);
            }

            @Override
            public void onClosed(WebSocket w, int code, String reason) {
                open = false;
                L.d("웹소켓 닫힘 " + code);
                l.onState(false, "닫힘 " + code);
            }

            @Override
            public void onFailure(WebSocket w, Throwable t, Response r) {
                open = false;
                L.d("웹소켓 실패 " + t.getClass().getSimpleName() + (r != null ? " (" + r.code() + ")" : ""));
                l.onState(false, "실패");
            }
        });
    }

    /**
     * 서버가 바로 닫을 때, 브라우저와 다를 수 있는 부분(Origin·쿠키·웹뷰 식별 문구)을 바꿔 가며 짧게 접속해 본다.
     * 작업 스레드에서 호출. 통과한 조합을 sess 에 기억한다. 메시지 원문은 기록하지 않는다.
     */
    static boolean probe(Api.WebSession sess) {
        String wvUa = "Mozilla/5.0 (Linux; Android 14; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36";
        Object[][] cases = {
                {"https://dawonai.com", false, false}, {"https://dawonai.com", true, true},
                {"https://dwapi.dawonai.com:18443", true, false}, {"https://dwapi.dawonai.com:18443", true, true},
                {"https://dwapi.dawonai.com:18443", false, true}, {null, false, true},
        };
        for (Object[] c : cases) {
            final String o = (String) c[0];
            final boolean cookie = (Boolean) c[1], wv = (Boolean) c[2];
            final int[] got = {0};
            final String[] end = {"응답 없음(유지됨)"};
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final long t0 = System.currentTimeMillis();
            Request.Builder rb = new Request.Builder().url(sess.wsUri != null ? sess.wsUri : URL)
                    .header("User-Agent", wv ? wvUa : "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            if (o != null) rb.header("Origin", o);
            if (wv) rb.header("X-Requested-With", "com.dawon.aipm");
            String ck = sess.cookieHeader();
            if (cookie && !ck.isEmpty()) rb.header("Cookie", ck);
            WebSocket w = CLIENT.newWebSocket(rb.build(), new WebSocketListener() {
                @Override public void onOpen(WebSocket ws, Response r) { ws.send(sess.wsMessage); }
                @Override public void onMessage(WebSocket ws, String t) { got[0]++; end[0] = "메시지 받음"; done.countDown(); }
                @Override public void onClosing(WebSocket ws, int code, String r) { end[0] = "닫힘 " + code + " (" + (System.currentTimeMillis() - t0) + "ms)"; done.countDown(); }
                @Override public void onFailure(WebSocket ws, Throwable t, Response r) { end[0] = "실패 " + t.getClass().getSimpleName() + (r != null ? " " + r.code() : ""); done.countDown(); }
            });
            try { done.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            w.close(1000, null);
            L.d("시험 Origin=" + (o == null ? "없음" : o.replace("https://", "")) + " 쿠키=" + (cookie ? "O" : "X") + " 웹뷰=" + (wv ? "O" : "X") + " → " + end[0]);
            if (!end[0].startsWith("닫힘") && !end[0].startsWith("실패")) {
                sess.origin = o;
                sess.sendCookie = cookie;
                sess.webviewUa = wv;
                L.d("통과 조합 사용");
                return true;
            }
        }
        return false;
    }

    void close() {
        if (ws != null) {
            ws.close(1000, null);
            ws = null;
        }
        open = false;
    }
}
