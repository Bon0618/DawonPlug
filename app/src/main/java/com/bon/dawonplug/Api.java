package com.bon.dawonplug;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

/** 다원 클라우드 API (AIPM 앱 위젯이 쓰는 것과 같은 요청). 요청·응답 원문은 어디에도 기록하지 않는다. */
final class Api {
    static final String BASE = "https://dwapi.dawonai.com:18443";

    static final class Res {
        int code = -1;
        String body = "";
        String err = "";
        boolean ok() { return code >= 200 && code < 300; }
    }

    private static Res post(String path, JSONObject json) {
        Res r = new Res();
        HttpURLConnection c = null;
        long t0 = System.currentTimeMillis();
        try {
            c = (HttpURLConnection) new URL(BASE + path).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-HIT-Version", "1.0");
            byte[] data = json.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = c.getOutputStream()) { os.write(data); }
            r.code = c.getResponseCode();
            InputStream is = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (is != null) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
                r.body = bo.toString("UTF-8");
            }
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName();
        } finally {
            if (c != null) c.disconnect();
        }
        if (!r.ok() || verbose) {
            String p = path.replace("/api/v1/devices/", "");
            L.d("API " + p + " → " + (r.code > 0 ? r.code : r.err) + " " + r.body.length() + "B " + (System.currentTimeMillis() - t0) + "ms" + (r.ok() ? "" : " " + meta(r.body)));
        }
        return r;
    }

    /** 실시간 갱신처럼 자주 부르는 요청은 성공 시 로그를 남기지 않는다. */
    static volatile boolean verbose = true;

    /** 오류 응답에서 짧은 result/reason/message 문구만 뽑는다 (계정 값 제외). */
    static String meta(String body) {
        StringBuilder b = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"(result|reason|message|error|status)\"\\s*:\\s*\"([^\"]{0,60})\"").matcher(body == null ? "" : body);
        while (m.find() && b.length() < 160) b.append(m.group(1)).append('=').append(m.group(2)).append(' ');
        return b.toString().trim();
    }

    /** 계정에 등록된 기기 목록 (deviceId → 표시 이름). widget/get 에 빈 목록을 보내 전체가 오는지 시도한다. */
    static java.util.LinkedHashMap<String, String> devicesByWidget(String id, String auth, String devs) {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        Res r = status(id, auth, devs);
        if (!r.ok()) return out;
        try {
            JSONObject root = new JSONObject(r.body);
            JSONArray a = root.optJSONArray("result");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject d = a.optJSONObject(i);
                if (d == null) continue;
                String did = d.optString("deviceId", "");
                if (!did.isEmpty()) out.put(did, d.optString("displayName", ""));
            }
        } catch (Exception ignored) { }
        L.d("기기 목록(widget/get \"" + (devs.isEmpty() ? "" : "…") + "\") " + out.size() + "개");
        return out;
    }

    /** 웹 세션: AIPM 이 앱을 열 때마다 하는 것과 같은 loginAction 후 제품 목록 페이지에서 기기 ID를 찾는다. */
    static java.util.LinkedHashSet<String> devicesByWeb(String id, String auth, String email, String name, String site, String term) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        String web = "https://dawonai.com";
        try {
            java.net.CookieManager cm = new java.net.CookieManager();
            String form = "user_id=" + enc(id) + "&sso_token=" + enc(auth) + "&fcm_token=&terminal_id=" + enc(term)
                    + "&os_type=Android&email=" + enc(email) + "&name=" + enc(name) + "&register=" + enc(site) + "&terminal_name=" + enc(android.os.Build.MODEL);
            String res = http(web + "/iot2/member/loginAction.opi", form, cm);
            String head = res.trim();
            L.d("웹 로그인 응답: " + (head.length() > 12 ? head.substring(0, 12) + "…" : head));
            if (!head.startsWith("Y") && !head.equals("T")) return out;
            String page = http(web + "/iot2/product/productList.opi", null, cm);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("DAWONDNS-[A-Za-z0-9_]+-[0-9A-Za-z]+").matcher(page);
            while (m.find()) out.add(m.group());
            L.d("제품 목록 페이지 " + page.length() + "자, 기기 " + out.size() + "개");
        } catch (Exception e) {
            L.d("웹 기기 목록 실패 " + e.getClass().getSimpleName());
        }
        return out;
    }

    private static String enc(String s) throws Exception { return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8"); }

    private static String http(String u, String form, java.net.CookieManager cm) throws Exception {
        URL url = new URL(u);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
        java.util.List<java.net.HttpCookie> ck = cm.getCookieStore().get(url.toURI());
        if (!ck.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (java.net.HttpCookie h : ck) b.append(h.getName()).append('=').append(h.getValue()).append("; ");
            c.setRequestProperty("Cookie", b.toString());
        }
        if (form != null) {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            try (OutputStream os = c.getOutputStream()) { os.write(form.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        cm.put(url.toURI(), c.getHeaderFields());
        L.d("WEB " + url.getPath() + " → " + code);
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (is != null) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        }
        c.disconnect();
        return bo.toString("UTF-8");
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
            JSONObject root = new JSONObject()
                    .put("account", account(id, auth))
                    .put("devices", new JSONArray().put(d));
            return post("/api/v1/devices/control/set?target=mqtt", root);
        } catch (Exception e) {
            Res r = new Res();
            r.err = e.getClass().getSimpleName();
            return r;
        }
    }

    /** 상태 조회. AIPM 위젯의 widget/get 요청과 같은 형식. */
    static Res status(String id, String auth, String dev) {
        try {
            JSONObject root = new JSONObject()
                    .put("account", account(id, auth))
                    .put("devices", dev);
            return post("/api/v1/devices/widget/get", root);
        } catch (Exception e) {
            Res r = new Res();
            r.err = e.getClass().getSimpleName();
            return r;
        }
    }

    private static final String[] PATHS = {"/100/0/4", "/100/0/11", "/100/0/21", "/100/0/31"};

    /**
     * 장치 값 읽기 (AIPM 등록 확인과 같은 형식: o="r" 로 /100/0/11, 21, 31 을 요청).
     * viaSet=true 이면 장치에 보고를 요청(control/set)하고, false 이면 서버에 저장된 값을 조회(control/check)한다.
     */
    static Res readValues(String id, String auth, String term, String dev, boolean viaSet) {
        try {
            JSONArray e = new JSONArray();
            for (String n : PATHS) e.put(new JSONObject().put("n", n));
            JSONObject msg = new JSONObject().put("o", "r").put("e", e);
            JSONObject d = new JSONObject().put("device_id", dev).put("msg", msg);
            JSONObject acc = account(id, auth).put("terminal_id", term == null ? "" : term);
            JSONObject root = new JSONObject().put("account", acc).put("devices", new JSONArray().put(d));
            return post(viaSet ? "/api/v1/devices/control/set?target=mqtt" : "/api/v1/devices/control/check", root);
        } catch (Exception ex) {
            Res r = new Res();
            r.err = ex.getClass().getSimpleName();
            return r;
        }
    }

    /** "경로=값" 요약에서 이름 붙인 표시 문구를 만든다. 4=내부온도(℃), 11=현재 전력(W), 21=누적값(단위 미확인). */
    static String pretty(String sum) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("/100/0/(\\d+)=([^\\s]+)").matcher(sum);
        String t = null, w = null, e = null;
        while (m.find()) {
            String k = m.group(1), v = m.group(2);
            if (k.equals("4")) t = v;
            else if (k.equals("11")) w = v;
            else if (k.equals("21")) e = v;
        }
        StringBuilder sb = new StringBuilder();
        if (w != null) sb.append("현재 전력  ").append(fmt(w)).append(" W\n");
        if (t != null) sb.append("내부온도  ").append(fmt(t)).append(" ℃\n");
        if (e != null) sb.append("누적값  ").append(e).append("\n");
        return sb.length() == 0 ? sum : sb.toString().trim();
    }

    private static String fmt(String v) {
        try { return String.format(java.util.Locale.US, "%.1f", Double.parseDouble(v)); } catch (Exception x) { return v; }
    }

    /** 응답에서 n(경로)과 sv(값) 쌍, 그리고 짧은 result/reason 문구만 뽑는다. 계정·이름 값은 포함하지 않는다. */
    static String readSummary(String body) {
        try {
            Object root = new org.json.JSONTokener(body).nextValue();
            StringBuilder pairs = new StringBuilder();
            StringBuilder meta = new StringBuilder();
            collect(root, pairs, meta, 0);
            String out = pairs.length() > 0 ? pairs.toString().trim() : "값 없음";
            return meta.length() > 0 ? out + "\n" + meta.toString().trim() : out;
        } catch (Exception e) {
            return "응답을 해석하지 못했어요";
        }
    }

    private static void collect(Object o, StringBuilder pairs, StringBuilder meta, int depth) {
        if (depth > 8) return;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            if (j.has("n") && (j.has("sv") || j.has("v"))) {
                Object v = j.has("sv") ? j.opt("sv") : j.opt("v");
                pairs.append(j.opt("n")).append('=').append(v).append("  ");
            }
            for (String k : new String[]{"result", "reason", "status"}) {
                Object v = j.opt(k);
                if (v instanceof String && ((String) v).length() <= 40) meta.append(k).append('=').append(v).append("  ");
            }
            Iterator<String> it = j.keys();
            while (it.hasNext()) collect(j.opt(it.next()), pairs, meta, depth + 1);
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length() && i < 20; i++) collect(a.opt(i), pairs, meta, depth + 1);
        }
    }

    /**
     * 응답에서 값은 숨기고 구조만 요약한다: 키 이름과 true/false 값만 보여준다.
     * (이름, 이메일, 토큰 같은 문자열 값은 절대 포함하지 않는다.)
     */
    static String summarize(String body, StringBuilder powerGuess) {
        try {
            Object root = new org.json.JSONTokener(body).nextValue();
            StringBuilder keys = new StringBuilder();
            StringBuilder bools = new StringBuilder();
            walk(root, "", keys, bools, powerGuess, 0);
            String k = keys.length() > 400 ? keys.substring(0, 400) + "…" : keys.toString();
            return "키: " + k + (bools.length() > 0 ? "\n값: " + bools : "");
        } catch (Exception e) {
            return "응답을 해석하지 못했어요";
        }
    }

    private static void walk(Object o, String path, StringBuilder keys, StringBuilder bools, StringBuilder power, int depth) {
        if (depth > 6) return;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            Iterator<String> it = j.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = j.opt(k);
                if (keys.indexOf(k + " ") < 0) keys.append(k).append(' ');
                // 전력량 형식을 알아내기 위해 info 문자열(기기 측정값)만 보여준다. 이름·계정 값은 제외.
                if ("info".equals(k) && v instanceof String) {
                    String iv = (String) v;
                    bools.append("info=\"").append(iv.length() > 160 ? iv.substring(0, 160) + "…" : iv).append("\"  ");
                }
                boolean isBool = v instanceof Boolean || "true".equals(v) || "false".equals(v);
                if (isBool) {
                    bools.append(path).append(k).append('=').append(v).append("  ");
                    String lk = k.toLowerCase();
                    if (power.length() == 0 && (lk.contains("power") || lk.equals("sv") || lk.equals("onoff") || lk.equals("on")))
                        power.append(String.valueOf(v));
                }
                walk(v, path + k + ".", keys, bools, power, depth + 1);
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length() && i < 5; i++) walk(a.opt(i), path, keys, bools, power, depth + 1);
        }
    }
}
