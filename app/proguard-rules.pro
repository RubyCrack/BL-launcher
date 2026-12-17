# ── Google Maps ───────────────────────────────────────────────
-keep class com.google.android.gms.maps.** { *; }
-keep interface com.google.android.gms.maps.** { *; }
-keep class com.google.android.gms.location.** { *; }
-dontwarn com.google.android.gms.**

# ── Coroutines ────────────────────────────────────────────────
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# ── Custom Views (AAPT2 ya conserva las usadas en XML; conserva constructores presentes) ─
-keepclassmembers class com.ruben.launcherruby.** extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# ── AndroidX Media (MediaSession) ─────────────────────────────
-keep class androidx.media.** { *; }
-dontwarn androidx.media.**

# ── Palette ───────────────────────────────────────────────────
-keep class androidx.palette.** { *; }

# ── TLS TrustManager (X509TrustManagerExtensions reflection) ──
-keepclassmembers class com.ruben.launcherruby.core.net.ClockTolerantTrustManager {
    java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}

# ── NotificationListenerService ───────────────────────────────
-keep class com.ruben.launcherruby.core.notifications.NotificationReceiver { *; }

# ── Enums persistidos por .name / valueOf ─────────────────────
-keep enum com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource { *; }
-keep enum com.ruben.launcherruby.hardware.obd.ObdConnectionKind { *; }
-keep enum com.ruben.launcherruby.ui.settings.SettingsPermissionAction { *; }

# ── Crash / Watchdog stack traces en dispositivo (mantener líneas) ─
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
