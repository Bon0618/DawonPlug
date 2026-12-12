package com.bon.dawonplug;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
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
        msg.setTextIsSelectable(true);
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
        root.addView(btn("측정값 읽기 (전력 등)", v -> readValues()));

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
        root.addView(btn("화면 메시지 복사", v -> copyLog()));

        dbg = new TextView(this);
        dbg.setTextIsSelectable(true);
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

    /** 화면에 보이는 안내 메시지와 디버그 줄(키 이름, true/false 값, 오류 문구)만 복사한다. 로그인 값은 들어 있지 않다. */
    private void copyLog() {
        String t = (msg.getText() + "\n" + dbg.getText()).trim();
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("log", t));
        android.widget.Toast.makeText(this, t.isEmpty() ? "복사할 내용이 없어요" : "복사했어요", android.widget.Toast.LENGTH_SHORT).show();
    }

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

    /** 장치 값(/100/0/11, 21, 31)을 읽어 경로=값 쌍을 화면에 보여준다. */
    private void readValues() {
        if (!ready()) return;
        say("측정값 읽는 중…");
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dev = Prefs.get(this, "dev");
        final String term = android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        new Thread(() -> {
            Api.Res r = Api.readValues(id, auth, term, dev, false);
            String sum = r.ok() ? Api.readSummary(r.body) : "";
            String via = "조회";
            if (!r.ok() || sum.startsWith("값 없음")) {
                // 저장된 값이 없으면 장치에 보고를 요청한 뒤 다시 조회한다.
                Api.readValues(id, auth, term, dev, true);
                try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
                r = Api.readValues(id, auth, term, dev, false);
                sum = r.ok() ? Api.readSummary(r.body) : "";
                via = "요청 후 조회";
            }
            final Api.Res rr = r;
            final String s2 = sum, v2 = via;
            runOnUiThread(() -> {
                if (!rr.ok()) { say(fail(rr)); return; }
                say("측정값 (" + v2 + ")");
                dbg.setText(s2);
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

    /** su 로 명령 실행: [종료코드, 표준출력, 표준에러] */
    private static String[] su(String cmd) throws Exception {
        return suArgs(new String[]{"su", "-c", cmd});
    }

    /**
     * 안드로이드 앱 데이터 격리 때문에 앱에서 실행한 su 는 다른 앱 폴더가 안 보이는 마운트 영역에서 돈다.
     * 전체(마스터) 마운트 영역으로 들어가는 방법을 차례로 시도한다.
     */
    private static String[] suGlobal(String cmd) throws Exception {
        String[][] tries = {
                {"su", "-M", "-c", cmd},
                {"su", "--mount-master", "-c", cmd},
                {"su", "-c", "nsenter --mount=/proc/1/ns/mnt sh -c '" + cmd + "'"},
        };
        String[] last = null;
        for (String[] t : tries) {
            try {
                last = suArgs(t);
                if ("0".equals(last[0]) && !last[1].trim().isEmpty()) return last;
            } catch (Exception ignored) { }
        }
        return last != null ? last : new String[]{"1", "", ""};
    }

    private static String[] suArgs(String[] argv) throws Exception {
        Process p = Runtime.getRuntime().exec(argv);
        final java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        Thread t = new Thread(() -> {
            try (java.io.InputStream is = p.getErrorStream()) {
                byte[] b = new byte[2048];
                int n;
                while ((n = is.read(b)) > 0) err.write(b, 0, n);
            } catch (Exception ignored) { }
        });
        t.start();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream is = p.getInputStream()) {
            byte[] b = new byte[4096];
            int n;
            while ((n = is.read(b)) > 0) out.write(b, 0, n);
        }
        int code = p.waitFor();
        t.join(1000);
        return new String[]{String.valueOf(code), out.toString("UTF-8"), err.toString("UTF-8")};
    }

    private static String firstLine(String s) {
        s = s.trim();
        int i = s.indexOf('\n');
        return i > 0 ? s.substring(0, i) : s;
    }

    /**
     * 루트(su)로 AIPM 앱 저장소(heritPreference.xml)에서 로그인 값(sId, sAuth)만 읽어 이 앱 전용 저장소에 복사한다.
     * 읽은 값은 화면에도 로그에도 남기지 않는다. 실패 원인 진단에는 키 이름과 오류 문구만 쓴다.
     */
    private void importFromAipm() {
        say("가져오는 중… (루트 허용 창이 뜨면 허용)");
        new Thread(() -> {
            String result;
            try {
                String[] r1 = su("id");
                if (!"0".equals(r1[0]) || !r1[1].contains("uid=0")) {
                    result = "루트가 거부됐어요 (코드 " + r1[0] + "). KernelSU에서 이 앱에 루트를 허용하고, 임시 루트가 켜져 있는지 확인하세요";
                } else {
                    // 패키지 이름을 가정하지 않고, heritPreference.xml 을 가진 앱을 찾는다 (다른 사용자 영역 포함)
                    String[] f = suGlobal("ls /data/user/*/*/shared_prefs/heritPreference.xml /data/data/*/shared_prefs/heritPreference.xml 2>/dev/null");
                    String path = "";
                    for (String line : f[1].split("\\n")) {
                        line = line.trim();
                        if (line.isEmpty() || line.contains("com.bon.dawonplug")) continue;
                        if (path.isEmpty() || line.startsWith("/data/user/0/") || line.startsWith("/data/data/")) path = line;
                    }
                    String[] r2 = path.isEmpty() ? new String[]{"1", "", ""} : suGlobal("cat " + path);
                    if (path.isEmpty() || !"0".equals(r2[0])) {
                        String[] r3 = su("pm list packages --user all 2>/dev/null | grep -iE 'aipm|dawon|herit|scentec|powermanager'");
                        result = "AIPM 저장소(heritPreference.xml)를 찾지 못했어요\n관련 패키지: "
                                + (r3[1].trim().isEmpty() ? "없음" : r3[1].trim().replace("package:", "").replace('\n', ' '));
                    } else {
                        String xml = r2[1];
                        String id = pick(xml, "sId");
                        String auth = pick(xml, "sAuth");
                        if (id.isEmpty() || auth.isEmpty()) {
                            java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"([^\"]+)\"").matcher(xml);
                            StringBuilder names = new StringBuilder();
                            while (m.find() && names.length() < 300) names.append(m.group(1)).append(' ');
                            result = "AIPM에 로그인 값이 비어 있어요 (sId " + (id.isEmpty() ? "없음" : "있음")
                                    + ", sAuth " + (auth.isEmpty() ? "없음" : "있음") + ")\n저장된 키: " + names;
                        } else {
                            Prefs.put(this, "id", id);
                            Prefs.put(this, "auth", auth);
                            result = "가져왔어요";
                        }
                    }
                }
            } catch (Exception e) {
                result = "su 실행 실패 (" + e.getClass().getSimpleName() + "). 루트(KernelSU)가 켜져 있는지 확인하세요";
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
