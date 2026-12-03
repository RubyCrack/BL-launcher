package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.view.View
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
    private var restoreScheduled = false
    private var restoreGeneration = 0
    private var pendingPreDraw: OneShotPreDrawListener? = null
    private var pendingRetryDecor: View? = null
    private var pendingRetryRunnable: Runnable? = null

    val hasTapExclusion: Boolean
        get() = tapExclusion?.isActive == true

    fun markNeedsRestore() {
        restoreOnResume = true
    }

    fun cancelPendingRestore() {
        restoreGeneration++
        restoreScheduled = false
        pendingPreDraw?.removeListener()
        pendingPreDraw = null
        val retry = pendingRetryRunnable
        if (retry != null) pendingRetryDecor?.removeCallbacks(retry)
        pendingRetryDecor = null
        pendingRetryRunnable = null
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
        if (result == FreeformMapWindowLauncher.LaunchResult.LAUNCHED) card.clearFreeformLaunchFailure()
        else card.showFreeformLaunchFailure()
        if (result != FreeformMapWindowLauncher.LaunchResult.LAUNCHED) clearTapExclusion()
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

    fun restoreOnPreDraw(
        host: HomeActivity,
        card: HomeCardDashboardController?,
        isFreeformActive: () -> Boolean,
        isCurrentCard: (HomeCardDashboardController) -> Boolean,
        preferredNavProvider: () -> String?,
        canAttempt: () -> Boolean = { true },
        onAttempt: (Boolean) -> Unit = {}
    ) {
        if (card == null || !isFreeformActive() || host.isFinishing || host.isDestroyed) {
            onAttempt(false)
            return
        }
        if (pendingPreDraw != null) return
        var handle: OneShotPreDrawListener? = null
        handle = card.mapContainerView.doOnPreDraw {
            if (pendingPreDraw === handle) pendingPreDraw = null
            val launched = if (isCurrentCard(card) && isFreeformActive() &&
                !host.isFinishing && !host.isDestroyed &&
                host.hasWindowFocus() && host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                canAttempt()
            ) {
                launch(host, card, isFreeformActive = true, isCurrentCard = true, preferredNav = preferredNavProvider())
            } else {
                false
            }
            onAttempt(launched)
        }
        pendingPreDraw = handle
    }

    fun restoreIfReady(
        host: HomeActivity,
        canRestoreReady: () -> Boolean,
        scheduleRestore: (canAttempt: () -> Boolean, onAttempt: (Boolean) -> Unit) -> Unit
    ) {
        if (restoreScheduled || !restoreOnResume || !canRestoreReady()) return
        val mcu = JancarMcuEventMonitor.state.value
        if (!mcu.powerAwake || mcu.reverseActive) return
        val powerRevision = mcu.powerRevision
        restoreScheduled = true
        val generation = ++restoreGeneration
        var vetoed = false
        scheduleRestore(
            {
                val currentMcu = JancarMcuEventMonitor.state.value
                val allowed = generation == restoreGeneration &&
                    currentMcu.powerRevision == powerRevision &&
                    currentMcu.powerAwake && !currentMcu.reverseActive &&
                    restoreOnResume && canRestoreReady()
                vetoed = !allowed
                allowed
            }
        ) { launched ->
            if (generation == restoreGeneration) {
                restoreScheduled = false
                if (launched) restoreOnResume = false
                else if (vetoed && restoreOnResume && canRestoreReady()) {
                    val mcuNow = JancarMcuEventMonitor.state.value
                    if (mcuNow.powerAwake && !mcuNow.reverseActive) {
                        val decor = host.window.decorView
                        pendingRetryRunnable?.let { pendingRetryDecor?.removeCallbacks(it) }
                        val runnable = Runnable {
                            pendingRetryRunnable = null
                            pendingRetryDecor = null
                            restoreIfReady(host, canRestoreReady, scheduleRestore)
                        }
                        pendingRetryDecor = decor
                        pendingRetryRunnable = runnable
                        decor.post(runnable)
                    }
                }
            }
        }
    }

    companion object {
        @Volatile private var pendingDismissAfterRecreate = false

        fun isWazeFreeformActive(context: Context, freeformEnabled: Boolean, preferredNav: String?): Boolean {
            if (!freeformEnabled) return false
            val pkg = FreeformMapWindowLauncher.resolveNavigationIntent(preferredNav) {
                context.packageManager.getLaunchIntentForPackage(it)
            }?.component?.packageName
            return pkg == "com.waze"
        }
    }
}
