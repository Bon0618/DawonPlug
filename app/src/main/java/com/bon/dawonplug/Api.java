package com.bon.dawonplug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 다원 클라우드 API (AIPM 앱 위젯이 쓰는 것과 같은 요청).
 * 요청·응답 원문은 어디에도 기록하지 않는다. 연결은 닫지 않고 시스템 연결 풀에 돌려줘 재사용(keep-alive)한다.
 */
final class Api {
    private static final String BASE = "https://dwapi.dawonai.com:18443";
    private static final String WEB = "https://dawonai.com";
    private static final String P_SET = "/api/v1/devices/control/set?target=mqtt";
    private static final String P_CHECK = "/api/v1/devices/control/check";
    private static final String P_WIDGET = "/api/v1/devices/widget/get";
    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36";
    private static final Pattern META = Pattern.compile("\"(result|reason|message|error|status)\"\\s*:\\s*\"([^\"]{0,60})\"");
    static final Pattern DEV_ID = Pattern.compile("DAWONDNS-[A-Za-z0-9_]+-[0-9A-Za-z]+");
    private static final String[] PATHS = {"/100/0/4", "/100/0/11", "/100/0/21", "/100/0/31"};

    /** 실시간 갱신처럼 자주 부르는 요청은 성공 시 로그를 남기지 않는다. */
    static volatile boolean verbose = true;

    private Api() { }

    static final class Res {
        int code = -1;
        String body = "";
        String err = "";
        boolean ok() { return code >= 200 && code < 300; }
    }

    /** 측정값. 없는 값은 null. 4=내부온도(℃), 11=현재 전력(W), 21=누적값(단위 미확인), 31=전원. */
    static final class Values {
        String temp, watt, energy, power;
        boolean any() { return temp != null || watt != null || energy != null || power != null; }
    }

    private static Res fail(Exception e) {
        Res r = new Res();
        r.err = e.getClass().getSimpleName();
        return r;
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        try (InputStream in = is) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }

    private static Res post(String path, JSONObject json) {
        Res r = new Res();
        long t0 = System.currentTimeMillis();
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-HIT-Version", "1.0");
            byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream()) { os.write(data); }
            r.code = c.getResponseCode();
            r.body = readAll(r.code >= 400 ? c.getErrorStream() : c.getInputStream());
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName();
        }
        if (!r.ok() || verbose) {
            String p = path.substring(path.lastIndexOf("devices/") + 8);
            L.d("API " + p + " → " + (r.code > 0 ? r.code : r.err) + " " + r.body.length() + "B "
                    + (System.currentTimeMillis() - t0) + "ms" + (r.ok() ? "" : " " + meta(r.body)));
        }
        return r;
    }

    /** 오류 응답에서 짧은 result/reason/message 문구만 뽑는다 (계정 값 제외). */
    private static String meta(String body) {
        StringBuilder b = new StringBuilder();
        Matcher m = META.matcher(body);
        while (m.find() && b.length() < 160) b.append(m.group(1)).append('=').append(m.group(2)).append(' ');
        return b.toString().trim();
    }

    private static JSONObject account(String id, String auth) throws Exception {
        return new JSONObject().put("user_id", id).put("sso_token", auth);
    }

    /** 켜기/끄기. AIPM 위젯의 toggleOnOff 와 같은 본문. */
    static Res setPower(String id, String auth, String dev, boolean on) {
        try {
            JSONObject item = new JSONObject().put("n", "/100/0/31").put("sv", on ? "true" : "false");
            JSONObject msg = new JSONObject().put("e", new JSONArray().put(item)).put("o", "e");
            JSONObject d = new JSONObject().put("device_id", dev).put("msg", msg);
            return post(P_SET, new JSONObject().put("account", account(id, auth)).put("devices", new JSONArray().put(d)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /**
     * 장치 값 읽기 (AIPM 등록 확인과 같은 형식: o="r").
     * viaSet=true 이면 장치에 보고를 요청(control/set)하고, false 이면 서버에 저장된 값을 조회(control/check)한다.
     */
    static Res readValues(String id, String auth, String term, String dev, boolean viaSet) {
        try {
            JSONArray e = new JSONArray();
            for (String n : PATHS) e.put(new JSONObject().put("n", n));
            JSONObject d = new JSONObject().put("device_id", dev).put("msg", new JSONObject().put("o", "r").put("e", e));
            JSONObject acc = account(id, auth).put("terminal_id", term == null ? "" : term);
            return post(viaSet ? P_SET : P_CHECK, new JSONObject().put("account", acc).put("devices", new JSONArray().put(d)));
        } catch (Exception ex) {
            return fail(ex);
        }
    }

    /** 응답에서 n/sv 쌍만 찾아 측정값으로 만든다 (한 번만 파싱). */
    static Values parseValues(String body) {
        Values v = new Values();
        try { collect(new org.json.JSONTokener(body).nextValue(), v, 0); } catch (Exception ignored) { }
        return v;
    }

    private static void collect(Object o, Values v, int depth) {
        if (depth > 8) return;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String n = j.optString("n", null);
            if (n != null) {
                String s = j.has("sv") ? j.optString("sv") : j.optString("v", null);
                if (s != null) {
                    switch (n) {
                        case "/100/0/4": v.temp = s; break;
                        case "/100/0/11": v.watt = s; break;
                        case "/100/0/21": v.energy = s; break;
                        case "/100/0/31": v.power = s; break;
                        default: break;
                    }
                }
            }
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) collect(j.opt(names.optString(i)), v, depth + 1);
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length() && i < 20; i++) collect(a.opt(i), v, depth + 1);
        }
    }

    /** 계정 기기 목록 (deviceId → 표시 이름). devs 가 빈 문자열이면 전체가 오는지 시도한다. */
    static LinkedHashMap<String, String> devicesByWidget(String id, String auth, String devs) {
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        try {
            Res r = post(P_WIDGET, new JSONObject().put("account", account(id, auth)).put("devices", devs));
            if (r.ok()) {
                JSONArray a = new JSONObject(r.body).optJSONArray("result");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject d = a.optJSONObject(i);
                    String did = d == null ? "" : d.optString("deviceId", "");
                    if (!did.isEmpty()) out.put(did, d.optString("displayName", ""));
                }
            }
        } catch (Exception ignored) { }
        L.d("기기 목록(widget/get" + (devs.isEmpty() ? " 전체" : "") + ") " + out.size() + "개");
        return out;
    }

    /** 웹 로그인 세션. wsSuffix 는 웹소켓 첫 메시지에 들어가는 인증 부분(아이디 뒤에 붙는 값). */
    static final class WebSession {
        CookieManager cm;
        String wsSuffix;
        /** 제품 목록 페이지에 서버가 넣어 둔 그대로의 웹소켓 첫 메시지와 주소 (있으면 이것을 쓴다). */
        String wsMessage, wsUri;
        String origin = "https://dawonai.com";
        /** 로그인 때 받은 기기 목록 응답 (기기 불러오기에 재사용). */
        String deviceList;

        /** 웹소켓 요청에 붙일 쿠키 (브라우저처럼). */
        String cookieHeader() {
            StringBuilder b = new StringBuilder();
            for (HttpCookie h : cm.getCookieStore().getCookies()) b.append(h.getName()).append('=').append(h.getValue()).append("; ");
            return b.toString();
        }
    }

    private static final Pattern WS_MSG = Pattern.compile("var\\s+message\\s*=\\s*\"([^\"]*)\"\\s*\\+\\s*getWsAuth\\(\\s*\"([^\"]*)\"\\s*\\)\\s*\\+\\s*\"([^\"]*)\"");
    private static final Pattern WS_URI = Pattern.compile("wsUri\\s*=\\s*\"(wss://[^\"]+)\"");

    private static final Pattern WS_AUTH = Pattern.compile("function getWsAuth\\(\\s*\\w+\\s*\\)\\s*\\{\\s*return\\s+\\w+\\s*\\+\\s*\"([^\"]*)\"");
    private static final Pattern URL_AUTH = Pattern.compile("auth=([A-Za-z0-9]{8,})");

    /** AIPM 이 앱을 열 때마다 하는 것과 같은 웹 로그인(loginAction) 후, 웹소켓 인증 부분을 받아 온다. 실패하면 null. */
    static WebSession webLogin(String id, String auth, String email, String name, String site, String term) {
        try {
            CookieManager cm = new CookieManager();
            String form = "user_id=" + enc(id) + "&sso_token=" + enc(auth) + "&fcm_token=&terminal_id=" + enc(term)
                    + "&os_type=Android&email=" + enc(email) + "&name=" + enc(name) + "&register=" + enc(site)
                    + "&terminal_name=" + enc(android.os.Build.MODEL);
            String head = http(WEB + "/iot2/member/loginAction.opi", form, cm).trim();
            boolean ok = head.startsWith("Y") || head.equals("T");
            L.d("웹 로그인 " + (ok ? "성공" : "실패 (" + (head.length() > 16 ? head.substring(0, 16) + "…" : head) + ")"));
            if (!ok) return null;
            WebSession ws = new WebSession();
            ws.cm = cm;
            refreshKey(ws, id);
            return ws;
        } catch (Exception e) {
            L.d("웹 로그인 오류 " + e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 웹소켓 인증 키를 새로 받는다 (AIPM 이 화면으로 돌아올 때 페이지를 새로고침하는 것과 같음).
     * 키는 한 번 접속에 쓰이면 다시 쓸 수 없어서, 접속할 때마다 부른다. 세션이 만료됐으면 false.
     * 브라우저와 같은 순서: 제품 목록 화면 → 그 화면의 스크립트 → 인증 붙은 기기 목록.
     */
    static boolean refreshKey(WebSession ws, String id) {
        ws.wsSuffix = null;
        ws.wsMessage = null;
        try {
            String page = http(WEB + "/iot2/product/productList.opi", null, ws.cm);
            String fn = http(WEB + "/iot2/js/functions-dev.opi", null, ws.cm);
            // 페이지에 들어 있는 인증 값은 로그에서 가리도록 등록만 하고, 기록하지 않는다.
            Matcher u = URL_AUTH.matcher(fn);
            String urlAuth = null;
            while (u.find()) { L.addSecret(u.group(1)); if (urlAuth == null) urlAuth = u.group(1); }
            Matcher m = WS_AUTH.matcher(fn);
            if (m.find()) {
                String suf = m.group(1);
                for (String part : suf.split(";")) L.addSecret(part);
                if (suf.replace(";", "").length() >= 8) ws.wsSuffix = suf;
            }
            if (ws.wsSuffix == null) { L.d("웹소켓 인증 키 없음 (세션 만료로 보임)"); return false; }
            ws.deviceList = http(WEB + "/iot2/product/device_list.opi" + (urlAuth != null ? "?auth=" + urlAuth : ""), null, ws.cm);
            Matcher mm = WS_MSG.matcher(page);
            if (!mm.find()) { L.d("화면에서 웹소켓 메시지 형식을 찾지 못함"); return false; }
            String pageId = mm.group(2);
            L.addSecret(pageId);
            if (pageId.indexOf('/') > 2) L.addSecret(pageId.substring(0, pageId.indexOf('/')));
            // 원본 화면은 기기 목록을 받은 뒤 메시지 끝에 ";기기ID" 를 붙여 보낸다.
            StringBuilder devs = new StringBuilder();
            Matcher dm = DEV_ID.matcher(ws.deviceList == null ? "" : ws.deviceList);
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            while (dm.find()) if (seen.add(dm.group())) devs.append(';').append(dm.group());
            ws.wsMessage = mm.group(1) + pageId + ws.wsSuffix + mm.group(3) + devs;
            Matcher mu = WS_URI.matcher(page);
            if (mu.find()) ws.wsUri = mu.group(1);
            L.d("웹소켓 키 새로 받음 (기기 " + seen.size() + "개" + (pageId.equals(id) ? "" : ", 아이디 다름") + ")");
            return true;
        } catch (Exception e) {
            L.d("웹소켓 키 받기 실패 " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** 사용량 그래프 데이터 (원본 상세 화면의 get_chart_data 응답). */
    static final class Chart {
        String unit = "";
        String[] n = new String[0];
        double[] sv = new double[0];
        double[] old;
        double summary;
    }

    /**
     * 원본 상세 화면과 같은 그래프 요청.
     * target: hour / day / month / year, showdiv: POWER(전력) / FEE(요금). 세션이 만료됐으면 null.
     */
    static Chart chart(WebSession ws, String dev, String target, String showdiv) {
        if (ws == null) return null;
        try {
            String form = "device_id=" + enc(dev) + "&resource_uri=" + enc("/100/0/21") + "&target=" + enc(target)
                    + "&type=avg&showdiv=" + enc(showdiv);
            String body = http(WEB + "/iot2/product/get_chart_data.opi", form, ws.cm).trim();
            if (!body.startsWith("{")) { L.d("그래프 응답이 JSON 아님 (세션 만료로 보임)"); return null; }
            JSONObject st = new JSONObject(body).optJSONObject("statistic");
            if (st == null) { L.d("그래프 응답에 statistic 없음"); return null; }
            Chart c = new Chart();
            JSONArray a = st.optJSONArray("stat_info");
            int len = a == null ? 0 : a.length();
            c.n = new String[len];
            c.sv = new double[len];
            for (int i = 0; i < len; i++) {
                JSONObject o = a.optJSONObject(i);
                c.n[i] = o == null ? "" : o.optString("n", "");
                c.sv[i] = o == null ? 0 : o.optDouble("sv", 0);
                if (o != null && c.unit.isEmpty()) c.unit = o.optString("unit", "");
            }
            JSONArray b = st.optJSONArray("stat_info_old");
            if (b != null) {
                c.old = new double[b.length()];
                for (int i = 0; i < b.length(); i++) {
                    JSONObject o = b.optJSONObject(i);
                    c.old[i] = o == null ? 0 : o.optDouble("sv", 0);
                }
            }
            c.summary = st.optDouble("summary_value", 0);
            L.d("그래프 " + target + "/" + showdiv + " " + len + "개, 단위 " + c.unit);
            return c;
        } catch (Exception e) {
            L.d("그래프 받기 실패 " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** 웹 세션으로 계정 기기 목록(device_list.opi)에서 기기 ID를 찾는다. */
    static LinkedHashSet<String> devicesByWeb(WebSession ws) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (ws == null) return out;
        try {
            String list = ws.deviceList != null ? ws.deviceList : http(WEB + "/iot2/product/device_list.opi", null, ws.cm);
            Matcher m = DEV_ID.matcher(list);
            while (m.find()) out.add(m.group());
            L.d("웹 기기 목록 " + out.size() + "개");
        } catch (Exception e) {
            L.d("웹 기기 목록 실패 " + e.getClass().getSimpleName());
        }
        return out;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); }

    private static String http(String u, String form, CookieManager cm) throws Exception {
        URL url = new URL(u);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", UA);
        List<HttpCookie> ck = cm.getCookieStore().get(url.toURI());
        if (!ck.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (HttpCookie h : ck) b.append(h.getName()).append('=').append(h.getValue()).append("; ");
            c.setRequestProperty("Cookie", b.toString());
        }
        if (form != null) {
            byte[] data = form.getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(data.length);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            try (OutputStream os = c.getOutputStream()) { os.write(data); }
        }
        int code = c.getResponseCode();
        cm.put(url.toURI(), c.getHeaderFields());
        L.d("WEB " + url.getPath() + " → " + code);
        return readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
    }
}
