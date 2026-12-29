package com.ruben.launcherruby.features.maps

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Collapses Waze's Android 9 freeform caption bar without root by dragging its left resize handle
 * back to the Card container edge after launching slightly offset to the right.
 */
internal class FreeformCaptionCollapseService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        active = this
        Log.i(TAG, "Connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (active === this) active = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    private fun dispatchLeftEdgeCollapse(targetBounds: Rect): Boolean {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.P) return false
        val wazeBounds = findWazeBounds() ?: run {
            Log.i(TAG, "Waze window not found yet; target=$targetBounds windows=${windows?.size}")
            return false
        }
        val swipe = computeLeftEdgeSwipe(targetBounds, wazeBounds) ?: run {
            Log.i(TAG, "No swipe needed: target=$targetBounds waze=$wazeBounds")
            return false
        }
        val path = Path().apply {
            moveTo(swipe.startX, swipe.y)
            lineTo(swipe.endX, swipe.y)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, SWIPE_DURATION_MS))
            .build()
        Log.i(TAG, "Collapsing Waze caption: waze=$wazeBounds swipe=(${swipe.startX}->${swipe.endX}, y=${swipe.y})")
        return dispatchGesture(gesture, null, null)
    }

    private fun findWazeBounds(): Rect? {
        val allWindows = windows ?: return null
        for (window in allWindows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val bounds = Rect().also(window::getBoundsInScreen)
            val root = window.root
            val pkg = root?.packageName?.toString()
            root?.recycle()
            if (pkg == WAZE_PACKAGE) return bounds
        }
        return null
    }

    internal data class Swipe(val startX: Float, val endX: Float, val y: Float)

    companion object {
        private const val TAG = "FreeformCaptionCollapse"
        private const val WAZE_PACKAGE = "com.waze"
        private const val SWIPE_DURATION_MS = 220L
        const val LAUNCH_LEFT_OFFSET_PX = 16
        @Volatile private var active: FreeformCaptionCollapseService? = null

        val isActive: Boolean
            get() = active != null && Build.VERSION.SDK_INT == Build.VERSION_CODES.P

        fun isEnabledInSettings(context: Context): Boolean = runCatching {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val target = ComponentName(context, FreeformCaptionCollapseService::class.java)
            enabled.split(':').any { ComponentName.unflattenFromString(it) == target }
        }.getOrDefault(false)

        fun collapseWazeCaptionIfNeeded(targetBounds: Rect): Boolean =
            active?.dispatchLeftEdgeCollapse(targetBounds) == true

        /**
         * Returns a horizontal left-edge resize swipe only when Waze is narrower than [targetBounds]
         * by roughly [LAUNCH_LEFT_OFFSET_PX]. Uses width instead of [wazeBounds].left because
         * Android 9 shifts AccessibilityWindowInfo bounds by freeform surfaceInsets (-40 px).
         */
        internal fun computeLeftEdgeSwipe(targetBounds: Rect, wazeBounds: Rect): Swipe? {
            val offsetPx = targetBounds.width() - wazeBounds.width()
            if (offsetPx <= 4 || offsetPx > 32) return null
            if (wazeBounds.height() <= 0 || targetBounds.height() <= 0) return null
            val startX = (targetBounds.left + offsetPx - 6).coerceAtLeast(targetBounds.left + 2).toFloat()
            val endX = targetBounds.left.toFloat()
            if (startX <= endX) return null
            val y = (targetBounds.top + targetBounds.bottom) / 2f
            return Swipe(startX = startX, endX = endX, y = y)
        }
    }
}
