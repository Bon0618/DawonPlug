package com.bon.dawonplug;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int REQ_EXPORT = 11, REQ_IMPORT = 12;
    private static final int ACCENT = 0xFF3E91FF;
    /** 보조 조회(온도·전원) 주기. 실시간 W는 웹소켓으로 받는다. */
    /** 웹소켓이 끊긴 동안에만 대신 조회하는 주기 (초). 연결돼 있으면 원본처럼 조회하지 않는다. */
    private static final int FALLBACK_SEC = 30;
    private static final String[] THEMES = {"sys", "light", "dark"};
    private static final String[] THEME_NAMES = {"시스템", "라이트", "다크"};

    private TextView state, watt, temp, energy, upd, msg, loginState, devName, chartDivLabel;
    private Switch powerSw, divSw;
    /** 서버 값으로 스위치를 맞출 때는 켜기/끄기 요청을 보내지 않는다. */
    private boolean syncingPower;
    private EditText dev;
    private final TextView[] themeBtn = new TextView[3];
    private int cBg, cCard, cText, cSub, cFill;
    private boolean night;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 모든 네트워크·루트 작업은 이 스레드 하나에서 차례로 돈다 (스레드를 매번 만들지 않음). */
    private static final java.util.concurrent.ExecutorService BG = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Runnable loop = this::tick;
    private boolean resumed, busy, running;
    private String lastShown = "";
    private final Live live = new Live();
    /** 웹 로그인 세션은 앱이 살아 있는 동안 재사용한다 (AIPM 처럼 열 때 한 번). */
    private static Api.WebSession webSess;
    private boolean wsConnecting;
    private int wsFails;
    private long lastWsWatt;
    private final Runnable wsRetry = this::startWs;
    private ChartView chart;
    private android.widget.HorizontalScrollView chartScroll;
    private TextView chartUnit, chartEmpty;
    private final TextView[] tgtBtn = new TextView[4];
    private static final String[] TGTS = {"hour", "day", "month", "year"};
    private String chartDiv = "POWER", chartTgt = "hour";
    private boolean chartLoading;

    // ───── 카드 순서 ─────
    private static final String[] ORDER_DEFAULT = {"status", "measure", "chart", "dev", "login", "theme", "log"};
    private static final java.util.Map<String, String> CARD_NAMES = new java.util.HashMap<>();
    static {
        CARD_NAMES.put("status", "실시간");
        CARD_NAMES.put("measure", "구간 측정");
        CARD_NAMES.put("chart", "사용량");
        CARD_NAMES.put("dev", "기기");
        CARD_NAMES.put("login", "로그인");
        CARD_NAMES.put("theme", "테마");
        CARD_NAMES.put("log", "로그");
    }
    private final java.util.LinkedHashMap<String, View> cards = new java.util.LinkedHashMap<>();
    private LinearLayout cardRoot;

    // ───── 구간 사용량 측정 ─────
    // 정확한 값: 플러그 누적 전력량(/100/0/21, kWh) 시작·종료 차이. 진행 중 표시: 마지막 누적값 + 그 뒤 실시간 W 적분.
    private TextView mUsage, mInfo, mLast;
    private TextView mBtn;
    private double mCounter = -1;      // 마지막으로 받은 누적값 (kWh)
    private double mIntegWh;           // 그 뒤로 실시간 W 를 적분한 값 (Wh)
    private double mLastW = -1;        // 마지막 실시간 W
    private long mLastWAt;             // 그 W 를 받은 시각
    private final Runnable mTicker = this::measureTick;
    private final Runnable mCounterPoll = this::pollCounter;
    /** 탭을 오갈 때 같은 그래프를 다시 받지 않도록 1분 동안 기억한다 (전력/요금 × 기간 최대 8개). */
    private final java.util.HashMap<String, Api.Chart> chartCache = new java.util.HashMap<>();
    private final java.util.HashMap<String, Long> chartAt = new java.util.HashMap<>();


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
        b.setMinHeight(dp(52));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(bg, 100), null));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams mp(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(top);
        return lp;
    }

    private LinearLayout.LayoutParams weight(int sideMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(sideMargin), 0, dp(sideMargin), 0);
        return lp;
    }

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(cCard, 30));
        c.setPadding(dp(20), dp(16), dp(20), dp(18));
        root.addView(c, mp(10));
        if (title != null) {
            TextView t = tv(title, 17, cText, true);
            t.setPadding(0, 0, 0, dp(10));
            c.addView(t);
        }
        return c;
    }

    /** 라이트·다크 모두에서 잘 보이도록 색을 직접 정한 스위치. */
    private Switch sw() {
        Switch w = new Switch(this);
        int[][] st = {{android.R.attr.state_checked}, {}};
        int thumbOff = night ? 0xFFD0D0D0 : 0xFFFFFFFF;
        int trackOff = night ? 0xFF5A5A5A : 0xFFC8C8C8;
        w.setThumbTintList(new ColorStateList(st, new int[]{ACCENT, thumbOff}));
        w.setTrackTintList(new ColorStateList(st, new int[]{(ACCENT & 0x00FFFFFF) | 0x88000000, trackOff}));
        w.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
        return w;
    }

    /** 제목 줄 오른쪽에 표시 여부 스위치가 있는 카드. 상태는 저장된다. 본문 레이아웃을 돌려준다. */
    private LinearLayout foldCard(LinearLayout root, String title, String key, boolean defShow) {
        LinearLayout c = card(root, null);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tv(title, 17, cText, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = sw();
        String pk = "show_" + key;
        boolean show = Prefs.get(this, pk).isEmpty() ? defShow : "1".equals(Prefs.get(this, pk));
        sw.setChecked(show);
        head.addView(sw);
        c.addView(head);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, 0);
        body.setVisibility(show ? View.VISIBLE : View.GONE);
        c.addView(body);
        sw.setOnCheckedChangeListener((b, v) -> { Prefs.put(this, pk, v ? "1" : "0"); body.setVisibility(v ? View.VISIBLE : View.GONE); });
        return body;
    }

    private TextView caption(String t) {
        TextView v = tv(t, 13, cSub, false);
        v.setPadding(0, dp(8), 0, dp(6));
        return v;
    }

    private String theme() {
        String t = Prefs.get(this, "theme");
        return t.isEmpty() ? "sys" : t;
    }

    @Override
    protected void onCreate(Bundle b) {
        String th = theme();
        boolean sysNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        night = "dark".equals(th) || ("sys".equals(th) && sysNight);
        setTheme(night ? android.R.style.Theme_DeviceDefault_NoActionBar : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(b);
        Prefs.syncSecrets(this);
        BG.execute(this::cleanLeftovers);
        L.d("앱 시작 v" + ver() + " (Android " + Build.VERSION.RELEASE + ", 테마 " + th + ")");

        cBg = night ? 0xFF000000 : 0xFFF6F6F6;
        cCard = night ? 0xFF1F1F1F : 0xFFFFFFFF;
        cText = night ? 0xFFFFFFFF : 0xFF111111;
        cSub = night ? 0xFF9C9C9C : 0xFF7B7B7B;
        cFill = night ? 0xFF2E2E2E : 0xFFEDEDED;
        getWindow().setStatusBarColor(cBg);
        getWindow().setNavigationBarColor(cBg);
        getWindow().getDecorView().setSystemUiVisibility(night ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("다원 플러그", 34, cText, true);
        title.setPadding(dp(8), dp(4), 0, dp(2));
        titleRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView orderBtn = pill("⇅", cFill, cText, v -> editOrder());
        orderBtn.setMinHeight(dp(40));
        orderBtn.setMinWidth(dp(48));
        titleRow.addView(orderBtn);
        root.addView(titleRow);

        // 상태 카드: [기기 이름 · 상태 …… 전원 스위치] / [실시간 W …… 사용량·온도·수신 시각]
        LinearLayout c1 = card(root, null);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout nameCol = new LinearLayout(this);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        devName = tv("스마트 플러그", 17, cText, true);
        nameCol.addView(devName);
        state = tv("—", 13, cSub, true);
        state.setPadding(0, dp(3), 0, 0);
        nameCol.addView(state);
        top.addView(nameCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        powerSw = sw();
        powerSw.setOnCheckedChangeListener((b0, v) -> { if (!syncingPower) power(v); });
        top.addView(powerSw);
        c1.addView(top);
        LinearLayout live2 = new LinearLayout(this);
        live2.setGravity(Gravity.CENTER_VERTICAL);
        live2.setPadding(0, dp(6), 0, 0);
        watt = tv("— W", 52, cText, false);
        watt.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        live2.addView(watt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.END);
        energy = tv("사용량  —", 14, cSub, false);
        energy.setGravity(Gravity.END);
        temp = tv("내부온도  —", 14, cSub, false);
        temp.setGravity(Gravity.END);
        temp.setPadding(0, dp(4), 0, 0);
        upd = tv("", 12, cSub, false);
        upd.setGravity(Gravity.END);
        upd.setPadding(0, dp(4), 0, 0);
        side.addView(energy);
        side.addView(temp);
        side.addView(upd);
        live2.addView(side);
        c1.addView(live2);

        // 안내 띠: 상태 카드 맨 아래, 알릴 일이 있을 때만 보인다.
        msg = tv("", 13, cSub, false);
        msg.setTextIsSelectable(true);
        msg.setBackground(round(cFill, 14));
        msg.setPadding(dp(12), dp(8), dp(12), dp(8));
        msg.setVisibility(View.GONE);
        c1.addView(msg, mp(10));

        // 구간 사용량 측정
        LinearLayout cm = foldCard(root, "구간 측정", "measure", true);
        LinearLayout mr = new LinearLayout(this);
        mr.setGravity(Gravity.CENTER_VERTICAL);
        mUsage = tv("— Wh", 30, cText, false);
        mUsage.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        mr.addView(mUsage, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        mInfo = tv("", 13, cSub, false);
        mInfo.setGravity(Gravity.END);
        mr.addView(mInfo);
        cm.addView(mr);
        mBtn = pill("측정 시작", ACCENT, 0xFFFFFFFF, v -> toggleMeasure());
        cm.addView(mBtn, mp(10));
        mLast = tv("", 12, cSub, false);
        mLast.setPadding(0, dp(8), 0, 0);
        cm.addView(mLast);
        paintMeasure();

        // 사용량 그래프 (원본 상세 화면과 같은 구성: 요금/전력, Hour/Day/Month/Year)
        LinearLayout cg = card(root, null);
        LinearLayout gh = new LinearLayout(this);
        gh.setGravity(Gravity.CENTER_VERTICAL);
        gh.addView(tv("사용량", 17, cText, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        chartDivLabel = tv("전력", 14, cSub, true);
        chartDivLabel.setPadding(0, 0, dp(6), 0);
        gh.addView(chartDivLabel);
        divSw = sw();
        divSw.setChecked("FEE".equals(chartDiv));
        divSw.setOnCheckedChangeListener((b0, v) -> { chartDiv = v ? "FEE" : "POWER"; paintChartTabs(); loadChart(); });
        gh.addView(divSw);
        cg.addView(gh);
        LinearLayout tr0 = new LinearLayout(this);
        tr0.setGravity(Gravity.CENTER_VERTICAL);
        String[] shortNames = {"시간", "일", "월", "년"};
        for (int i = 0; i < 4; i++) {
            final String k = TGTS[i];
            tgtBtn[i] = pill(shortNames[i], cFill, cText, v -> { chartTgt = k; paintChartTabs(); loadChart(); });
            tgtBtn[i].setTextSize(13);
            tgtBtn[i].setMinHeight(dp(34));
            tgtBtn[i].setMinWidth(dp(48));
            tgtBtn[i].setPadding(dp(12), 0, dp(12), 0);
            LinearLayout.LayoutParams lp0 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp0.rightMargin = dp(6);
            tr0.addView(tgtBtn[i], lp0);
        }
        android.widget.Space sp0 = new android.widget.Space(this);
        tr0.addView(sp0, new LinearLayout.LayoutParams(0, 1, 1f));
        chartUnit = tv("단위 : —", 12, cSub, false);
        tr0.addView(chartUnit);
        cg.addView(tr0, mp(10));
        chart = new ChartView(this, ACCENT, cText, cSub, cFill, cCard);
        chartScroll = new android.widget.HorizontalScrollView(this);
        chartScroll.setHorizontalScrollBarEnabled(false);
        chartScroll.setFillViewport(true);
        chartScroll.addView(chart);
        cg.addView(chartScroll);
        chartEmpty = tv("", 13, cSub, false);
        chartEmpty.setGravity(Gravity.CENTER);
        cg.addView(chartEmpty);
        paintChartTabs();

        // 기기
        LinearLayout c4 = foldCard(root, "기기", "dev", Prefs.get(this, "dev").isEmpty());
        dev = new EditText(this);
        dev.setSingleLine(true);
        dev.setTextSize(15);
        dev.setTextColor(cText);
        dev.setHint("기기 ID (예: DAWONDNS-B540_W-…)");
        dev.setHintTextColor(cSub);
        dev.setBackground(round(cFill, 18));
        dev.setPadding(dp(16), dp(12), dp(16), dp(12));
        dev.setText(Prefs.get(this, "dev"));
        c4.addView(dev);
        LinearLayout dr = new LinearLayout(this);
        dr.addView(pill("서버에서 불러오기", ACCENT, 0xFFFFFFFF, v -> loadDevices()), weight(4));
        dr.addView(pill("직접 입력 저장", cFill, cText, v -> {
            saveDev(dev.getText().toString().trim(), null);
            hideKb();
        }), weight(4));
        c4.addView(dr, mp(10));
        CheckBox inv = new CheckBox(this);
        inv.setText("켜기/끄기 값이 반대로 동작하면 체크");
        inv.setTextColor(cSub);
        inv.setTextSize(13);
        inv.setChecked(Prefs.flag(this, "inv"));
        inv.setOnCheckedChangeListener((c, v) -> Prefs.putFlag(this, "inv", v));
        c4.addView(inv, mp(6));

        // 로그인
        LinearLayout c5 = foldCard(root, "로그인", "login", !Prefs.loggedIn(this));
        loginState = tv("", 14, cSub, false);
        c5.addView(loginState);
        c5.addView(pill("AIPM 앱에서 가져오기 (루트)", ACCENT, 0xFFFFFFFF, v -> importFromAipm()), mp(10));
        LinearLayout lr = new LinearLayout(this);
        lr.addView(pill("내보내기", cFill, cText, v -> exportLogin()), weight(4));
        lr.addView(pill("불러오기", cFill, cText, v -> importFile()), weight(4));
        c5.addView(lr, mp(8));
        c5.addView(pill("로그아웃 (이 앱에서만 지움)", cFill, cText, v -> {
            if (!Prefs.loggedIn(this)) { say("로그인 값이 없어요"); return; }
            new AlertDialog.Builder(this).setMessage("이 앱에 저장된 로그인 값을 지울까요?\nAIPM 앱의 로그인은 그대로예요.")
                    .setPositiveButton("지우기", (d, w) -> { Prefs.clearLogin(this); webSess = null; live.close(); L.d("로그인 값 삭제"); updateLogin(); say("로그인 값을 지웠어요"); })
                    .setNegativeButton("취소", null).show();
        }), mp(8));
        TextView warn = tv("내보낸 파일에는 로그인 토큰이 들어 있어요. 다른 사람과 공유하지 마세요.", 12, cSub, false);
        warn.setPadding(0, dp(10), 0, 0);
        c5.addView(warn);

        // 화면
        LinearLayout c6 = foldCard(root, "테마", "theme", false);
        LinearLayout tr = new LinearLayout(this);
        for (int i = 0; i < 3; i++) {
            final String key = THEMES[i];
            themeBtn[i] = pill(THEME_NAMES[i], cFill, cText, v -> setThemePref(key));
            tr.addView(themeBtn[i], weight(3));
        }
        c6.addView(tr);
        paintThemeButtons();

        // 로그
        LinearLayout c7 = foldCard(root, "로그", "log", false);
        c7.addView(tv("문제가 생기면 로그를 복사해 보내 주세요. 아이디·토큰·이메일·이름은 기록하지 않아요.", 12, cSub, false));
        LinearLayout gr = new LinearLayout(this);
        gr.addView(pill("로그 복사", cFill, cText, v -> copyLog()), weight(4));
        gr.addView(pill("로그 지우기", cFill, cText, v -> { L.clear(); L.d("로그 지움"); toast("로그를 지웠어요"); }), weight(4));
        c7.addView(gr, mp(10));

        // 카드 순서 (저장된 순서로 다시 배치)
        cardRoot = root;
        cards.put("status", c1);
        cards.put("measure", (View) cm.getParent());
        cards.put("chart", cg);
        cards.put("dev", (View) c4.getParent());
        cards.put("login", (View) c5.getParent());
        cards.put("theme", (View) c6.getParent());
        cards.put("log", (View) c7.getParent());
        applyOrder(loadOrder());

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        sv.addView(root);
        setContentView(sv);
    }

    /**
     * 예전 분석 버전에서 쓰던 웹뷰가 남긴 파일(쿠키·저장소·그래픽 캐시 등)을 지운다.
     * 지금 앱은 웹뷰를 쓰지 않으므로 다시 생기지 않는다. 로그인 값·설정(shared_prefs)은 건드리지 않는다.
     */
    private void cleanLeftovers() {
        java.io.File data = new java.io.File(getApplicationInfo().dataDir);
        java.io.File[] targets = {
                new java.io.File(data, "app_webview"), new java.io.File(data, "app_textures"),
                new java.io.File(data, "app_hws_webview"), new java.io.File(getCacheDir(), "WebView"),
                new java.io.File(getCacheDir(), "org.chromium.android_webview"), new java.io.File(data, "code_cache")};
        long freed = 0;
        for (java.io.File f : targets) if (f.exists()) freed += delete(f);
        // 웹뷰가 no_backup 에도 파일을 남긴다 (이 앱은 이 폴더를 쓰지 않는다). 폴더는 두고 내용만 지운다.
        java.io.File[] nb = getNoBackupFilesDir().listFiles();
        if (nb != null) for (java.io.File f : nb) freed += delete(f);
        if (freed > 0) L.d("남은 웹뷰 파일 정리 " + (freed / 1024) + "KB");
    }

    private static long delete(java.io.File f) {
        long n = 0;
        java.io.File[] kids = f.isDirectory() ? f.listFiles() : null;
        if (kids != null) for (java.io.File k : kids) n += delete(k);
        else n += f.length();
        f.delete();
        return n;
    }

    private String ver() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ───────── 테마 ─────────

    private void paintThemeButtons() {
        String cur = theme();
        for (int i = 0; i < 3; i++) {
            boolean sel = THEMES[i].equals(cur);
            themeBtn[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(sel ? ACCENT : cFill, 100), null));
            themeBtn[i].setTextColor(sel ? 0xFFFFFFFF : cText);
        }
    }

    private void setThemePref(String t) {
        if (t.equals(theme())) return;
        Prefs.put(this, "theme", t);
        L.d("테마 → " + t);
        recreate();
    }

    // ───────── 생명주기 / 실시간 갱신 ─────────

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        updateLogin();
        if (!Prefs.loggedIn(this)) say("로그인 값이 없어요. AIPM 앱에서 가져오거나 파일을 불러오세요");
        else if (Prefs.get(this, "dev").isEmpty()) say("기기를 서버에서 불러오거나 ID를 입력하세요");
        startLive();
        loadChart();
        if (measuring()) { mLastW = -1; h.post(mTicker); h.post(mCounterPoll); }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        running = false;
        h.removeCallbacks(loop);
        h.removeCallbacks(wsRetry);
        h.removeCallbacks(mTicker);
        h.removeCallbacks(mCounterPoll);
        flushInteg();
        mLastW = -1;
        live.close();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void updateLogin() {
        loginState.setText(Prefs.loggedIn(this) ? "로그인 값 있음" : "로그인 값 없음");
        String n = Prefs.get(this, "devname");
        devName.setText(n.isEmpty() ? "스마트 플러그" : n);
    }

    private void startLive() {
        h.removeCallbacks(loop);
        running = resumed;
        if (running) startWs();
        else { h.removeCallbacks(wsRetry); live.close(); }
        if (resumed) tick();
    }

    /** AIPM 과 같은 웹소켓 실시간 수신을 시작한다. 실패하면 점점 길게 기다렸다 다시 시도한다. */
    private void startWs() {
        h.removeCallbacks(wsRetry);
        if (!running || live.isBusy() || wsConnecting) return;
        if (!Prefs.loggedIn(this) || Prefs.get(this, "dev").isEmpty()) return;
        wsConnecting = true;
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dv = Prefs.get(this, "dev");
        final String term = term();
        BG.execute(() -> {
            // 접속할 때마다 새 키가 필요하다. 세션이 살아 있으면 페이지만 다시 받고, 만료됐으면 로그인부터.
            if (webSess == null || !Api.refreshKey(webSess, id))
                webSess = Api.webLogin(id, auth, Prefs.get(this, "email"), Prefs.get(this, "name"), Prefs.get(this, "site"), term);
            final Api.WebSession ws = webSess;
            runOnUiThread(() -> {
                wsConnecting = false;
                if (!running) return;
                if (ws == null || ws.wsSuffix == null) { scheduleWsRetry(); return; }
                live.connect(id, ws, dv, new Live.Listener() {
                    @Override
                    public void onValues(org.json.JSONObject j) {
                        runOnUiThread(() -> showLive(j));
                    }

                    @Override
                    public void onState(boolean connected, String why) {
                        runOnUiThread(() -> {
                            if (connected) { if (lastWsWatt == 0) upd.setText("연결됨"); return; }
                            upd.setText("다시 연결 중…");
                            if (running) scheduleWsRetry();
                        });
                    }
                });
            });
        });
    }

    private void scheduleWsRetry() {
        wsFails++;
        // 세 번 연속 실패하면 웹 로그인부터 다시 한다.
        if (wsFails >= 3) webSess = null;
        int[] waits = {5, 15, 30, 60, 120};
        int sec = waits[Math.min(wsFails - 1, waits.length - 1)];
        L.d("웹소켓 " + sec + "초 뒤 다시 시도");
        h.postDelayed(wsRetry, sec * 1000L);
    }

    /** AIPM 화면과 같은 자릿수: W는 10 미만이면 소수 1자리, kWh는 10 미만이면 소수 2자리. */
    private static String fmtWatt(String v) {
        try {
            double d = Double.parseDouble(v);
            return String.format(java.util.Locale.US, d < 10 ? "%.1f" : "%.0f", d);
        } catch (Exception e) { return v; }
    }

    private static String fmtKwh(String v) {
        try {
            double d = Double.parseDouble(v);
            return String.format(java.util.Locale.US, d < 10 ? "%.2f" : d < 100 ? "%.1f" : "%.0f", d);
        } catch (Exception e) { return v; }
    }

    private void setWatt(String w) {
        String x = fmtWatt(w);
        SpannableString sp = new SpannableString(x + " W");
        sp.setSpan(new RelativeSizeSpan(0.4f), x.length(), sp.length(), 0);
        watt.setText(sp);
    }

    private static String opt(org.json.JSONObject j, String k) {
        return j.has(k) && !j.isNull(k) ? j.optString(k) : null;
    }

    /** 웹소켓으로 받은 값 표시 (원본 제품 목록 화면과 같은 항목). */
    private void showLive(org.json.JSONObject j) {
        if (isFinishing() || isDestroyed()) return;
        if (lastWsWatt == 0 && isError(msg.getText().toString())) say("");
        wsFails = 0;
        lastWsWatt = System.currentTimeMillis();
        String w = opt(j, "value_watt"), wh = opt(j, "value_watth"), t = opt(j, "value_product_temp"),
                p = opt(j, "value_power"), cs = opt(j, "conn_status");
        if (w != null) { setWatt(w); onLiveWatt(w); }
        if (wh != null) energy.setText("사용량  " + fmtKwh(wh) + " kWh");
        if (t != null) temp.setText("내부온도  " + f1(t) + " ℃");
        if (p != null) {
            boolean on = "true".equalsIgnoreCase(p) || "1".equals(p) || "on".equalsIgnoreCase(p);
            setPowerUi(on);
        }
        upd.setText(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + " 실시간");
        StringBuilder line = new StringBuilder("실시간");
        if (p != null) line.append(" 전원=").append(p);
        if (w != null) line.append(" W=").append(w);
        if (wh != null) line.append(" kWh=").append(wh);
        if (t != null) line.append(" ℃=").append(t);
        if (cs != null && !"1".equals(cs)) line.append(" 연결상태=").append(cs);
        if (!line.toString().equals(lastShown)) { L.d(line.toString()); lastShown = line.toString(); }
    }

    private String term() {
        return android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
    }

    /** 서버에 저장된 값(온도·전원 등)을 조회한다. AIPM 처럼 장치에 보고 요청은 보내지 않는다. */
    private void tick() {
        if (busy) return;
        if (!Prefs.loggedIn(this) || Prefs.get(this, "dev").isEmpty()) return;
        // 웹소켓이 연결돼 있으면 원본처럼 따로 조회하지 않는다 (끊겼을 때만 대신 조회).
        if (live.isOpen() && lastWsWatt > 0) {
            if (running) h.postDelayed(loop, FALLBACK_SEC * 1000L);
            return;
        }
        busy = true;
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dv = Prefs.get(this, "dev");
        final String term = term();
        final long t0 = System.currentTimeMillis();
        BG.execute(() -> {
            Api.verbose = false;
            final Api.Res r = Api.readValues(id, auth, term, dv, false);
            Api.verbose = true;
            final Api.Values vals = r.ok() ? Api.parseValues(r.body) : null;
            runOnUiThread(() -> {
                busy = false;
                if (isFinishing() || isDestroyed()) return;
                if (vals == null) say(fail(r)); else showValues(vals);
                if (running) {
                    long wait = Math.max(300, FALLBACK_SEC * 1000L - (System.currentTimeMillis() - t0));
                    h.postDelayed(loop, wait);
                }
            });
        });
    }

    private static String f1(String v) {
        try { return String.format(java.util.Locale.US, "%.1f", Double.parseDouble(v)); } catch (Exception e) { return v; }
    }

    private void showValues(Api.Values v) {
        String w = v.watt, t = v.temp, e = v.energy, s = v.power;
        if (s != null) {
            boolean on = "true".equals(s);
            setPowerUi(on);
        }
        boolean wsFresh = System.currentTimeMillis() - lastWsWatt < 60000;
        if (w != null && !wsFresh) setWatt(w);
        if (t != null) temp.setText("내부온도  " + f1(t) + " ℃");
        if (e != null && !wsFresh) energy.setText("누적  " + fmtKwh(e) + " kWh");
        if (!live.isOpen()) upd.setText(android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis()) + " (연결 끊김)");
        if (isError(msg.getText().toString())) say("");
        // 값이 바뀔 때만 로그에 남긴다.
        String line = "전원=" + s + " W=" + w + " ℃=" + t + " 누적=" + (e == null ? null : fmtKwh(e));
        if (!line.equals(lastShown)) { L.d("값 " + line); lastShown = line; }
    }

    private void hideKb() {
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        im.hideSoftInputFromWindow(dev.getWindowToken(), 0);
    }

    private final Runnable hideMsg = () -> say("");

    private static boolean isError(String s) {
        return s.contains("실패") || s.contains("못") || s.contains("오류") || s.contains("거부") || s.contains("없어요") || s.contains("만료");
    }

    /**
     * 안내 띠 표시. 빈 문자열이면 숨긴다.
     * 오류는 빨간 글씨로 다음 안내까지 유지, 진행 중(…)은 끝날 때까지, 그 외 완료 안내는 4초 뒤 사라진다.
     */
    private void say(String s) {
        h.removeCallbacks(hideMsg);
        if (s == null || s.isEmpty()) { msg.setText(""); msg.setVisibility(View.GONE); return; }
        boolean err = isError(s), busyMsg = s.endsWith("…");
        msg.setText(s);
        msg.setTextColor(err ? 0xFFE5484D : cSub);
        msg.setVisibility(View.VISIBLE);
        if (!err && !busyMsg) h.postDelayed(hideMsg, 4000);
        L.d("안내: " + s);
    }

    // ───────── 로그 ─────────

    private void copyLog() {
        String t = "DawonPlug v" + ver() + " / Android " + Build.VERSION.RELEASE + " / " + Build.MODEL
                + "\n로그인 값: " + (Prefs.loggedIn(this) ? "있음" : "없음")
                + ", 기기: " + (Prefs.get(this, "dev").isEmpty() ? "없음" : Prefs.get(this, "dev"))
                + ", 실시간: " + (live.isOpen() ? "연결됨" : "끊김")
                + "\n화면: " + msg.getText()
                + "\n──── 로그 ────\n" + L.dump();
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("log", t));
        toast("로그를 복사했어요");
    }

    // ───────── 카드 순서 ─────────

    /** 저장된 순서. 빠진 카드(새로 생긴 카드)는 기본 순서대로 뒤에 붙인다. */
    private ArrayList<String> loadOrder() {
        ArrayList<String> o = new ArrayList<>();
        for (String k : Prefs.get(this, "order").split(",")) if (CARD_NAMES.containsKey(k) && !o.contains(k)) o.add(k);
        for (String k : ORDER_DEFAULT) if (!o.contains(k)) o.add(k);
        return o;
    }

    private void applyOrder(ArrayList<String> order) {
        for (View v : cards.values()) cardRoot.removeView(v);
        for (String k : order) {
            View v = cards.get(k);
            if (v != null) cardRoot.addView(v);
        }
    }

    /** 순서 편집 창: 카드마다 ▲▼ 로 옮기고 저장한다. */
    private void editOrder() {
        final ArrayList<String> order = loadOrder();
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(8), dp(20), 0);
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(4), 0, dp(4));
                row.addView(tv(CARD_NAMES.get(order.get(i)), 16, cText, false), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                TextView up = pill("▲", cFill, i == 0 ? cSub : cText, v -> {
                    if (idx > 0) { java.util.Collections.swap(order, idx, idx - 1); render[0].run(); }
                });
                TextView down = pill("▼", cFill, i == order.size() - 1 ? cSub : cText, v -> {
                    if (idx < order.size() - 1) { java.util.Collections.swap(order, idx, idx + 1); render[0].run(); }
                });
                for (TextView b : new TextView[]{up, down}) { b.setMinHeight(dp(40)); b.setMinWidth(dp(52)); }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = dp(6);
                row.addView(up, lp);
                row.addView(down, lp);
                list.addView(row);
            }
        };
        render[0].run();
        ScrollView sc = new ScrollView(this);
        sc.addView(list);
        new AlertDialog.Builder(this).setTitle("카드 순서").setView(sc)
                .setPositiveButton("저장", (d, w) -> {
                    Prefs.put(this, "order", android.text.TextUtils.join(",", order));
                    applyOrder(order);
                    L.d("카드 순서 변경");
                })
                .setNeutralButton("기본 순서", (d, w) -> {
                    Prefs.put(this, "order", "");
                    applyOrder(loadOrder());
                })
                .setNegativeButton("취소", null).show();
    }

    // ───────── 구간 사용량 측정 ─────────

    private boolean measuring() { return !Prefs.get(this, "m_t0").isEmpty(); }

    private static double num(String v) {
        try { return Double.parseDouble(v); } catch (Exception e) { return -1; }
    }

    /** Wh 표시: 1 kWh 미만은 Wh, 그 이상은 kWh. */
    private static String fmtWh(double wh) {
        if (wh < 0) return "— Wh";
        if (wh >= 1000) return String.format(java.util.Locale.US, "%.2f kWh", wh / 1000);
        return String.format(java.util.Locale.US, wh < 10 ? "%.1f Wh" : "%.0f Wh", wh);
    }

    private static String fmtDur(long ms) {
        long s = ms / 1000, hh = s / 3600, mm = (s % 3600) / 60, ss = s % 60;
        return hh > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", hh, mm, ss) : String.format(java.util.Locale.US, "%d:%02d", mm, ss);
    }

    private void paintMeasure() {
        boolean on = measuring();
        mBtn.setText(on ? "측정 종료" : "측정 시작");
        mBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(on ? 0xFFE5484D : ACCENT, 100), null));
        mLast.setText(Prefs.get(this, "m_last"));
        if (!on) { mUsage.setText(Prefs.get(this, "m_last").isEmpty() ? "— Wh" : Prefs.get(this, "m_lastwh")); mInfo.setText(""); }
    }

    /** 실시간 W 를 받을 때마다, 직전 W 가 유지된 시간만큼 적분한다 (측정 중이고 앱이 보일 때만). */
    private void onLiveWatt(String w) {
        if (!measuring()) return;
        double v = num(w);
        if (v < 0) return;
        flushInteg();
        mLastW = v;
        mLastWAt = System.currentTimeMillis();
        double max = num(Prefs.get(this, "m_max"));
        if (v > max) Prefs.put(this, "m_max", String.valueOf(v));
    }

    private void flushInteg() {
        if (mLastW >= 0) {
            long now = System.currentTimeMillis();
            mIntegWh += mLastW * (now - mLastWAt) / 3600000.0;
            mLastWAt = now;
        }
    }

    /** 지금까지 사용량 추정 (Wh): 누적값 차이 + 그 뒤 적분 + 진행 중인 구간. */
    private double currentWh() {
        double e0 = num(Prefs.get(this, "m_e0"));
        double base = mCounter >= 0 && e0 >= 0 ? Math.max(0, (mCounter - e0) * 1000) : 0;
        double partial = mLastW >= 0 ? mLastW * (System.currentTimeMillis() - mLastWAt) / 3600000.0 : 0;
        return base + mIntegWh + partial;
    }

    private void measureTick() {
        if (!measuring() || !resumed) return;
        long t0 = Long.parseLong(Prefs.get(this, "m_t0"));
        long el = System.currentTimeMillis() - t0;
        double wh = currentWh();
        mUsage.setText(fmtWh(wh));
        double avg = el > 0 ? wh / (el / 3600000.0) : 0;
        double max = num(Prefs.get(this, "m_max"));
        mInfo.setText("경과 " + fmtDur(el) + "\n평균 " + fmtWatt(String.valueOf(avg)) + " W"
                + (max > 0 ? "\n최대 " + fmtWatt(String.valueOf(max)) + " W" : ""));
        h.postDelayed(mTicker, 1000);
    }

    /** 측정 중에는 1분마다 플러그 누적값을 받아 기준을 맞춘다 (실시간 적분의 오차를 줄임). */
    private void pollCounter() {
        if (!measuring() || !resumed) return;
        readCounter(v -> {
            if (v >= 0 && v != mCounter) {
                flushInteg();
                mCounter = v;
                mIntegWh = 0;
            }
            h.postDelayed(mCounterPoll, 60000);
        });
    }

    private interface CounterCb { void got(double kwh); }

    /** 서버에 저장된 플러그 누적 전력량(kWh)을 한 번 조회한다. 실패하면 -1. */
    private void readCounter(CounterCb cb) {
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dv = Prefs.get(this, "dev");
        final String term = term();
        BG.execute(() -> {
            Api.Res r = Api.readValues(id, auth, term, dv, false);
            double v = r.ok() ? num(Api.parseValues(r.body).energy) : -1;
            runOnUiThread(() -> cb.got(v));
        });
    }

    private void toggleMeasure() {
        if (!ready()) return;
        if (!measuring()) {
            say("측정 시작하는 중…");
            readCounter(v -> {
                if (v < 0) { say("누적 전력량을 받지 못해 시작하지 못했어요"); return; }
                Prefs.put(this, "m_t0", String.valueOf(System.currentTimeMillis()));
                Prefs.put(this, "m_e0", String.valueOf(v));
                Prefs.put(this, "m_max", "0");
                mCounter = v;
                mIntegWh = 0;
                mLastW = -1;
                String cur = watt.getText().toString().replace(" W", "").trim();
                if (num(cur) >= 0) { mLastW = num(cur); mLastWAt = System.currentTimeMillis(); }
                L.d("구간 측정 시작 (누적 " + v + " kWh)");
                say("측정을 시작했어요");
                paintMeasure();
                h.removeCallbacks(mTicker);
                h.post(mTicker);
                h.postDelayed(mCounterPoll, 60000);
            });
        } else {
            say("측정 끝내는 중…");
            flushInteg();
            final double est = currentWh();
            readCounter(v -> {
                long t0 = Long.parseLong(Prefs.get(this, "m_t0"));
                long t1 = System.currentTimeMillis();
                double e0 = num(Prefs.get(this, "m_e0"));
                double exact = v >= 0 && e0 >= 0 ? (v - e0) * 1000 : -1;
                // 플러그 누적값은 보고 주기 때문에 늦게 반영될 수 있어, 아직 안 올랐으면 실시간 추정값을 쓴다.
                boolean useExact = exact > 0 || (exact == 0 && est < 1);
                double wh = useExact ? exact : est;
                double hours = (t1 - t0) / 3600000.0;
                double max = num(Prefs.get(this, "m_max"));
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.KOREA);
                String last = "지난 측정  " + f.format(new java.util.Date(t0)) + " ~ " + f.format(new java.util.Date(t1))
                        + " (" + fmtDur(t1 - t0) + ")\n" + fmtWh(wh) + (useExact ? " (플러그 계량)" : " (실시간 추정)")
                        + " · 평균 " + fmtWatt(String.valueOf(hours > 0 ? wh / hours : 0)) + " W"
                        + (max > 0 ? " · 최대 " + fmtWatt(String.valueOf(max)) + " W" : "");
                Prefs.put(this, "m_last", last);
                Prefs.put(this, "m_lastwh", fmtWh(wh));
                Prefs.put(this, "m_t0", "");
                Prefs.put(this, "m_e0", "");
                h.removeCallbacks(mTicker);
                h.removeCallbacks(mCounterPoll);
                mLastW = -1;
                mIntegWh = 0;
                L.d("구간 측정 끝: " + fmtWh(wh) + (useExact ? " 계량" : " 추정") + ", 추정 " + fmtWh(est));
                say("측정을 끝냈어요");
                paintMeasure();
            });
        }
    }

    // ───────── 사용량 그래프 ─────────

    private void paintChartTabs() {
        chartDivLabel.setText("FEE".equals(chartDiv) ? "요금" : "전력");
        for (int i = 0; i < 4; i++) {
            boolean sel = TGTS[i].equals(chartTgt);
            tgtBtn[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), round(sel ? ACCENT : cFill, 100), null));
            tgtBtn[i].setTextColor(sel ? 0xFFFFFFFF : cText);
        }
    }

    /** 원본 상세 화면과 같은 요청으로 그래프 데이터를 받아 그린다. 세션이 만료됐으면 한 번 다시 로그인한다. */
    private void loadChart() {
        if (chartLoading || !Prefs.loggedIn(this) || Prefs.get(this, "dev").isEmpty()) return;
        final String ck = chartDiv + "|" + chartTgt;
        Long at = chartAt.get(ck);
        if (at != null && System.currentTimeMillis() - at < 60000 && chartCache.get(ck) != null) {
            showChart(chartTgt, chartCache.get(ck));
            return;
        }
        chartLoading = true;
        chartEmpty.setText("불러오는 중…");
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth"), dv = Prefs.get(this, "dev");
        final String tgt = chartTgt, div = chartDiv, term = term();
        BG.execute(() -> {
            if (webSess == null) webSess = Api.webLogin(id, auth, Prefs.get(this, "email"), Prefs.get(this, "name"), Prefs.get(this, "site"), term);
            Api.Chart c = Api.chart(webSess, dv, tgt, div);
            if (c == null) {
                webSess = Api.webLogin(id, auth, Prefs.get(this, "email"), Prefs.get(this, "name"), Prefs.get(this, "site"), term);
                c = Api.chart(webSess, dv, tgt, div);
            }
            final Api.Chart res = c;
            runOnUiThread(() -> {
                chartLoading = false;
                if (isFinishing() || isDestroyed()) return;
                if (!tgt.equals(chartTgt) || !div.equals(chartDiv)) { loadChart(); return; }
                if (res == null) { chartEmpty.setText("그래프를 불러오지 못했어요"); return; }
                chartCache.put(div + "|" + tgt, res);
                chartAt.put(div + "|" + tgt, System.currentTimeMillis());
                showChart(tgt, res);
            });
        });
    }

    /** x축 글자는 원본과 같다: hour → 시:분, day → 월-일(일 빨강, 토 파랑), month → 월, year → 연도. */
    /** 서버에서 받은 전원 상태를 표시하고 스위치를 맞춘다 (요청은 보내지 않음). */
    private void setPowerUi(boolean on) {
        state.setText(on ? "켜짐" : "꺼짐");
        state.setTextColor(on ? ACCENT : cSub);
        if (powerSw.isChecked() != on) {
            syncingPower = true;
            powerSw.setChecked(on);
            syncingPower = false;
        }
    }

    private void showChart(String tgt, Api.Chart c) {
        int n = c.n.length;
        String[] lab = new String[n];
        int[] col = new int[n];
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int i = 0; i < n; i++) {
            String v = c.n[i];
            if ("hour".equals(tgt)) lab[i] = v.length() >= 16 ? v.substring(11, 16) : v;
            else if ("day".equals(tgt)) {
                lab[i] = v.length() >= 10 ? v.substring(5, 10) : v;
                try {
                    cal.setTime(df.parse(v));
                    int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
                    col[i] = dow == java.util.Calendar.SUNDAY ? 0xFFE53935 : dow == java.util.Calendar.SATURDAY ? 0xFF3E7BFF : 0;
                } catch (Exception ignored) { }
            } else if ("month".equals(tgt)) lab[i] = v.length() >= 7 ? v.substring(5, 7) : v;
            else lab[i] = v;
        }
        String unit = "Won".equals(c.unit) ? "원" : c.unit;
        chartUnit.setText(("month".equals(tgt) && c.old != null ? "━ 현재 ┅ 전년   " : "") + "단위 : " + unit);
        chartEmpty.setText(n == 0 ? "데이터가 없어요" : "");
        chart.setData(lab, col, c.sv, "month".equals(tgt) ? c.old : null);
        // 원본처럼 최근 값이 보이도록 오른쪽 끝으로 이동
        chartScroll.post(() -> chartScroll.fullScroll(View.FOCUS_RIGHT));
    }

    // ───────── 제어 ─────────

    private boolean ready() {
        if (!Prefs.loggedIn(this)) { say("로그인 값이 없어요"); return false; }
        if (Prefs.get(this, "dev").isEmpty()) { say("기기를 먼저 정하세요"); return false; }
        return true;
    }

    private void power(boolean on) {
        if (!ready()) { setPowerUi(!on); return; }
        final boolean v = Prefs.flag(this, "inv") ? !on : on;
        L.d((on ? "켜기" : "끄기") + " 요청");
        BG.execute(() -> {
            Api.Res r = Api.setPower(Prefs.get(this, "id"), Prefs.get(this, "auth"), Prefs.get(this, "dev"), v);
            runOnUiThread(() -> {
                if (r.ok()) { say(""); h.postDelayed(this::startLive, 1500); }
                else { say(fail(r)); setPowerUi(!on); }
            });
        });
    }

    // ───────── 기기 불러오기 ─────────

    private void saveDev(String id, String name) {
        if (id.isEmpty()) { say("기기 ID가 비어 있어요"); return; }
        Prefs.put(this, "dev", id);
        Prefs.put(this, "devname", name == null ? "" : name);
        dev.setText(id);
        L.d("기기 저장 " + id);
        updateLogin();
        say("기기를 저장했어요");
        chartCache.clear();
        chartAt.clear();
        live.close();
        startLive();
    }

    /**
     * 기기 목록을 서버에서 찾는다. 순서:
     * 1) widget/get 에 빈 목록 → 2) AIPM 저장소(루트)에 있는 기기 ID → 3) AIPM 과 같은 웹 로그인 후 제품 목록 페이지.
     */
    private void loadDevices() {
        if (!Prefs.loggedIn(this)) { say("로그인 값이 없어요"); return; }
        say("기기 목록 찾는 중…");
        final String id = Prefs.get(this, "id"), auth = Prefs.get(this, "auth");
        final String term = term();
        BG.execute(() -> {
            // 원본 제품 목록과 같은 device_list.opi 로 기기 목록을 받는다.
            if (webSess == null || !Api.refreshKey(webSess, id))
                webSess = Api.webLogin(id, auth, Prefs.get(this, "email"), Prefs.get(this, "name"), Prefs.get(this, "site"), term);
            LinkedHashMap<String, String> list = Api.devicesByWeb(webSess);
            final LinkedHashMap<String, String> res = list;
            runOnUiThread(() -> {
                if (res.isEmpty()) { say("서버에서 기기를 찾지 못했어요. 기기 ID를 직접 입력하세요"); return; }
                if (res.size() == 1) {
                    Map.Entry<String, String> e = res.entrySet().iterator().next();
                    saveDev(e.getKey(), e.getValue());
                    return;
                }
                final ArrayList<String> keys = new ArrayList<>(res.keySet());
                String[] labels = new String[keys.size()];
                for (int i = 0; i < keys.size(); i++) {
                    String n = res.get(keys.get(i));
                    labels[i] = (n == null || n.isEmpty() ? "" : n + "\n") + keys.get(i);
                }
                say("");
                new AlertDialog.Builder(this).setTitle("기기 선택")
                        .setItems(labels, (d, w) -> saveDev(keys.get(w), res.get(keys.get(w))))
                        .setNegativeButton("취소", null).show();
            });
        });
    }

    // ───────── 로그인 값: 내보내기 / 불러오기 ─────────

    private void exportLogin() {
        if (!Prefs.loggedIn(this)) { say("내보낼 로그인 값이 없어요"); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "dawonplug_login.json");
        startActivityForResult(i, REQ_EXPORT);
    }

    private void importFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        if (req == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                JSONObject j = new JSONObject()
                        .put("app", "DawonPlug").put("v", 1)
                        .put("user_id", Prefs.get(this, "id")).put("sso_token", Prefs.get(this, "auth"))
                        .put("email", Prefs.get(this, "email")).put("name", Prefs.get(this, "name"))
                        .put("site", Prefs.get(this, "site"))
                        .put("device_id", Prefs.get(this, "dev")).put("device_name", Prefs.get(this, "devname"));
                os.write(j.toString(2).getBytes(StandardCharsets.UTF_8));
                L.d("로그인 값 내보내기 성공");
                say("내보냈어요. 파일을 안전하게 보관하세요");
            } catch (Exception e) {
                say("내보내기 실패 (" + e.getClass().getSimpleName() + ")");
            }
        } else if (req == REQ_IMPORT) {
            try (InputStream is = getContentResolver().openInputStream(u)) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = is.read(b)) > 0 && bo.size() < 65536) bo.write(b, 0, n);
                JSONObject j = new JSONObject(bo.toString("UTF-8"));
                String id = j.optString("user_id", ""), auth = j.optString("sso_token", "");
                if (id.isEmpty() || auth.isEmpty()) { say("파일에 로그인 값이 없어요"); return; }
                Prefs.put(this, "id", id);
                Prefs.put(this, "auth", auth);
                Prefs.put(this, "email", j.optString("email", ""));
                Prefs.put(this, "name", j.optString("name", ""));
                Prefs.put(this, "site", j.optString("site", ""));
                String d = j.optString("device_id", "");
                if (!d.isEmpty()) { Prefs.put(this, "dev", d); Prefs.put(this, "devname", j.optString("device_name", "")); dev.setText(d); }
                webSess = null;
                live.close();
                L.d("로그인 값 불러오기 성공" + (d.isEmpty() ? "" : " (기기 포함)"));
                updateLogin();
                say("불러왔어요");
                startLive();
            } catch (Exception e) {
                say("불러오기 실패: 올바른 파일이 아니에요 (" + e.getClass().getSimpleName() + ")");
            }
        }
    }

    // ───────── 루트로 AIPM 로그인 값 가져오기 ─────────

    private static String[] su(String cmd) throws Exception {
        return suArgs(new String[]{"su", "-c", cmd});
    }

    /** 앱에서 실행한 su 는 다른 앱 폴더가 안 보이는 마운트 영역에서 돌기 때문에, 전체 마운트 영역으로 들어가는 방법을 차례로 시도한다. */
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
            try (InputStream is = p.getErrorStream()) {
                byte[] b = new byte[2048];
                int n;
                while ((n = is.read(b)) > 0) err.write(b, 0, n);
            } catch (Exception ignored) { }
        });
        t.start();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (InputStream is = p.getInputStream()) {
            byte[] b = new byte[4096];
            int n;
            while ((n = is.read(b)) > 0) out.write(b, 0, n);
        }
        int code = p.waitFor();
        t.join(1000);
        return new String[]{String.valueOf(code), out.toString("UTF-8"), err.toString("UTF-8")};
    }

    private String aipmPath = "";

    /** AIPM 저장소(heritPreference.xml) 내용. 루트 거부·파일 없음이면 null. 내용은 로그에 남기지 않는다. */
    private String readAipmPrefs() throws Exception {
        String[] r1 = su("id");
        if (!"0".equals(r1[0]) || !r1[1].contains("uid=0")) { L.d("루트 거부 (코드 " + r1[0] + ")"); return null; }
        String[] f = suGlobal("ls /data/user/*/*/shared_prefs/heritPreference.xml /data/data/*/shared_prefs/heritPreference.xml 2>/dev/null");
        String path = "";
        for (String line : f[1].split("\\n")) {
            line = line.trim();
            if (line.isEmpty() || line.contains("com.bon.dawonplug")) continue;
            if (path.isEmpty() || line.startsWith("/data/user/0/") || line.startsWith("/data/data/")) path = line;
        }
        aipmPath = path;
        if (path.isEmpty()) { L.d("AIPM 저장소 없음"); return null; }
        String[] r2 = suGlobal("cat " + path);
        L.d("AIPM 저장소 읽기 코드 " + r2[0] + ", " + r2[1].length() + "자");
        return "0".equals(r2[0]) ? r2[1] : null;
    }

    private void importFromAipm() {
        say("가져오는 중… (루트 허용 창이 뜨면 허용)");
        BG.execute(() -> {
            String result;
            try {
                String xml = readAipmPrefs();
                if (xml == null) {
                    if (aipmPath.isEmpty()) {
                        String[] r3 = su("pm list packages --user all 2>/dev/null | grep -iE 'aipm|dawon'");
                        result = "AIPM 저장소를 찾지 못했어요. 루트 허용과 AIPM 설치를 확인하세요\n관련 패키지: "
                                + (r3[1].trim().isEmpty() ? "없음" : r3[1].trim().replace("package:", "").replace('\n', ' '));
                    } else result = "AIPM 저장소를 읽지 못했어요 (루트 허용을 확인하세요)";
                } else {
                    String id = pick(xml, "sId"), auth = pick(xml, "sAuth");
                    if (id.isEmpty() || auth.isEmpty()) {
                        result = "AIPM에 로그인 값이 없어요. AIPM에서 먼저 로그인하세요";
                    } else {
                        Prefs.put(this, "id", id);
                        Prefs.put(this, "auth", auth);
                        Prefs.put(this, "email", pick(xml, "sEmail"));
                        Prefs.put(this, "name", pick(xml, "sName"));
                        Prefs.put(this, "site", pick(xml, "sSite"));
                        L.d("AIPM 로그인 값 가져옴");
                        webSess = null;
                        result = "가져왔어요";
                    }
                }
            } catch (Exception e) {
                result = "su 실행 실패 (" + e.getClass().getSimpleName() + "). 루트(KernelSU)가 켜져 있는지 확인하세요";
            }
            final String m = result;
            runOnUiThread(() -> {
                say(m);
                updateLogin();
                if (Prefs.loggedIn(this) && Prefs.get(this, "dev").isEmpty()) loadDevices();
                else startLive();
            });
        });
    }

    private static String pick(String xml, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<string name=\"" + key + "\">([^<]*)</string>").matcher(xml);
        if (!m.find()) return "";
        return m.group(1).trim().replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&");
    }

    private String fail(Api.Res r) {
        if (r.code == 401 || r.code == 403) return "로그인 값이 거부됐어요. AIPM에서 다시 로그인한 뒤 가져오세요";
        if (r.code > 0) return "서버 응답 오류 (" + r.code + ")";
        return "연결 실패 (" + r.err + ")";
    }
}
