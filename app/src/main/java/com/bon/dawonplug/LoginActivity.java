package com.bon.dawonplug;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

/**
 * 다원 웹 로그인 페이지를 그대로 띄운다. 로그인이 끝나면 페이지가 AIPM 앱과 같은 방식으로
 * AndroidApp.setUserInfo(...) 를 부르고, 여기서 user_id 와 sso_token 만 앱 전용 저장소에 보관한다.
 */
public class LoginActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        // 일부 소셜 로그인은 웹뷰 표시(; wv)를 막는다. AIPM 앱처럼 표시를 지운다.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("http://") || url.startsWith("https://")) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) { }
                return true;
            }
        });
        web.loadUrl("https://dawonai.com/iot2");
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (web != null) { web.removeJavascriptInterface("AndroidApp"); web.destroy(); }
        super.onDestroy();
    }

    /** 웹 페이지가 부르는 AIPM 앱의 JS 브리지 중 로그인에 필요한 것만 구현. */
    public class Bridge {
        // AIPM: setUserInfo(id, auth, email, name, site) — 이메일·이름·사이트는 저장하지 않는다.
        @JavascriptInterface
        public void setUserInfo(String id, String auth, String email, String name, String site) {
            if (id == null || auth == null || id.isEmpty() || auth.isEmpty()) return;
            Prefs.put(LoginActivity.this, "id", id);
            Prefs.put(LoginActivity.this, "auth", auth);
            runOnUiThread(() -> {
                Toast.makeText(LoginActivity.this, "로그인됨", Toast.LENGTH_SHORT).show();
                finish();
            });
        }

        @JavascriptInterface public String get_terminal_id() {
            return Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        }
        @JavascriptInterface public String get_terminal_name() { return Build.MODEL; }
        @JavascriptInterface public String get_server_env() { return "PROD"; }
        @JavascriptInterface public void set_server_env(String v) { }
        @JavascriptInterface public String get_app_version() { return "1.2.3491"; }
        @JavascriptInterface public String get_fcm_token() { return ""; }
        @JavascriptInterface public String get_locale() { return "ko"; }
        @JavascriptInterface public String get_location() { return ""; }
        @JavascriptInterface public String getPosition() { return ""; }
        @JavascriptInterface public String getSystemFontSize() { return "false"; }
        @JavascriptInterface public void setSystemFontSize(String v) { }
        @JavascriptInterface public void showToast(String m) {
            runOnUiThread(() -> Toast.makeText(LoginActivity.this, m, Toast.LENGTH_SHORT).show());
        }
        @JavascriptInterface public void finishApp() { runOnUiThread(() -> finish()); }
    }
}
