# 웹뷰 JS 브리지 메서드는 이름이 유지돼야 한다.
-keepclassmembers class com.bon.dawonplug.LoginActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn androidx.webkit.**
