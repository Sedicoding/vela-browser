# Vela Browser ProGuard rules

# The JavaScript bridge is reached from WebView through reflection.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class io.vela.browser.MainActivity$VelaBridge { *; }
-keepattributes JavascriptInterface

# Media3 / ExoPlayer uses reflection in a few places.
-dontwarn androidx.media3.**
