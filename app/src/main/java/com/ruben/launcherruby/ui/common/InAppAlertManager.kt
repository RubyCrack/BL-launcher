package com.ruben.launcherruby.ui.common

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.ruben.launcherruby.R
import java.lang.ref.WeakReference

/**
 * Small in-app notification surface. It only attaches to a resumed Activity and never retains it
 * after pause/destroy; callers without visible UI keep the native Toast fallback in AlertUtils.
 */
object InAppAlertManager : Application.ActivityLifecycleCallbacks {
    private const val TAG = "InAppAlertManager"
    private const val DISPLAY_DURATION_MS = 3_000L
    private const val ENTER_DURATION_MS = 280L
    private const val EXIT_DURATION_MS = 240L
    private const val STARTUP_ALERT_EXPIRY_MS = 5_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var resumedActivity = WeakReference<Activity>(null)
    private var banner: View? = null
    private var exitingBanner: View? = null
    private var activePriority: InAppAlertPriority? = null
    private var dismissTask: Runnable? = null
    private var pendingStartupAlert: PendingStartupAlert? = null
    private var pendingStartupExpiryTask: Runnable? = null
    private var installed = false

    private data class PendingStartupAlert(
        val message: String,
        val iconRes: Int,
        val priority: InAppAlertPriority
    )

    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(this)
    }

    /** Returns false when there is no safe visible Activity to host the banner. */
    fun show(
        message: String,
        iconRes: Int = 0,
        priority: InAppAlertPriority = InAppAlertPriority.INFO
    ): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Log.w(TAG, "show() called off main thread; dispatching to main looper")
            mainHandler.post { show(message, iconRes, priority) }
            return false
        }
        if (!InAppAlertPolicy.shouldReplace(activePriority, priority)) return true

        val activity = resumedActivity.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: return false
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false

        removeBannerImmediately()
        val view = LayoutInflater.from(activity).inflate(R.layout.layout_in_app_banner, content, false)
        val classicHome = activity.findViewById<View>(R.id.classicMainSurface) != null
        view.findViewById<TextView>(R.id.txtInAppAlertMessage).text = message

        val iconStyle = InAppAlertPolicy.resolveIconStyle(iconRes, priority)

        (view as? com.google.android.material.card.MaterialCardView)?.strokeColor = iconStyle.strokeTint

        view.findViewById<ImageView>(R.id.imgInAppAlertIcon).apply {
            setImageResource(iconStyle.iconRes)
            imageTintList = iconStyle.iconTint?.let(android.content.res.ColorStateList::valueOf)
        }
        view.setOnClickListener { dismiss() }
        content.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or (if (classicHome) Gravity.END else Gravity.CENTER_HORIZONTAL)
                topMargin = activity.dp(24)
                marginStart = activity.dp(20)
                marginEnd = activity.dp(20)
            }
        )
        banner = view
        activePriority = priority
        view.alpha = 0f
        view.translationY = -activity.dp(24).toFloat()
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(ENTER_DURATION_MS)
            .setInterpolator(UiMotionInterpolators.decelerate)
            .start()
        scheduleDismiss()
        return true
    }

    /**
     * Startup-only path: waits briefly for a visible Activity instead of using a system Toast.
     * Generic callers must continue using [AlertUtils.show] so background work keeps its fallback.
     */
    fun showStartup(
        message: String,
        iconRes: Int = 0,
        priority: InAppAlertPriority = InAppAlertPriority.WARNING
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Log.w(TAG, "showStartup() called off main thread; dispatching to main looper")
            mainHandler.post { showStartup(message, iconRes, priority) }
            return
        }
        if (show(message, iconRes, priority)) return

        val pending = pendingStartupAlert
        if (!InAppAlertPolicy.shouldReplace(pending?.priority, priority)) return

        pendingStartupAlert = PendingStartupAlert(message, iconRes, priority)
        schedulePendingStartupExpiry()
    }

    override fun onActivityResumed(activity: Activity) {
        resumedActivity = WeakReference(activity)
        deliverPendingStartupAlert()
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumedActivity.get() === activity) {
            resumedActivity.clear()
            removeBannerImmediately()
        }
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (resumedActivity.get() === activity) {
            resumedActivity.clear()
            removeBannerImmediately()
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit

    private fun scheduleDismiss() {
        dismissTask?.let(mainHandler::removeCallbacks)
        dismissTask = Runnable { dismiss() }.also {
            mainHandler.postDelayed(it, DISPLAY_DURATION_MS)
        }
    }

    private fun deliverPendingStartupAlert() {
        val pending = pendingStartupAlert ?: return
        if (show(pending.message, pending.iconRes, pending.priority)) {
            clearPendingStartupAlert()
        }
    }

    private fun schedulePendingStartupExpiry() {
        pendingStartupExpiryTask?.let(mainHandler::removeCallbacks)
        pendingStartupExpiryTask = Runnable { expirePendingStartupAlert() }.also {
            mainHandler.postDelayed(it, STARTUP_ALERT_EXPIRY_MS)
        }
    }

    private fun expirePendingStartupAlert() {
        clearPendingStartupAlert()
    }

    private fun clearPendingStartupAlert() {
        pendingStartupExpiryTask?.let(mainHandler::removeCallbacks)
        pendingStartupExpiryTask = null
        pendingStartupAlert = null
    }

    private fun dismiss() {
        val view = banner ?: return
        dismissTask?.let(mainHandler::removeCallbacks)
        dismissTask = null
        banner = null
        activePriority = null
        clearExitingBanner()
        exitingBanner = view
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .translationY(-view.context.dp(24).toFloat())
            .setDuration(EXIT_DURATION_MS)
            .setInterpolator(UiMotionInterpolators.decelerate)
            .withEndAction {
                if (exitingBanner === view) exitingBanner = null
                (view.parent as? ViewGroup)?.removeView(view)
            }
            .start()
    }

    private fun removeBannerImmediately() {
        dismissTask?.let(mainHandler::removeCallbacks)
        dismissTask = null
        banner?.let { view ->
            view.animate().cancel()
            (view.parent as? ViewGroup)?.removeView(view)
        }
        banner = null
        activePriority = null
        clearExitingBanner()
    }

    private fun clearExitingBanner() {
        exitingBanner?.let { view ->
            view.animate().cancel()
            (view.parent as? ViewGroup)?.removeView(view)
        }
        exitingBanner = null
    }

    private fun android.content.Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
