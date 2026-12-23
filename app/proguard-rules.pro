# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.aura.launcher.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**

# Methods a page calls through addJavascriptInterface (the score bridge).
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
