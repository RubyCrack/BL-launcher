package com.ruben.launcherruby.ui.settings

import android.content.SharedPreferences
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SettingsResetController(
    private val owner: LifecycleOwner,
    private val profilePrefs: ProfilePrefsManager,
    private val prefs: SharedPreferences,
    private val onSuccess: () -> Unit,
    private val onFailure: () -> Unit
) {
    private var resetJob: Job? = null

    init {
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onPause(owner: LifecycleOwner) { resetJob?.cancel() }
            override fun onDestroy(owner: LifecycleOwner) { resetJob?.cancel() }
        })
    }

    fun reset() {
        if (!isResumed() || resetJob?.isCompleted == false) return
        resetJob = owner.lifecycleScope.launch(DispatcherProvider.main) {
            val saved = withContext(DispatcherProvider.io) {
                // The files are cleared in order; a failed reset can be retried.
                profilePrefs.clearAllProfiles() && prefs.edit().clear().commit()
            }
            if (!isResumed()) return@launch
            if (saved) onSuccess() else onFailure()
        }
    }

    private fun isResumed() = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
}
