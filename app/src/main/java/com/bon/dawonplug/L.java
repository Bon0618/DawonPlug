package com.bon.dawonplug;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * 앱 안에서만 보관하는 짧은 로그 (최근 400줄, 메모리에만 저장).
 * 아이디·토큰·이메일·이름·계정 응답 원문은 절대 넣지 않는다. 경로, 응답 코드, 길이, 측정값만 기록한다.
 */
final class L {
    private static final int MAX = 400;
    private static final ArrayDeque<String> Q = new ArrayDeque<>();
    private static final SimpleDateFormat F = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");
    private static final java.util.ArrayList<String> SECRETS = new java.util.ArrayList<>();

    /** 로그에서 가릴 값(아이디·토큰·이메일·이름)을 등록한다. 값 자체는 로그에 남지 않는다. */
    static synchronized void secrets(String... v) {
        SECRETS.clear();
        for (String x : v) if (x != null && x.length() >= 3) SECRETS.add(x);
        // 아이디가 "이메일/google" 형태면 앞부분도 따로 가린다.
        for (String x : v) if (x != null && x.indexOf('/') > 2) SECRETS.add(x.substring(0, x.indexOf('/')));
    }

    private static final java.util.HashSet<String> EXTRA = new java.util.HashSet<>();

    /** 서버에서 받은 인증 값처럼 로그인 값 외에 가려야 할 값을 추가한다. */
    static synchronized void addSecret(String x) {
        if (x != null && x.length() >= 6) EXTRA.add(x);
    }

    private static String scrub(String s) {
        for (String x : SECRETS) if (s.contains(x)) s = s.replace(x, "[가림]");
        for (String x : EXTRA) if (s.contains(x)) s = s.replace(x, "[가림]");
        return EMAIL.matcher(s).replaceAll("[가림]");
    }

    static synchronized void d(String s) {
        if (s == null) return;
        s = scrub(s);
        if (s.length() > 1500) s = s.substring(0, 1500) + "…";
        Q.addLast(F.format(new Date()) + " " + s);
        while (Q.size() > MAX) Q.removeFirst();
    }

    static synchronized String dump() {
        StringBuilder b = new StringBuilder();
        for (String s : Q) b.append(s).append('\n');
        return b.toString();
    }

    static synchronized void clear() { Q.clear(); }
}
