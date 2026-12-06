package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.performance.PerfProbe
import com.ruben.launcherruby.features.maps.FreeformMapWindowLauncher
import com.ruben.launcherruby.features.maps.FreeformTapExclusion
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

/** Encapsulates Card Freeform tap-exclusion, launch, and guarded restore state. */
internal class HomeFreeformController {
    private var tapExclusion: FreeformTapExclusion? = null
    private var restoreOnResume = false
    private var pendingRestore: PendingRestore? = null

    private class PendingRestore {
        lateinit var listener: OneShotPreDrawListener
    }

    val hasTapExclusion: Boolean
        get() = tapExclusion?.isActive == true

    fun markNeedsRestore() {
        restoreOnResume = true
    }

    fun cancelPendingRestore() {
        pendingRestore?.listener?.removeListener()
        pendingRestore = null
    }

    fun clearTapExclusion() {
        tapExclusion?.stop()
        tapExclusion = null
    }

    fun dismissBeforeRecreate(host: HomeActivity, isFreeformActive: Boolean) {
        val hadFreeform = isFreeformActive || hasTapExclusion
        if (hadFreeform) pendingDismissAfterRecreate = true
        dismissInPlace(host, hadFreeform)
    }

    fun dismissInPlace(host: HomeActivity, hadFreeform: Boolean) {
        restoreOnResume = false
        cancelPendingRestore()
        clearTapExclusion()
        if (hadFreeform && !host.isFinishing && !host.isDestroyed) {
            FreeformMapWindowLauncher.bringHostToFront(host)
        }
    }

    fun consumePendingDismissAfterRecreate(host: HomeActivity, isFreeformActive: Boolean) {
        if (!pendingDismissAfterRecreate) return
        pendingDismissAfterRecreate = false
        if (!isFreeformActive && !host.isFinishing && !host.isDestroyed) {
            host.window.decorView.post {
                if (!host.isFinishing && !host.isDestroyed) {
                    FreeformMapWindowLauncher.bringHostToFront(host)
                }
            }
        }
    }

    fun launch(
        host: HomeActivity,
        card: HomeCardDashboardController,
        isFreeformActive: Boolean,
        isCurrentCard: Boolean,
        preferredNav: String?
    ): Boolean {
        val mcu = JancarMcuEventMonitor.state.value
        if (!mcu.powerAwake || mcu.reverseActive || !isFreeformActive ||
            !isCurrentCard || host.isFinishing || host.isDestroyed
        ) return false
        if (!hasTapExclusion) {
            val exclusion = FreeformTapExclusion(host.window.decorView, card.mapContainerView)
            if (exclusion.start()) tapExclusion = exclusion
        }
        val result = FreeformMapWindowLauncher.launchInViewBounds(host, card.mapContainerView, preferredNav)
        if (result == FreeformMapWindowLauncher.LaunchResult.LAUNCHED) {
            restoreOnResume = false
            cancelPendingRestore()
            card.clearFreeformLaunchFailure()
        } else {
            card.showFreeformLaunchFailure()
            clearTapExclusion()
        }
        if (PerfProbe.isActive) PerfProbe.mark("Home.card.freeform.${result.name.lowercase()}")
        when (result) {
            FreeformMapWindowLauncher.LaunchResult.LAUNCHED -> Unit
            FreeformMapWindowLauncher.LaunchResult.FREEFORM_DISABLED ->
                AlertUtils.show(host, host.getString(R.string.card_freeform_map_not_ready))
            FreeformMapWindowLauncher.LaunchResult.APP_NOT_FOUND ->
                AlertUtils.show(host, host.getString(R.string.card_freeform_map_app_missing))
            FreeformMapWindowLauncher.LaunchResult.INVALID_BOUNDS,
            FreeformMapWindowLauncher.LaunchResult.FAILED -> Unit
        }
        return result == FreeformMapWindowLauncher.LaunchResult.LAUNCHED
    }

    fun requestRestore(
        host: HomeActivity,
        card: HomeCardDashboardController?,
        isFreeformActive: () -> Boolean,
        isCurrentCard: (HomeCardDashboardController) -> Boolean,
        preferredNavProvider: () -> String?,
        canRestoreAutomatically: () -> Boolean
    ) {
        if (card == null || !isFreeformActive() || host.isFinishing || host.isDestroyed) return
        if (!restoreOnResume || !canRestoreAutomatically()) return
        val mcu = JancarMcuEventMonitor.state.value
        if (!mcu.powerAwake || mcu.reverseActive) return
        if (pendingRestore != null) return

        val attempt = PendingRestore()
        val map = card.mapContainerView
        attempt.listener = map.doOnPreDraw {
            if (pendingRestore !== attempt) return@doOnPreDraw
            pendingRestore = null
            val revisionChanged = JancarMcuEventMonitor.state.value.powerRevision != mcu.powerRevision
            if (revisionChanged) {
                requestRestore(host, card, isFreeformActive, isCurrentCard, preferredNavProvider, canRestoreAutomatically)
                return@doOnPreDraw
            }
            if (isCurrentCard(card) && isFreeformActive() &&
                !host.isFinishing && !host.isDestroyed && host.hasWindowFocus() &&
                host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                canRestoreAutomatically()
            ) {
                launch(host, card, isFreeformActive = true, isCurrentCard = true, preferredNav = preferredNavProvider())
            }
        }
        pendingRestore = attempt
        map.postInvalidateOnAnimation()
    }

    companion object {
        @Volatile private var pendingDismissAfterRecreate = false

        fun clearPendingDismissAfterRecreate() {
            pendingDismissAfterRecreate = false
        }

        fun isWazeFreeformActive(context: Context, freeformEnabled: Boolean, preferredNav: String?): Boolean {
            if (!freeformEnabled) return false
            val pkg = FreeformMapWindowLauncher.resolveNavigationIntent(preferredNav) {
                context.packageManager.getLaunchIntentForPackage(it)
            }?.component?.packageName
            return pkg == "com.waze"
        }
    }
}
