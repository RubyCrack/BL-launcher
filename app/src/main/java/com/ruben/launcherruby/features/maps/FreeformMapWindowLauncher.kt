package com.ruben.launcherruby.features.maps

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Launches an external navigation app (e.g. Waze or Google Maps) in an Android Freeform window
 * aligned to the Card map container bounds, without requiring root.
 *
 * shortcut: Android 9 draws a system DecorCaptionView bar owned by the guest app's PhoneWindow
 * until the guest enters immersive/unfocused state; hiding it programmatically requires root or
 * ActivityView with system signature.
 */
internal object FreeformMapWindowLauncher {
    private const val TAG = "FreeformMapLauncher"
    private const val SETTING_ENABLE_FREEFORM = "enable_freeform_support"
    private const val SETTING_FORCE_RESIZABLE = "force_resizable_activities"
    private const val EXTRA_DISMISS_FREEFORM = "com.ruben.launcherruby.EXTRA_DISMISS_FREEFORM"
    internal const val WINDOWING_MODE_FREEFORM = 5

    val ADB_ENABLE_COMMANDS: String =
        "adb shell settings put global $SETTING_ENABLE_FREEFORM 1\n" +
            "adb shell settings put global $SETTING_FORCE_RESIZABLE 1"

    private val FALLBACK_NAV_PACKAGES = listOf("com.waze", "com.google.android.apps.maps")

    enum class LaunchResult {
        LAUNCHED,
        FREEFORM_DISABLED,
        INVALID_BOUNDS,
        APP_NOT_FOUND,
        FAILED
    }

    fun isFreeformSupported(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, SETTING_ENABLE_FREEFORM, 0) == 1
    }.getOrDefault(false)

    fun canWriteSecureSettings(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun tryEnableFreeformSettings(context: Context): Boolean {
        if (!canWriteSecureSettings(context)) return false
        return runCatching {
            val resolver = context.contentResolver
            Settings.Global.putInt(resolver, SETTING_ENABLE_FREEFORM, 1) &&
                Settings.Global.putInt(resolver, SETTING_FORCE_RESIZABLE, 1)
        }.getOrDefault(false)
    }

    fun computeTargetBounds(view: View): Rect? {
        if (view.width <= 0 || view.height <= 0) return null
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val top = maxOf(location[1], view.rootWindowInsets?.stableInsetTop ?: 0)
        val bottom = location[1] + view.height
        if (bottom <= top) return null
        return Rect(
            location[0],
            top,
            location[0] + view.width,
            bottom
        )
    }

    @SuppressLint("PrivateApi")
    internal fun buildFreeformOptionsBundle(bounds: Rect): Bundle? {
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            options.setLaunchBounds(bounds)
        }
        val windowingConfigured = runCatching {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, WINDOWING_MODE_FREEFORM)
            true
        }.onFailure { Log.w(TAG, "Cannot configure freeform windowing mode", it) }.getOrDefault(false)
        if (!windowingConfigured) return null
        return options.toBundle()
    }

    internal fun resolveNavigationIntent(
        preferredPackage: String?,
        resolveLaunchIntent: (String) -> Intent?
    ): Intent? {
        val candidates = buildList {
            preferredPackage?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
            FALLBACK_NAV_PACKAGES.forEach { if (it !in this) add(it) }
        }
        for (pkg in candidates) {
            val intent = resolveLaunchIntent(pkg)
            if (intent != null) return intent
        }
        return null
    }

    fun isDismissFreeformIntent(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_DISMISS_FREEFORM, false) == true

    /** Raises Home above any floating Freeform window without resetting task state. */
    fun bringHostToFront(activity: Activity): Boolean {
        val intent = Intent(activity, activity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            putExtra(EXTRA_DISMISS_FREEFORM, true)
        }
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchInViewBounds(
        context: Context,
        targetView: View,
        preferredPackage: String?
    ): LaunchResult {
        if (!isFreeformSupported(context)) {
            Log.w(TAG, "Freeform setting is disabled or unreadable")
            return LaunchResult.FREEFORM_DISABLED
        }
        val bounds = computeTargetBounds(targetView) ?: run {
            Log.w(TAG, "Map container bounds are not ready")
            return LaunchResult.INVALID_BOUNDS
        }
        val pm = context.packageManager
        val intent = resolveNavigationIntent(preferredPackage) { pm.getLaunchIntentForPackage(it) }
            ?: run {
                Log.w(TAG, "No navigation launch intent found")
                return LaunchResult.APP_NOT_FOUND
            }
        val pkg = intent.component?.packageName ?: intent.`package`
        val launchBounds = if (
            FreeformCaptionCollapseService.isActive &&
            pkg == "com.waze" &&
            bounds.width() > FreeformCaptionCollapseService.LAUNCH_LEFT_OFFSET_PX * 4
        ) {
            Rect(
                bounds.left + FreeformCaptionCollapseService.LAUNCH_LEFT_OFFSET_PX,
                bounds.top,
                bounds.right,
                bounds.bottom
            )
        } else {
            bounds
        }
        val optionsBundle = buildFreeformOptionsBundle(launchBounds) ?: return LaunchResult.FAILED
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val feature = runCatching { pm.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) }.getOrNull()
        val forceResizable = runCatching { Settings.Global.getInt(context.contentResolver, SETTING_FORCE_RESIZABLE, 0) }.getOrNull()
        Log.i(TAG, "Requesting navigation package=$pkg bounds=$launchBounds freeformFeature=$feature forceResizable=$forceResizable")
        return try {
            context.startActivity(intent, optionsBundle)
            Log.i(TAG, "Navigation launch request accepted; window placement is unverified")
            LaunchResult.LAUNCHED
        } catch (error: ActivityNotFoundException) {
            Log.w(TAG, "Navigation activity not found", error)
            LaunchResult.APP_NOT_FOUND
        } catch (error: SecurityException) {
            Log.w(TAG, "Navigation launch denied", error)
            LaunchResult.FAILED
        } catch (error: RuntimeException) {
            Log.w(TAG, "Navigation launch failed", error)
            LaunchResult.FAILED
        }
    }
}
