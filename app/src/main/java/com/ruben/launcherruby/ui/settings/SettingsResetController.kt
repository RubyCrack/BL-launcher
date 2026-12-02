package com.ruben.launcherruby.ui.settings

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsResetController(
    private val owner: LifecycleOwner,
    private val profilePrefs: ProfilePrefsManager,
    private val onSuccess: () -> Unit,
    private val onFailure: () -> Unit,
    private val onPartialFailure: () -> Unit = onFailure,
    private val beforeReset: suspend () -> Unit = {}
) {
    private var resetJob: Job? = null

    fun reset() {
        if (!isResumed() || resetJob?.isCompleted == false) return
        resetJob = owner.lifecycleScope.launch(DispatcherProvider.main) {
            val preparationSucceeded = try {
                beforeReset()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            var saved = false
            try {
                saved = withContext(DispatcherProvider.storage) {
                    profilePrefs.clearAllSettings()
                }
            } finally {
                if (saved) {
                    withContext(DispatcherProvider.mainImmediate + NonCancellable) {
                        LauncherBackgrounds.invalidateWallpaperCache()
                    }
                }
            }
            owner.lifecycle.withResumed {
                if (!saved) onFailure() else if (!preparationSucceeded) onPartialFailure() else onSuccess()
            }
        }
    }

    private fun isResumed() = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
}
