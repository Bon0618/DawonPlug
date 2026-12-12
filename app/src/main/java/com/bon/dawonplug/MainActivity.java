package com.bon.dawonplug;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    private TextView state, msg, dbg;
    private EditText dev;
    private Button login;

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(36), dp(20), dp(20));

        TextView title = new TextView(this);
        title.setText("다원 플러그");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        state = new TextView(this);
        state.setTextSize(40);
        state.setGravity(Gravity.CENTER);
        state.setPadding(0, dp(28), 0, dp(12));
        state.setText("—");
        root.addView(state);

        msg = new TextView(this);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, 0, 0, dp(16));
        root.addView(msg);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button on = btn("켜기", v -> power(true));
        Button off = btn("끄기", v -> power(false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(72), 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(on, lp);
        row.addView(off, lp);
        root.addView(row);

        root.addView(btn("상태 새로고침", v -> refresh()));

        TextView lbl = new TextView(this);
        lbl.setText("\n기기 ID (AIPM 앱 > 기기정보 > Did)");
        root.addView(lbl);
        dev = new EditText(this);
        dev.setSingleLine(true);
        dev.setText(Prefs.get(this, "dev"));
        root.addView(dev);
        root.addView(btn("기기 ID 저장", v -> {
            Prefs.put(this, "dev", dev.getText().toString().trim());
            hideKb();
            say("저장했어요");
        }));

        CheckBox inv = new CheckBox(this);
        inv.setText("켜기/끄기 값이 반대로 동작하면 체크");
        inv.setChecked(Prefs.flag(this, "inv"));
        inv.setOnCheckedChangeListener((c, v) -> Prefs.putFlag(this, "inv", v));
        root.addView(inv);

        login = btn("로그인", v -> {
            if (Prefs.loggedIn(this)) {
                Prefs.clearLogin(this);
                CookieManager.getInstance().removeAllCookies(null);
                updateLogin();
                say("로그아웃했어요");
            } else {
                startActivity(new Intent(this, LoginActivity.class));
            }
        });
        root.addView(login);
        root.addView(btn("AIPM 앱에서 로그인 값 가져오기 (루트)", v -> importFromAipm()));

        dbg = new TextView(this);
        dbg.setTextSize(11);
        dbg.setPadding(0, dp(16), 0, 0);
        root.addView(dbg);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateLogin();
        if (Prefs.loggedIn(this) && !Prefs.get(this, "dev").isEmpty()) refresh();
        else say(Prefs.loggedIn(this) ? "기기 ID를 입력하고 저장하세요" : "먼저 로그인하세요");
    }

    private void updateLogin() { login.setText(Prefs.loggedIn(this) ? "로그아웃" : "로그인"); }

    private void hideKb() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        im.hideSoftInputFromWindow(dev.getWindowToken(), 0);
    }

    private void say(String s) { msg.setText(s); }

    private boolean ready() {
        if (!Prefs.loggedIn(this)) { say("먼저 로그인하세요"); return false; }
        if (Prefs.get(this, "dev").isEmpty()) { say("기기 ID를 입력하고 저장하세요"); return false; }
        return true;
    }

    private void power(boolean on) {
        if (!ready()) return;
        final boolean v = Prefs.flag(this, "inv") ? !on : on;
        say("보내는 중…");
        new Thread(() -> {
            Api.Res r = Api.setPower(Prefs.get(this, "id"), Prefs.get(this, "auth"), Prefs.get(this, "dev"), v);
            runOnUiThread(() -> {
                if (r.ok()) { say(on ? "켜기 요청 보냄" : "끄기 요청 보냄"); refreshLater(); }
                else say(fail(r));
            });
        }).start();
    }

    private void refreshLater() {
        state.postDelayed(this::refresh, 1500);
    }

    private void refresh() {
        if (!ready()) return;
        new Thread(() -> {
            Api.Res r = Api.status(Prefs.get(this, "id"), Prefs.get(this, "auth"), Prefs.get(this, "dev"));
            StringBuilder guess = new StringBuilder();
            String summary = r.ok() ? Api.summarize(r.body, guess) : "";
            runOnUiThread(() -> {
                if (!r.ok()) { say(fail(r)); return; }
                state.setText(guess.length() == 0 ? "?" : ("true".equals(guess.toString()) ? "켜짐" : "꺼짐"));
                dbg.setText(summary);
            });
        }).start();
    }

    /**
     * 루트(su)가 있으면 AIPM 앱 저장소에서 로그인 값(sId, sAuth)만 읽어 이 앱 전용 저장소에 복사한다.
     * 읽은 내용은 화면에도 로그에도 남기지 않는다.
     */
    private void importFromAipm() {
        say("가져오는 중… (루트 허용 창이 뜨면 허용)");
        new Thread(() -> {
            String result;
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c",
                        "cat /data/data/com.dawon.aipm/shared_prefs/*.xml"});
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream is = p.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                }
                p.waitFor();
                String xml = bo.toString("UTF-8");
                String id = pick(xml, "sId");
                String auth = pick(xml, "sAuth");
                if (id.isEmpty() || auth.isEmpty()) {
                    result = "AIPM에 로그인된 값이 없어요. AIPM에 로그인한 상태인지 확인하세요";
                } else {
                    Prefs.put(this, "id", id);
                    Prefs.put(this, "auth", auth);
                    result = "가져왔어요";
                }
            } catch (Exception e) {
                result = "루트를 쓸 수 없어요 (KernelSU 루트 확인)";
            }
            final String m = result;
            runOnUiThread(() -> { say(m); updateLogin(); });
        }).start();
    }

    private static String pick(String xml, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<string name=\"" + key + "\">([^<]*)</string>").matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    private String fail(Api.Res r) {
        if (r.code == 401 || r.code == 403) return "로그인이 만료됐어요. 로그아웃 후 다시 로그인하세요";
        if (r.code > 0) return "서버 응답 오류 (" + r.code + ")";
        return "연결 실패 (" + r.err + ")";
    }
}
