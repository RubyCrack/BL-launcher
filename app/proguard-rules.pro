# ── Google Maps ───────────────────────────────────────────────
-keep class com.google.android.gms.maps.** { *; }
-keep interface com.google.android.gms.maps.** { *; }
-keep class com.google.android.gms.location.** { *; }
-dontwarn com.google.android.gms.**

# ── Coroutines ────────────────────────────────────────────────
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# ── ViewBinding ───────────────────────────────────────────────
-keep class com.ruben.launcherruby.databinding.** { *; }

# ── Tu app — Activities y Utils ───────────────────────────────
-keep class com.ruben.launcherruby.ui.activities.** { *; }
-keep class com.ruben.launcherruby.ui.views.** { *; }
-keep class com.ruben.launcherruby.core.** { *; }
-keep class com.ruben.launcherruby.hardware.** { *; }
-keep class com.ruben.launcherruby.features.** { *; }
-keep class com.ruben.launcherruby.utils.** { *; }
-keep class com.ruben.launcherruby.models.** { *; }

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

# ── Evitar que se ofusquen los nombres de Prefs ───────────────
-keepclassmembers class com.ruben.launcherruby.core.prefs.Prefs* {
    public static final *;
}
