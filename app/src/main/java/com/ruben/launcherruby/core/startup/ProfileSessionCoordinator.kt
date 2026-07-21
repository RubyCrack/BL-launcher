package com.ruben.launcherruby.core.startup

import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

internal interface ProfileSessionStore {
    val activeProfile: String?
    val confirmed: Boolean
    val bootId: String?

    fun clear()
    fun consumeConfirmation()
    fun save(activeProfile: String, bootId: String?)
}

/** Owns profile-session decisions while Android navigation remains in the Activity. */
internal class ProfileSessionCoordinator(
    private val store: ProfileSessionStore,
    private val currentBootId: () -> String? = BootSessionPolicy::leerBootIdActual
) {
    sealed interface StartupAction {
        data object ShowSelector : StartupAction
        data class LaunchProfile(
            val profile: String,
            val reuseHome: Boolean
        ) : StartupAction
    }

    fun resolveStartup(
        openedFromDrawer: Boolean,
        hasHomeCategory: Boolean,
        defaultProfile: String = ProfilePrefsManager.PROFILE_NONE
    ): StartupAction {
        if (!BootSessionPolicy.esMismoArranque(store.bootId, currentBootId())) {
            store.clear()
        }

        if (openedFromDrawer) {
            store.clear()
            return StartupAction.ShowSelector
        }

        val storedProfile = store.activeProfile
        val profile = storedProfile?.takeIf { it in ProfilePrefsManager.PROFILES }
        if (storedProfile != null && profile == null) {
            store.clear()
        }
        if (hasHomeCategory && profile != null) {
            return StartupAction.LaunchProfile(profile, reuseHome = true)
        }

        if (store.confirmed) {
            store.consumeConfirmation()
            if (profile != null) {
                return StartupAction.LaunchProfile(profile, reuseHome = false)
            }
        }

        return defaultProfile.takeIf { it in ProfilePrefsManager.PROFILES }
            ?.let { StartupAction.LaunchProfile(it, reuseHome = false) }
            ?: StartupAction.ShowSelector
    }

    fun activate(profile: String) {
        if (profile !in ProfilePrefsManager.PROFILES) {
            store.clear()
            return
        }
        store.save(profile, currentBootId())
    }

    fun clear() {
        store.clear()
    }
}
