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

    /** 웹 세션: AIPM 이 앱을 열 때마다 하는 것과 같은 loginAction 후 제품 목록 페이지에서 기기 ID를 찾는다. */
    static LinkedHashSet<String> devicesByWeb(String id, String auth, String email, String name, String site, String term, String savedDev) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        try {
            CookieManager cm = new CookieManager();
            String form = "user_id=" + enc(id) + "&sso_token=" + enc(auth) + "&fcm_token=&terminal_id=" + enc(term)
                    + "&os_type=Android&email=" + enc(email) + "&name=" + enc(name) + "&register=" + enc(site)
                    + "&terminal_name=" + enc(android.os.Build.MODEL);
            String head = http(WEB + "/iot2/member/loginAction.opi", form, cm).trim();
            L.d("웹 로그인 응답: " + (head.length() > 12 ? head.substring(0, 12) + "…" : head));
            if (!head.startsWith("Y") && !head.equals("T")) return out;
            String list = http(WEB + "/iot2/product/device_list.opi", null, cm);
            if (list.trim().startsWith("<")) list = http(WEB + "/iot2/product/device_list.opi", "", cm);
            L.d("device_list 응답 " + list.length() + "자, 구조: " + shape(list));
            Matcher m = DEV_ID.matcher(list);
            while (m.find()) out.add(m.group());
            L.d("device_list 기기 " + out.size() + "개");
            if (verbose) {
                String page = http(WEB + "/iot2/product/productList.opi", null, cm);
                logContext(page, "Info\\.opi|Info\\b|goDetail|goDevice|detail|function getUrlAuth|\\+\\s*['\"]\\.opi", 16);
                LinkedHashSet<String> targets = new LinkedHashSet<>(out);
                if (savedDev != null && !savedDev.isEmpty()) targets.add(savedDev);
                for (String did : targets) {
                    String info = "";
                    for (String path : new String[]{"/iot2/aiSmartPlug/aiSmartPlugInfo.opi", "/iot2/smartPlug/aiSmartPlugInfo.opi",
                            "/iot2/product/aiSmartPlug/aiSmartPlugInfo.opi", "/iot2/device/aiSmartPlugInfo.opi", "/iot2/aiSmartPlugInfo.opi"}) {
                        info = http(WEB + path + "?devicesId=" + enc(did), null, cm);
                        if (info.length() > 2000) break;
                    }
                    L.d("상세 페이지 " + info.length() + "자");
                    logEndpoints(info);
                    // 실시간 값 수신 방식(웹소켓) 단서: 주소·연결·구독·메시지 처리 부분 주변만 남긴다.
                    logContext(info, LIVE_RE, 20);
                    for (String js : scripts(info)) {
                        if (js.contains("jquery") || js.contains("vue.min") || js.contains("echarts")) continue;
                        String code = http(WEB + js, null, cm);
                        L.d("스크립트 " + js + " " + code.length() + "자");
                        logContext(code, LIVE_RE, 8);
                    }
                    break;
                }
            }
        } catch (Exception e) {
            L.d("웹 기기 목록 실패 " + e.getClass().getSimpleName());
        }
        return out;
    }

    private static final Pattern EP = Pattern.compile("(?:url\\s*:\\s*['\"]|['\"])(/iot2/[A-Za-z0-9_/\\-]+\\.opi)");
    private static final Pattern EP_FN = Pattern.compile("url\\s*:\\s*['\"]([^'\"]{1,80})['\"][^}]{0,300}?data\\s*:\\s*\\{([^}]{0,200})\\}");

    /** 페이지가 부르는 서버 주소와 요청 항목 이름만 로그에 남긴다 (값은 남기지 않음). */
    private static void logEndpoints(String page) {
        LinkedHashSet<String> eps = new LinkedHashSet<>();
        Matcher m = EP.matcher(page);
        while (m.find()) eps.add(m.group(1));
        L.d("페이지 주소 " + eps.size() + "개: " + String.join(" ", eps));
        Matcher f = EP_FN.matcher(page);
        int n = 0;
        while (f.find() && n < 30) {
            String keys = f.group(2).replaceAll("\\s+", " ").replaceAll(":\\s*[^,]+", "");
            L.d("요청 " + f.group(1) + " {" + keys.trim() + "}");
            n++;
        }
    }

    /** 실시간 값 수신 단서: 웹소켓 연결·메시지 처리, 또는 주기적 재조회(setInterval/setTimeout). */
    private static final String LIVE_RE = "wss?://|WebSocket|dwws|18444|\\.subscribe|onmessage|stomp|SockJS|socket\\.io|mqtt|setInterval|setTimeout\\([^,]{0,80},\\s*\\d{3,}";

    private static final Pattern SCRIPT = Pattern.compile("<script[^>]+src=['\"](/iot2/[^'\"?]+)");

    private static LinkedHashSet<String> scripts(String page) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Matcher m = SCRIPT.matcher(page);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** JSON 응답의 키 이름과 배열 길이만 보여준다 (값은 숨김). */
    static String shape(String body) {
        try {
            Object o = new org.json.JSONTokener(body.trim()).nextValue();
            StringBuilder b = new StringBuilder();
            shape(o, b, 0);
            return b.length() > 600 ? b.substring(0, 600) + "…" : b.toString();
        } catch (Exception e) {
            String t = body.trim();
            return "JSON 아님(" + (t.isEmpty() ? "빈 응답" : t.charAt(0) == '<' ? "HTML" : "텍스트") + ")";
        }
    }

    private static void shape(Object o, StringBuilder b, int d) {
        if (d > 4) { b.append("…"); return; }
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            JSONArray n = j.names();
            b.append('{');
            for (int i = 0; n != null && i < n.length() && i < 25; i++) {
                String k = n.optString(i);
                b.append(k);
                Object v = j.opt(k);
                if (v instanceof JSONObject || v instanceof JSONArray) { b.append(':'); shape(v, b, d + 1); }
                b.append(' ');
            }
            b.append('}');
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            b.append('[').append(a.length()).append(']');
            if (a.length() > 0) shape(a.opt(0), b, d + 1);
        } else b.append(o == null ? "null" : o.getClass().getSimpleName());
    }

    /** 페이지 코드에서 패턴 주변 짧은 구간만 로그에 남긴다 (기기 상세 주소 형식 확인용). */
    private static void logContext(String page, String re, int max) {
        Matcher m = Pattern.compile(re).matcher(page);
        int n = 0;
        while (m.find() && n < max) {
            int a = Math.max(0, m.start() - 120), z = Math.min(page.length(), m.end() + 160);
            L.d("문맥: " + page.substring(a, z).replaceAll("\\s+", " "));
            n++;
        }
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
