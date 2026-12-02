# Keep pure-Kotlin engine & domain models intact for JSON/enum serialization and P2P codecs
-keep class com.competitivewords.core.** { *; }
-keep enum com.competitivewords.app.ui.theme.** { *; }

# WebRTC native JNI bindings (stream-webrtc)
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# OkHttp / Okio optional platform classes
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Google Play Services Nearby Connections & Play Games Services v2
-keep class com.google.android.gms.nearby.** { *; }
-dontwarn com.google.android.gms.nearby.**
-keep class com.google.android.gms.games.** { *; }
-dontwarn com.google.android.gms.games.**

# Preserve Kotlin enum valueOf/values
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
