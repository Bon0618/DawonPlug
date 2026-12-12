package com.bon.dawonplug;

import android.content.Context;
import android.content.SharedPreferences;

/** 로그인 값과 기기 ID는 앱 전용 저장소에만 둔다. 로그나 화면에 값을 그대로 찍지 않는다. */
final class Prefs {
    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("p", Context.MODE_PRIVATE);
    }
    static String get(Context c, String k) { return sp(c).getString(k, ""); }
    static void put(Context c, String k, String v) {
        sp(c).edit().putString(k, v == null ? "" : v).apply();
        if (k.equals("id") || k.equals("auth") || k.equals("email") || k.equals("name")) syncSecrets(c);
    }

    /** 로그 가림 목록을 현재 로그인 값으로 갱신한다. */
    static void syncSecrets(Context c) { L.secrets(get(c, "id"), get(c, "auth"), get(c, "email"), get(c, "name")); }
    static boolean flag(Context c, String k) { return sp(c).getBoolean(k, false); }
    static void putFlag(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }
    static boolean loggedIn(Context c) { return !get(c, "id").isEmpty() && !get(c, "auth").isEmpty(); }
    static void clearLogin(Context c) { sp(c).edit().remove("id").remove("auth").remove("email").remove("name").remove("site").apply(); }
}
