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

    static synchronized void d(String s) {
        if (s == null) return;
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
