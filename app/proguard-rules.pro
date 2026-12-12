# 클래스를 한 패키지로 모으고 접근 제한을 풀어 dex 크기를 줄인다.
-repackageclasses ''
-allowaccessmodification
# 웹뷰 JS 브리지 메서드 이름 유지
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
