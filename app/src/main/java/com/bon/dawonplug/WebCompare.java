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
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 원본 비교: AIPM 앱처럼 웹뷰로 원본 제품 목록 화면을 그대로 실행하고,
 * 그 화면의 웹소켓이 무엇을 주고받는지 (길이·키 이름·닫힘 코드만) 로그에 남긴다.
 * 메시지 원문과 계정 값은 기록하지 않는다.
 */
final class WebCompare {
    private static final String PAGE = "https://dawonai.com/iot2/product/productList.opi";

    /** 원본 화면의 WebSocket 을 감싸서 기록하는 코드. 화면의 다른 스크립트보다 먼저 실행된다. */
    private static final String HOOK = "<script>(function(){"
            + "var O=window.WebSocket;var n=0;"
            + "function keys(t){try{var j=JSON.parse(t);return Object.keys(j).join(' ');}catch(e){return '(JSON 아님)';}}"
            + "window.WebSocket=function(u,p){n++;var id=n;var t0=Date.now();"
            + "DP.log('원본 웹소켓#'+id+' 생성 '+(u||'').replace(/\\?.*$/,''));"
            + "var w=p?new O(u,p):new O(u);"
            + "w.addEventListener('open',function(){DP.log('원본#'+id+' 연결됨 +'+(Date.now()-t0)+'ms');});"
            + "var s=w.send.bind(w);w.send=function(d){var x=String(d);"
            + "DP.log('원본#'+id+' 보냄 '+x.length+'자, ;'+(x.split(';').length-1)+'개, 앞 '+x.split(';')[0]+', 끝 '+x.split(';').slice(-2).join(';'));return s(d);};"
            + "var m=0;w.addEventListener('message',function(e){m++;if(m<=5)DP.log('원본#'+id+' 받음 '+String(e.data).length+'자 키: '+keys(e.data));"
            + "if(m==20)DP.log('원본#'+id+' 받음 20개 이상');try{var j=JSON.parse(e.data);if(j.value_watt!==undefined)DP.val(j.device_id||'',String(j.value_watt),String(j.value_watth));}catch(x){}});"
            + "w.addEventListener('close',function(e){DP.log('원본#'+id+' 닫힘 '+e.code+' +'+(Date.now()-t0)+'ms, 받은 '+m+'개');});"
            + "w.addEventListener('error',function(){DP.log('원본#'+id+' 오류');});"
            + "return w;};window.WebSocket.prototype=O.prototype;"
            + "window.WebSocket.CONNECTING=0;window.WebSocket.OPEN=1;window.WebSocket.CLOSING=2;window.WebSocket.CLOSED=3;"
            + "})();</script>";

    interface Done { void finished(String summary); }

    private final Activity act;
    private final String myDev, term;
    private final String[] login; // id, auth, email, name, site (웹뷰 안에서만 사용, 기록하지 않음)
    private WebView web;
    private int vals;
    private boolean loginSent;
    private String ua;

    WebCompare(Activity a, String dev, String term, String[] login) { act = a; myDev = dev; this.term = term; this.login = login; }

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
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (!u.startsWith(PAGE)) return null;
                // 원본 제품 목록 화면만 직접 받아, 맨 앞에 기록용 코드를 끼워 넣는다 (나머지는 그대로).
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                    String ck = CookieManager.getInstance().getCookie("https://dawonai.com");
                    if (ck != null) c.setRequestProperty("Cookie", ck);
                    c.setRequestProperty("User-Agent", ua);
                    c.setInstanceFollowRedirects(false);
                    if (c.getResponseCode() != 200) { L.d("원본 화면 응답 " + c.getResponseCode() + " (그대로 진행)"); return null; }
                    java.io.InputStream is = c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = is.read(b)) > 0) bo.write(b, 0, n);
                    String html = bo.toString("UTF-8");
                    int at = html.indexOf("<head>");
                    html = at >= 0 ? html.substring(0, at + 6) + HOOK + html.substring(at + 6) : HOOK + html;
                    L.d("원본 화면 받음 (" + c.getResponseCode() + "), 기록 코드 삽입");
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
                } catch (Exception e) {
                    L.d("원본 화면 받기 실패 " + e.getClass().getSimpleName());
                    return null;
                }
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                L.d("원본 화면 로드 완료: " + url.replace("https://dawonai.com", "").replaceAll("\\?.*$", ""));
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
