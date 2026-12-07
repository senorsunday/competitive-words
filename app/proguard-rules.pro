# Keep pure-Kotlin engine & domain models intact for JSON/enum serialization and P2P codecs
-keep class com.competitivewords.core.** { *; }
-keep enum com.competitivewords.app.ui.theme.** { *; }
-keep class com.competitivewords.app.firebase.CloudTurnCheckWorker { *; }

# CRITICAL: Preserve JNI native bindings for zstd-jni (prevents UnsatisfiedLinkError under R8)
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**

# OkHttp / Okio optional platform classes
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Google Play Services Nearby Connections, Play Games Services v2 & Credential Manager
-keep class com.google.android.gms.nearby.** { *; }
-dontwarn com.google.android.gms.nearby.**
-keep class com.google.android.gms.games.** { *; }
-dontwarn com.google.android.gms.games.**
-dontwarn com.google.android.libraries.identity.googleid.**

# AndroidX WorkManager worker constructors
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve Kotlin enum valueOf/values
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep E2E channel & secret storage crypto helpers intact
-keep class com.competitivewords.app.network.PeerChannelCrypto { *; }
-keep class com.competitivewords.app.network.LanFrameCrypto { *; }
-keep class com.competitivewords.app.data.SecretStorageCipher { *; }

# Strip diagnostic log calls in release builds so peer/game details never leak to logcat
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
