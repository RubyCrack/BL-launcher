package com.ruben.launcherruby.features.music.session

internal sealed class MusicSessionStartResult {
    data object Started : MusicSessionStartResult()
    data class PermissionDenied(val message: String?) : MusicSessionStartResult()
    data class Unavailable(val failureType: String) : MusicSessionStartResult()
}

/** Converts framework/OEM startup failures into explicit outcomes instead of crashing Home. */
internal object MusicSessionStartGuard {
    fun run(start: () -> Unit): MusicSessionStartResult = try {
        start()
        MusicSessionStartResult.Started
    } catch (failure: SecurityException) {
        MusicSessionStartResult.PermissionDenied(failure.message)
    } catch (failure: RuntimeException) {
        MusicSessionStartResult.Unavailable(
            failureType = failure.javaClass.simpleName.ifBlank { "RuntimeException" }
        )
    }
}
