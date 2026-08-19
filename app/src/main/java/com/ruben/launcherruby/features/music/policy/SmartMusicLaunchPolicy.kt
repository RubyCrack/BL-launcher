package com.ruben.launcherruby.features.music.policy

enum class SmartLaunchDecision {
    ALREADY_PLAYING_DO_NOTHING,
    RESUME_IN_BACKGROUND,
    LAUNCH_ACTIVITY_NEEDED
}

object SmartMusicLaunchPolicy {
    fun evaluate(
        targetPackage: String?,
        isAudioActive: Boolean,
        isStatePlaying: Boolean,
        activePackage: String?,
        hasActiveController: Boolean,
        isControllerPlaying: Boolean,
        isNativeRadio: Boolean
    ): SmartLaunchDecision {
        val pkg = targetPackage?.takeIf { it.isNotBlank() } ?: return SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED

        if (isNativeRadio) return SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED

        val pkgMatches = (activePackage == pkg)

        // Capa 1: Ya está sonando música
        if ((isStatePlaying && pkgMatches) || (isControllerPlaying && pkgMatches) || (isAudioActive && (pkgMatches || activePackage.isNullOrBlank()))) {
            return SmartLaunchDecision.ALREADY_PLAYING_DO_NOTHING
        }

        // Capa 2: Sesión viva en segundo plano lista para reanudar sin abrir ventana
        if (hasActiveController && pkgMatches) {
            return SmartLaunchDecision.RESUME_IN_BACKGROUND
        }

        // Capa 3: Proceso cerrado / frío -> abrir app
        return SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED
    }
}
