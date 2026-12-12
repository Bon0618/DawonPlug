package com.bon.dawonplug;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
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
import android.widget.Switch;
import android.widget.TextView;

public class MainActivity extends Activity {
    private TextView state, watt, temp, energy, upd, msg, dbg, ivText, login;
    private EditText dev, urlIn, keyIn;
    private int cBg, cCard, cText, cSub, cFill;
    private static final int ACCENT = 0xFF3E91FF;
    private static final int[] IVS = {2, 3, 5, 10, 15, 30, 60};
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable loop = this::tick;
    private boolean resumed, busy, running;

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private TextView tv(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView pill(String t, int bg, int fg, View.OnClickListener l) {
        TextView b = tv(t, 16, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(54));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(bg, 100), null));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams mp(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(cCard, 30));
        c.setPadding(dp(20), dp(16), dp(20), dp(18));
        root.addView(c, mp(10));
        return c;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        cBg = night ? 0xFF000000 : 0xFFF6F6F6;
        cCard = night ? 0xFF1F1F1F : 0xFFFFFFFF;
        cText = night ? 0xFFFFFFFF : 0xFF111111;
        cSub = night ? 0xFF9C9C9C : 0xFF7B7B7B;
        cFill = night ? 0xFF2E2E2E : 0xFFEDEDED;
        getWindow().setStatusBarColor(cBg);
        getWindow().setNavigationBarColor(cBg);
        if (!night) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));

        // One UI 스타일의 큰 제목 영역
        TextView title = tv("다원 플러그", 34, cText, true);
        title.setPadding(dp(8), dp(4), 0, dp(2));
        root.addView(title);
        TextView sub = tv("스마트 플러그 B540W", 14, cSub, false);
        sub.setPadding(dp(8), 0, 0, dp(6));
        root.addView(sub);

        // 상태 카드
        LinearLayout c1 = card(root);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        state = tv("—", 18, cSub, true);
        top.addView(state, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        upd = tv("", 12, cSub, false);
        top.addView(upd);
        c1.addView(top);
        watt = tv("— W", 60, cText, false);
        watt.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        watt.setPadding(0, dp(4), 0, dp(6));
        c1.addView(watt);
        LinearLayout sub2 = new LinearLayout(this);
        temp = tv("내부온도  —", 14, cSub, false);
        energy = tv("누적  —", 14, cSub, false);
        energy.setGravity(Gravity.END);
        sub2.addView(temp, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        sub2.addView(energy, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c1.addView(sub2);

        msg = tv("", 13, cSub, false);
        msg.setTextIsSelectable(true);
        msg.setPadding(dp(8), dp(4), dp(8), 0);
        root.addView(msg);

        // 제어 카드
        LinearLayout c2 = card(root);
        LinearLayout row = new LinearLayout(this);
        TextView on = pill("켜기", ACCENT, 0xFFFFFFFF, v -> power(true));
        TextView off = pill("끄기", cFill, cText, v -> power(false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        row.addView(on, lp);
        row.addView(off, lp);
        c2.addView(row);

        // 실시간 갱신 카드
        LinearLayout c3 = card(root);
        LinearLayout r1 = new LinearLayout(this);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        r1.addView(tv("실시간 갱신", 17, cText, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(!Prefs.flag(this, "nolive"));
        sw.setOnCheckedChangeListener((c, v) -> { Prefs.putFlag(this, "nolive", !v); startLive(); });
        r1.addView(sw);
        c3.addView(r1);
        TextView cap = tv("갱신 주기", 13, cSub, false);
        cap.setPadding(0, dp(10), 0, dp(6));
        c3.addView(cap);
        LinearLayout st = new LinearLayout(this);
        st.setGravity(Gravity.CENTER_VERTICAL);
        TextView left = pill("◀", cFill, cText, v -> stepIv(-1));
        TextView right = pill("▶", cFill, cText, v -> stepIv(1));
        ivText = tv("", 22, cText, true);
        ivText.setGravity(Gravity.CENTER);
        st.addView(left, new LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT));
        st.addView(ivText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        st.addView(right, new LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT));
        c3.addView(st);
        updateIv();

        // 설정 카드
        LinearLayout c4 = card(root);
        c4.addView(tv("설정", 17, cText, true));
        TextView lbl = tv("기기 ID (AIPM 앱 > 기기정보 > Did)", 13, cSub, false);
        lbl.setPadding(0, dp(8), 0, dp(4));
        c4.addView(lbl);
        dev = new EditText(this);
        dev.setSingleLine(true);
        dev.setTextSize(15);
        dev.setTextColor(cText);
        dev.setBackground(round(cFill, 18));
        dev.setPadding(dp(16), dp(12), dp(16), dp(12));
        dev.setText(Prefs.get(this, "dev"));
        c4.addView(dev);
        c4.addView(pill("기기 ID 저장", cFill, cText, v -> {
            Prefs.put(this, "dev", dev.getText().toString().trim());
            hideKb();
            say("저장했어요");
            startLive();
        }), mp(10));

        CheckBox inv = new CheckBox(this);
        inv.setText("켜기/끄기 값이 반대로 동작하면 체크");
        inv.setTextColor(cSub);
        inv.setTextSize(13);
        inv.setChecked(Prefs.flag(this, "inv"));
        inv.setOnCheckedChangeListener((c, v) -> Prefs.putFlag(this, "inv", v));
        c4.addView(inv, mp(6));

        login = pill("로그인", cFill, cText, v -> {
            if (Prefs.loggedIn(this)) {
                Prefs.clearLogin(this);
                CookieManager.getInstance().removeAllCookies(null);
                updateLogin();
                say("로그아웃했어요");
            } else {
                startActivity(new Intent(this, LoginActivity.class));
            }
        });
        c4.addView(login, mp(6));
        c4.addView(pill("AIPM 앱에서 로그인 값 가져오기 (루트)", cFill, cText, v -> importFromAipm()), mp(8));
        TextView dl = tv("개발용: 공개 페이지 보기 (로그인 값은 보내지 않음)", 13, cSub, false);
        dl.setPadding(0, dp(14), 0, dp(4));
        c4.addView(dl);
        urlIn = new EditText(this);
        urlIn.setSingleLine(true);
        urlIn.setTextSize(14);
        urlIn.setTextColor(cText);
        urlIn.setHint("/iot2/login/intro.opi");
        urlIn.setHintTextColor(cSub);
        urlIn.setBackground(round(cFill, 18));
        urlIn.setPadding(dp(16), dp(10), dp(16), dp(10));
        urlIn.setText(Prefs.get(this, "u"));
        c4.addView(urlIn);
        keyIn = new EditText(this);
        keyIn.setSingleLine(true);
        keyIn.setTextSize(14);
        keyIn.setTextColor(cText);
        keyIn.setHint("찾을 단어 (정규식, 비우면 앞부분 5000자)");
        keyIn.setHintTextColor(cSub);
        keyIn.setBackground(round(cFill, 18));
        keyIn.setPadding(dp(16), dp(10), dp(16), dp(10));
        keyIn.setText(Prefs.get(this, "k"));
        c4.addView(keyIn, mp(6));
        c4.addView(pill("가져오기", cFill, cText, v -> fetchPage()), mp(8));
        c4.addView(pill("화면 메시지 복사", cFill, cText, v -> copyLog()), mp(8));

        dbg = tv("", 11, cSub, false);
        dbg.setTextIsSelectable(true);
        dbg.setPadding(dp(8), dp(12), dp(8), 0);
        root.addView(dbg);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateLogin();
        if (!Prefs.loggedIn(this)) say("먼저 로그인하세요");
        else if (Prefs.get(this, "dev").isEmpty()) say("기기 ID를 입력하고 저장하세요");
        startLive();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        running = false;
        h.removeCallbacks(loop);
    }

    private void updateLogin() { login.setText(Prefs.loggedIn(this) ? "로그아웃" : "로그인"); }

    private int ivIdx() {
        try { return Math.max(0, Math.min(IVS.length - 1, Integer.parseInt(Prefs.get(this, "iv")))); }
        catch (Exception e) { return 2; }
    }

    private void updateIv() { ivText.setText(IVS[ivIdx()] + "초"); }

    private void stepIv(int d) {
        int i = Math.max(0, Math.min(IVS.length - 1, ivIdx() + d));
        Prefs.put(this, "iv", String.valueOf(i));
        updateIv();
        startLive();
    }

    /** 실시간 갱신을 (다시) 시작한다. 꺼져 있거나 화면이 안 보이면 멈춘다. */
    private void startLive() {
        h.removeCallbacks(loop);
        running = resumed && !Prefs.flag(this, "nolive");
        if (resumed) tick();
    }

    /** 장치에 최신 값 보고를 요청한 뒤 조회해 화면에 반영하고, 실시간이면 다음 갱신을 예약한다. */
    private void tick() {
        if (busy) return;
        if (!Prefs.loggedIn(this) || Prefs.get(this, "dev").isEmpty()) return;
        busy = true;
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dv = Prefs.get(this, "dev");
        final String term = android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            Api.readValues(id, auth, term, dv, true);
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
            final Api.Res r = Api.readValues(id, auth, term, dv, false);
            final String sum = r.ok() ? Api.readSummary(r.body) : "";
            runOnUiThread(() -> {
                busy = false;
                if (!r.ok()) say(fail(r)); else showValues(sum);
                if (running) {
                    long wait = Math.max(300, IVS[ivIdx()] * 1000L - (System.currentTimeMillis() - t0));
                    h.postDelayed(loop, wait);
                }
            });
        }).start();
    }

    private static String val(String sum, String k) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/100/0/" + k + "=(\\S+)").matcher(sum);
        return m.find() ? m.group(1) : null;
    }

    private static String f1(String v) {
        try { return String.format(java.util.Locale.US, "%.1f", Double.parseDouble(v)); } catch (Exception e) { return v; }
    }

    private void showValues(String sum) {
        String w = val(sum, "11"), t = val(sum, "4"), e = val(sum, "21"), s = val(sum, "31");
        if (s != null) {
            boolean on = "true".equals(s);
            state.setText(on ? "켜짐" : "꺼짐");
            state.setTextColor(on ? ACCENT : cSub);
        }
        if (w != null) {
            String x = f1(w);
            SpannableString sp = new SpannableString(x + " W");
            sp.setSpan(new RelativeSizeSpan(0.4f), x.length(), sp.length(), 0);
            watt.setText(sp);
        }
        if (t != null) temp.setText("내부온도  " + f1(t) + " ℃");
        if (e != null) energy.setText("누적  " + e);
        upd.setText(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.KOREA).format(new java.util.Date()) + " 갱신");
        msg.setText("");
        dbg.setText(sum);
    }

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

    private static String httpGet(String u) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
        java.io.InputStream is = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while (is != null && (n = is.read(b)) > 0) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    /** 공개 페이지를 받아 앞부분 또는 찾는 단어 주변만 보여준다. 로그인 값은 보내지 않는다. */
    private void fetchPage() {
        hideKb();
        String in = urlIn.getText().toString().trim();
        final String key = keyIn.getText().toString().trim();
        Prefs.put(this, "u", in);
        Prefs.put(this, "k", key);
        if (in.isEmpty()) { say("주소를 입력하세요"); return; }
        final String u = in.startsWith("http") ? in : "https://dawonai.com" + (in.startsWith("/") ? "" : "/") + in;
        say("받는 중…");
        new Thread(() -> {
            StringBuilder out = new StringBuilder();
            try {
                String body = httpGet(u);
                out.append(body.length()).append("자\n");
                if (key.isEmpty()) {
                    String t = body.replaceAll("\\s+", " ");
                    out.append(t.length() > 5000 ? t.substring(0, 5000) + "…" : t);
                } else {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile(key, java.util.regex.Pattern.CASE_INSENSITIVE).matcher(body);
                    int n = 0, last = -1;
                    while (m.find() && n < 25) {
                        if (m.start() < last) continue;
                        int st = Math.max(0, m.start() - 150), en = Math.min(body.length(), m.end() + 250);
                        out.append("▶ ").append(body.substring(st, en).replaceAll("\\s+", " ")).append("\n");
                        last = en;
                        n++;
                    }
                    if (n == 0) out.append("일치 없음");
                }
            } catch (Exception e) {
                out.append("오류 ").append(e.getClass().getSimpleName());
            }
            final String res = out.toString();
            runOnUiThread(() -> { say("완료 — 맨 아래 내용을 복사하세요"); dbg.setText(res); });
        }).start();
    }

    private void refreshLater() {
        h.postDelayed(this::startLive, 1500);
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
