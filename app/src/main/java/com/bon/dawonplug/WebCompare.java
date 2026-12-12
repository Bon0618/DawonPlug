package com.bon.dawonplug;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;


/**
 * 원본 비교: AIPM 앱처럼 웹뷰로 원본 제품 목록 화면을 그대로 실행하고,
 * 그 화면의 웹소켓이 무엇을 주고받는지 (길이·키 이름·닫힘 코드만) 로그에 남긴다.
 * 메시지 원문과 계정 값은 기록하지 않는다.
 */
final class WebCompare {
    interface Done { void finished(String summary); }

    private final Activity act;
    private final String myDev, term;
    private final String[] login; // id, auth, email, name, site (웹뷰 안에서만 사용, 기록하지 않음)
    private WebView web;
    private int vals;
    private boolean loginSent;
    private String ua;

    private Api.WebSession ours;
    private boolean crossDone;

    WebCompare(Activity a, String dev, String term, String[] login) { act = a; myDev = dev; this.term = term; this.login = login; }

    /** 교차 시험에 쓸 우리 앱의 웹 세션 (없으면 교차 시험 일부를 건너뛴다). */
    WebCompare withOurs(Api.WebSession s) { ours = s; return this; }

    /** 앱 기능에서 쓰는 AIPM 브리지 흉내 (화면이 멈추지 않도록 기본값만 돌려준다). */
    @SuppressWarnings("unused")
    final class Bridge {
        @JavascriptInterface public String get_locale() { return "ko"; }
        @JavascriptInterface public String get_server_env() { return "PROD"; }
        @JavascriptInterface public String get_app_version() { return "1.2.3491"; }
        @JavascriptInterface public String getAppVersion() { return "1.2.3491"; }
        @JavascriptInterface public String get_terminal_id() { return term == null ? "" : term; }
        @JavascriptInterface public String get_terminal_name() { return android.os.Build.MODEL; }
        @JavascriptInterface public String get_fcm_token() { return ""; }
        @JavascriptInterface public String getWidgetDevice() { return ""; }
        @JavascriptInterface public void setWidgetDevice(String s) { }
        @JavascriptInterface public void runProcess() { }
        @JavascriptInterface public void showToast(String s) { L.d("원본 화면 알림: " + s); }
        @JavascriptInterface public void logout() { L.d("원본 화면이 로그아웃을 요청함"); }
        @JavascriptInterface public void goStore() { }
        @JavascriptInterface public void openAppLogin() { }
        @JavascriptInterface public void set_server_env(String s) { }
        @JavascriptInterface public void apply_server_env() { }
    }

    @SuppressWarnings("unused")
    final class Probe {
        @JavascriptInterface public void log(String s) { L.d(s); }
        @JavascriptInterface public void val(String dev, String w, String wh) {
            vals++;
            if (vals <= 3) L.d("원본이 받은 값: " + (dev.equals(myDev) ? "내 기기" : "다른 기기") + " W=" + w + " kWh=" + wh);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    void run(ViewGroup host, int seconds, Done done) {
        // AIPM 을 처음 켤 때처럼 빈 상태에서 시작한다 (남은 쿠키 삭제).
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        web = new WebView(act);
        WebSettings st = web.getSettings();
        ua = st.getUserAgentString();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        web.addJavascriptInterface(new Probe(), "DP");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                    L.d("원본 화면 오류: " + m.message() + " (" + m.sourceId().replace("https://dawonai.com", "").replaceAll("\\?.*$", "") + " " + m.lineNumber() + "줄)");
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                L.d("원본 화면 로드 완료: " + url.replace("https://dawonai.com", "").replaceAll("\\?.*$", ""));
                if (url.contains("/product/productList.opi")) attachWatch(v, 0);
                // AIPM 과 같은 방식: 로그인 화면이 열리면 저장된 로그인 값을 setUserInfo 로 넘긴다.
                // AIPM(WebIoTActivity.onPageFinished)과 같은 조건: 주소에 "/login/login.opi?lang" 이 있을 때만.
                if (url.contains("/login/login.opi?lang") && !loginSent) {
                    loginSent = true;
                    String js = "setUserInfo(" + org.json.JSONObject.quote(login[0]) + "," + org.json.JSONObject.quote(login[1]) + ","
                            + org.json.JSONObject.quote(login[2]) + "," + org.json.JSONObject.quote(login[3]) + "," + org.json.JSONObject.quote(login[4]) + ");";
                    v.evaluateJavascript(js, null);
                    L.d("원본 로그인 화면에 로그인 값 전달 (AIPM 방식)");
                }
            }
        });
        host.addView(web, new ViewGroup.LayoutParams(1, 1));
        L.d("원본 비교 시작 (" + seconds + "초)");
        // AIPM 시작과 같은 주소: /iot2 → 시작 화면 → 로그인 화면 → (setUserInfo) → 제품 목록
        web.loadUrl("https://dawonai.com/iot2");
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            stop(host);
            done.finished("원본이 받은 값 " + vals + "개");
        }, seconds * 1000L);
    }

    /** 원본 화면이 열린 뒤, 그 화면의 웹소켓과 메시지 처리 함수에 감시를 붙인다 (원본 코드는 건드리지 않음). */
    private static final String WATCH = "(function(){"
            + "if(window.__dp){return 'already';}"
            + "var w=window.websocket;"
            + "if(!w){return 'none';}"
            + "window.__dp=1;"
            + "DP.log('원본 웹소켓 발견: 상태 '+['연결 중','열림','닫는 중','닫힘'][w.readyState]+', 주소 '+String(w.url).replace(/\\?.*$/,''));"
            + "var cnt=0;"
            + "function keys(t){try{return Object.keys(JSON.parse(t)).join(' ');}catch(e){return '(JSON 아님)';}}"
            + "if(typeof window.onMessage==='function'){var om=window.onMessage;window.onMessage=function(e){cnt++;"
            + "if(cnt<=5)DP.log('원본 받음 '+String(e.data).length+'자 키: '+keys(e.data));"
            + "try{var j=JSON.parse(e.data);if(j.value_watt!==undefined)DP.val(j.device_id||'',String(j.value_watt),String(j.value_watth));}catch(x){}"
            + "return om.apply(this,arguments);};}"
            + "w.addEventListener('close',function(e){DP.log('원본 웹소켓 닫힘 '+e.code+', 받은 '+cnt+'개');});"
            + "var O=window.WebSocket;window.WebSocket=function(u,p){DP.log('원본이 웹소켓을 새로 만듦');var x=p?new O(u,p):new O(u);"
            + "x.addEventListener('close',function(e){DP.log('원본 새 웹소켓 닫힘 '+e.code);});return x;};window.WebSocket.prototype=O.prototype;"
            + "setInterval(function(){var s=window.websocket?window.websocket.readyState:-1;if(s!==window.__dps){window.__dps=s;DP.log('원본 웹소켓 상태 변화: '+s+', 받은 '+cnt+'개');}},1000);"
            + "return 'ok';})()";

    private void attachWatch(WebView v, int tries) {
        if (web == null) return;
        v.evaluateJavascript(WATCH, r -> {
            if (r != null && (r.contains("ok") || r.contains("already")) && !crossDone) {
                crossDone = true;
                new Handler(Looper.getMainLooper()).postDelayed(() -> cross(v), 3000);
            }
            if (r != null && r.contains("none") && tries < 10) {
                if (tries == 0) L.d("원본 웹소켓 아직 없음, 기다림");
                new Handler(Looper.getMainLooper()).postDelayed(() -> attachWatch(v, tries + 1), 1000);
            } else if (r != null && r.contains("none")) L.d("원본 화면에 웹소켓이 만들어지지 않음");
        });
    }

    /** 원본 메시지와 우리 메시지를 맞바꿔 접속해 본다. 메시지 내용은 기록하지 않고 결과만 남긴다. */
    private void cross(WebView v) {
        if (web == null) return;
        v.evaluateJavascript("(function(){return [window.message||'', navigator.userAgent, document.cookie.split(';').length].join('\\u0001');})()", r -> {
            String[] p;
            try { p = new org.json.JSONTokener(r).nextValue().toString().split("\u0001"); } catch (Exception e) { L.d("원본 메시지 읽기 실패"); return; }
            final String orig = p.length > 0 ? p[0] : "";
            if (orig.isEmpty()) { L.d("원본 메시지를 읽지 못함"); return; }
            for (String part : orig.split(";")) L.addSecret(part);
            String[] o = orig.split(";", -1);
            StringBuilder cmp = new StringBuilder("원본 메시지 " + orig.length() + "자, 칸 " + o.length + "개 (각 길이: ");
            for (String x : o) cmp.append(x.length()).append(' ');
            cmp.append(")");
            L.d(cmp.toString());
            if (ours != null && ours.wsMessage != null) {
                String[] m = ours.wsMessage.split(";", -1);
                StringBuilder c2 = new StringBuilder("우리 메시지 " + ours.wsMessage.length() + "자, 칸 " + m.length + "개 (각 길이: ");
                for (String x : m) c2.append(x.length()).append(' ');
                c2.append("), 칸별 같음: ");
                for (int i = 0; i < Math.max(o.length, m.length); i++)
                    c2.append(i < o.length && i < m.length && o[i].equals(m[i]) ? "O" : "X");
                L.d(c2.toString());
            }
            L.d("원본 웹뷰 UA가 우리와 " + (p.length > 1 && p[1].contains("; wv)") ? "다름(웹뷰 표시 있음)" : "확인 불가"));
            // 시험 A: 원본 메시지를 우리 앱 웹소켓으로
            new Thread(() -> {
                String res = Live.quickTest(ours, orig);
                L.d("시험 A (원본 메시지 → 우리 웹소켓): " + res);
            }).start();
            // 시험 B: 우리 메시지를 원본 화면 안의 웹소켓으로
            if (ours != null && ours.wsMessage != null) {
                String js = "(function(){var t0=Date.now();var n=0;var w=new (Object.getPrototypeOf(window.websocket).constructor)('wss://dwws.dawonai.com:18444/mqreceiver/v1/devices/webSocket');"
                        + "w.onopen=function(){w.send(" + org.json.JSONObject.quote(ours.wsMessage) + ");};"
                        + "w.onmessage=function(){n++;if(n==1){DP.log('시험 B (우리 메시지 → 원본 웹소켓): 메시지 받음');w.close();}};"
                        + "w.onclose=function(e){if(n==0)DP.log('시험 B (우리 메시지 → 원본 웹소켓): 닫힘 '+e.code+' ('+(Date.now()-t0)+'ms)');};})()";
                v.evaluateJavascript(js, null);
            } else L.d("시험 B 건너뜀 (우리 세션 없음)");
        });
    }

    void stop(ViewGroup host) {
        if (web == null) return;
        web.stopLoading();
        web.evaluateJavascript("try{for(var k in window){}}catch(e){}", null);
        host.removeView(web);
        web.destroy();
        web = null;
        L.d("원본 비교 끝 (원본이 받은 값 " + vals + "개)");
    }
}
