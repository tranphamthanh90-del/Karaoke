# Keep WebView JavascriptInterface methods
-keepclassmembers class com.example.karaokeyoutube.MainActivity$PlayerJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
