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

import org.json.JSONObject;

/**
 * (임시 분석용) 원본 상세 화면을 숨은 웹뷰로 실행해, 그래프(시간·일·월·년, 요금)가
 * 어떤 서버 주소에 어떤 항목으로 요청하고 어떤 형식으로 받는지 기록한다.
 * 로그에는 주소·항목 이름·숫자/날짜 값·글자 수만 남기고, 다른 글자 값은 남기지 않는다.
 */
final class OrigProbe {
    interface Done { void finished(); }

    private final Activity act;
    private final String myDev, term;
    private final String[] login; // id, auth, email, name, site (웹뷰 안에서만 사용, 기록하지 않음)
    private final Handler h = new Handler(Looper.getMainLooper());
    private WebView web;
    private boolean loginSent, detailOpened, hooked;

    OrigProbe(Activity a, String dev, String term, String[] login) { act = a; myDev = dev; this.term = term; this.login = login; }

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
    }

    /** 요청·응답을 기록하는 코드. 글자 값은 숫자·날짜 모양일 때만 보여 준다. */
    private static final String HOOK = "(function(){if(window.__dpx)return 'already';window.__dpx=1;"
            + "function sv(v){if(v===null||v===undefined)return String(v);var t=typeof v;"
            + "if(t==='number'||t==='boolean')return String(v);"
            + "if(t==='string'){return /^[0-9.\\-: ,T/]{1,25}$/.test(v)?'\"'+v+'\"':'s'+v.length;}return t;}"
            + "function sh(o,d){if(d>4)return '…';if(Array.isArray(o)){return '['+o.length+']'+(o.length?sh(o[0],d+1):'');}"
            + "if(o&&typeof o==='object'){var k=Object.keys(o).slice(0,30);return '{'+k.map(function(x){return x+':'+(['unit','target','type','resource_uri'].indexOf(x)>=0&&typeof o[x]==='string'?JSON.stringify(o[x]):sh(o[x],d+1));}).join(' ')+'}';}return sv(o);}"
            + "var EN=['target','type','showdiv','unit','resource_uri','period','mode','kind','div','gubun'];"
            + "function body(b){if(!b)return '';var s=String(b);try{return 'JSON '+sh(JSON.parse(s),0);}catch(e){}"
            + "return s.split('&').map(function(p){var kv=p.split('=');var v=decodeURIComponent((kv[1]||'').replace(/\\+/g,' '));return kv[0]+'='+(EN.indexOf(kv[0])>=0?JSON.stringify(v):sv(v));}).join(' ');}"
            + "function path(u){try{var x=new URL(u,location.href);var q=[];x.searchParams.forEach(function(v,k){q.push(k+'='+(k==='auth'?'(가림)':sv(v)));});return x.pathname+(q.length?' ?'+q.join(' '):'');}catch(e){return String(u).slice(0,80);}}"
            + "var oo=XMLHttpRequest.prototype.open,os=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,u){this.__m=m;this.__u=u;return oo.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(b){var x=this;var t0=Date.now();"
            + "DP.log('요청 '+x.__m+' '+path(x.__u)+(b?' | '+body(b):''));"
            + "x.addEventListener('load',function(){var r=x.responseText||'';var s;try{s=sh(JSON.parse(r),0);}catch(e){s=(r.trim().charAt(0)==='<'?'HTML':'텍스트')+' '+r.length+'자';}"
            + "DP.log('응답 '+path(x.__u)+' '+x.status+' ('+(Date.now()-t0)+'ms) '+s);});return os.apply(this,arguments);};"
            + "try{performance.getEntriesByType('resource').forEach(function(e){if(e.initiatorType==='xmlhttprequest'||e.initiatorType==='fetch')DP.log('이미 한 요청 '+path(e.name));});}catch(e){}"
            + "return 'ok';})()";

    /** 상세 화면 스크립트에서 그래프 요청을 만드는 부분과 그리는 부분 주변 코드를 찾는다. */
    private static final String CODE = "(function(){var src='';document.querySelectorAll('script').forEach(function(e){if(!e.src)src+=e.text+'\\n';});"
            + "var out=[];var pats=['get_chart_data','showdiv','stat_info','summary_value'];"
            + "pats.forEach(function(p){var i=src.indexOf(p);var n=0;while(i>=0&&n<2){out.push('['+p+'] '+src.substring(Math.max(0,i-500),Math.min(src.length,i+700)).replace(/\\s+/g,' '));n++;i=src.indexOf(p,i+700);}});"
            + "return out.join('\\u0001');})()";

    /** 화면에 보이는 탭·버튼 글자 (최대 40개). 어떤 탭을 누를 수 있는지 확인용. */
    private static final String TABS = "(function(){var out=[];document.querySelectorAll('a,button,li,div,span').forEach(function(e){"
            + "if(e.children.length===0){var t=(e.innerText||'').trim();if(t&&t.length<=8&&out.indexOf(t)<0&&out.length<40)out.push(t);}});return out.join('|');})()";

    private static String click(String label) {
        return "(function(){var hit=null;document.querySelectorAll('a,button,li,div,span').forEach(function(e){"
                + "if(!hit&&e.children.length===0&&(e.innerText||'').trim()===" + JSONObject.quote(label) + ")hit=e;});"
                + "if(!hit)return 'none';hit.click();return 'ok';})()";
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    void run(ViewGroup host, int seconds, Done done) {
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        web = new WebView(act);
        WebSettings st = web.getSettings();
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
                String p = url.replace("https://dawonai.com", "").replaceAll("\\?.*$", "");
                L.d("원본 화면: " + p);
                if (url.contains("/login/login.opi?lang") && !loginSent) {
                    loginSent = true;
                    String js = "setUserInfo(" + JSONObject.quote(login[0]) + "," + JSONObject.quote(login[1]) + ","
                            + JSONObject.quote(login[2]) + "," + JSONObject.quote(login[3]) + "," + JSONObject.quote(login[4]) + ");";
                    v.evaluateJavascript(js, null);
                    L.d("원본 로그인 (AIPM 방식)");
                } else if (url.contains("/product/productList.opi") && !detailOpened) {
                    h.postDelayed(() -> openDetail(v), 2500);
                } else if (detailOpened && !hooked) {
                    hooked = true;
                    v.evaluateJavascript(HOOK, null);
                    h.postDelayed(() -> v.evaluateJavascript(TABS, r -> L.d("상세 화면 글자: " + r)), 1500);
                    h.postDelayed(() -> v.evaluateJavascript(CODE, r -> {
                        try {
                            String all = (String) new org.json.JSONTokener(r).nextValue();
                            for (String part : all.split("\u0001")) if (!part.isEmpty()) L.d("코드 " + part);
                        } catch (Exception e) { L.d("코드 읽기 실패"); }
                    }), 2000);
                    String[] seq = {"Day", "Month", "Year", "Hour", "요금", "Day", "Month", "Year"};
                    for (int i = 0; i < seq.length; i++) {
                        final String lb = seq[i];
                        h.postDelayed(() -> {
                            if (web == null) return;
                            L.d("탭 누름: " + lb);
                            web.evaluateJavascript(click(lb), r -> { if (r != null && r.contains("none")) L.d("탭 없음: " + lb); });
                        }, 4000L + i * 3500L);
                    }
                }
            }
        });
        host.addView(web, new ViewGroup.LayoutParams(1080, 2000));
        web.setTranslationX(-5000);
        L.d("원본 차트 분석 시작 (" + seconds + "초)");
        web.loadUrl("https://dawonai.com/iot2");
        h.postDelayed(() -> { stop(host); done.finished(); }, seconds * 1000L);
    }

    /** 원본 제품 목록의 기기 카드 주소를 그대로 만들어 상세 화면을 연다. */
    private void openDetail(WebView v) {
        if (web == null || detailOpened) return;
        String js = "(function(){try{var d=" + JSONObject.quote(myDev) + ";var it=productList.itemData.filter(function(i){return i.device_id==d;})[0];"
                + "if(!it)return '';return new URL(it.href+'.opi?device_id='+it.device_id+'&useIr='+it.ir_enable+'&display_icon='+it.icon, location.href).href;}catch(e){return 'ERR '+e.message;}})()";
        v.evaluateJavascript(js, r -> {
            String u;
            try { u = (String) new org.json.JSONTokener(r).nextValue(); } catch (Exception e) { u = ""; }
            if (u == null || u.isEmpty() || u.startsWith("ERR")) { L.d("상세 주소를 찾지 못함 " + (u == null ? "" : u)); return; }
            detailOpened = true;
            L.d("상세 화면 주소: " + u.replace("https://dawonai.com", "").replaceAll("\\?.*$", "") + " (기기 ID 등 붙음)");
            v.loadUrl(u);
        });
    }

    void stop(ViewGroup host) {
        if (web == null) return;
        web.stopLoading();
        host.removeView(web);
        web.destroy();
        web = null;
        L.d("원본 차트 분석 끝");
    }
}
