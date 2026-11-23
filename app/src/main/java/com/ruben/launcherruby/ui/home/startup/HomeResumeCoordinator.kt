package com.ruben.launcherruby.ui.home.startup

/** Synchronous ports only; Android lifecycle, subscriptions and resources stay with Home. */
internal interface HomeResumePort {
    fun isHostAvailable(): Boolean
    fun hasDashboardChanged(): Boolean
    fun replaceDashboard(): Boolean = false
    fun synchronizeManagerProfile()
    /** The registration owner must synchronize its retained profile before connecting. */
    fun registerTelemetry()
    fun resumeMode(): HomeStartupResumeMode
    /** Samples the live MCU state and updates the presentation's reverse snapshot. */
    fun readReverseState(): Boolean
    fun isPowerAwake(): Boolean = true
    fun beginResume()
    fun resumeMap()
    fun restoreEssentials()
    fun restoreSecondary()
    fun applyWarmPresentation()
    fun refreshTelemetrySource()
    fun refreshPreferences()
    fun applyTheme()
    fun notifyAlbumProfile()
    fun resumeAlbum()
    fun reapplyAlbum()
    fun suppressForReverse()
    fun cancelPartialResume()
    fun onFailure(operation: String, error: Exception)
}

internal enum class HomeResumeResult { RESUMED, RECREATE, DEFERRED }

/** Owns foreground restoration order, never a second copy of startup/lifecycle state. */
internal class HomeResumeCoordinator(private val port: HomeResumePort) {
    private val pendingProfileRefresh = HomePendingProfileRefreshState()

    fun markProfileRefreshPending() = pendingProfileRefresh.markPending()

    fun registerTelemetryIfReady(essentialsCompleted: Boolean): Boolean {
        if (!essentialsCompleted || !port.isHostAvailable()) return false
        return try {
            port.registerTelemetry()
            true
        } catch (error: Exception) {
            pendingProfileRefresh.markPending()
            reportFailure("register_telemetry", error)
            false
        }
    }

    fun resume(): HomeResumeResult {
        if (!port.isHostAvailable()) return HomeResumeResult.DEFERRED
        try {
            port.synchronizeManagerProfile()
            if (port.hasDashboardChanged() && !port.replaceDashboard()) return HomeResumeResult.RECREATE
        } catch (error: Exception) {
            pendingProfileRefresh.markPending()
            reportFailure("profile", error)
            return HomeResumeResult.DEFERRED
        }

        // STARTED collectors may not emit again after a pause. Read the live signal before
        // restoring theme/motion and never briefly resume the map while reverse is active.
        val reverse = port.readReverseState()
        val powerAwake = port.isPowerAwake()
        var result = try {
            port.beginResume()
            if (!reverse && powerAwake) port.resumeMap()
            val mode = port.resumeMode()
            when (mode) {
                HomeStartupResumeMode.INITIAL -> Unit
                HomeStartupResumeMode.RESTORE_ESSENTIALS -> port.restoreEssentials()
                HomeStartupResumeMode.RESTORE_SECONDARY -> {
                    port.restoreEssentials()
                    port.restoreSecondary()
                }
                HomeStartupResumeMode.WARM -> {
                    port.restoreEssentials()
                    port.restoreSecondary()
                    port.applyWarmPresentation()
                }
            }
            port.refreshTelemetrySource()
            pendingProfileRefresh.consume(mode) { plan ->
                if (plan.refreshPreferences) port.refreshPreferences()
                if (plan.applyTheme) port.applyTheme()
                if (plan.notifyAlbumController) port.notifyAlbumProfile()
            }
            port.resumeAlbum()
            if (mode == HomeStartupResumeMode.WARM) port.reapplyAlbum()
            HomeResumeResult.RESUMED
        } catch (error: Exception) {
            reportFailure("restore", error)
            HomeResumeResult.DEFERRED
        }
        if (reverse) {
            try {
                port.suppressForReverse()
            } catch (error: Exception) {
                reportFailure("reverse", error)
                result = HomeResumeResult.DEFERRED
            }
        }
        if (result == HomeResumeResult.DEFERRED) {
            try {
                port.cancelPartialResume()
            } catch (error: Exception) {
                reportFailure("cancel_partial_resume", error)
            }
        }
        return result
    }

    private fun reportFailure(operation: String, error: Exception) {
        try {
            port.onFailure(operation, error)
        } catch (_: Exception) {
            // Reporting must not turn a deferred refresh into a failed Activity callback.
        }
    }
}
