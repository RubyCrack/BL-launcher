# ── Google Maps ───────────────────────────────────────────────
-keep class com.google.android.gms.maps.** { *; }
-keep interface com.google.android.gms.maps.** { *; }
-keep class com.google.android.gms.location.** { *; }
-dontwarn com.google.android.gms.**

# ── osmdroid ──────────────────────────────────────────────────
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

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

# ── Blurry ────────────────────────────────────────────────────
-keep class jp.wasabeef.blurry.** { *; }
-dontwarn jp.wasabeef.**

# ── AndroidX Media (MediaSession) ─────────────────────────────
-keep class androidx.media.** { *; }
-dontwarn androidx.media.**

# ── Palette ───────────────────────────────────────────────────
-keep class androidx.palette.** { *; }

# ── JSON (org.json — incluido en Android, no tocar) ───────────
-keep class org.json.** { *; }

# ── NotificationListenerService ───────────────────────────────
-keep class com.ruben.launcherruby.core.notifications.NotificationReceiver { *; }

# ── Evitar que se ofusquen los nombres de Prefs ───────────────
-keepclassmembers class com.ruben.launcherruby.core.prefs.Prefs* {
    public static final *;
}
