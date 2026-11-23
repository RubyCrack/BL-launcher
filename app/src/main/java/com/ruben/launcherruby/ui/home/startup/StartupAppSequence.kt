package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.features.music.policy.BackgroundMusicResumePolicy
import kotlinx.coroutines.delay

internal data class AutoLaunchTarget(
    val packageName: String,
    val openedAtMs: Long,
    val openedElapsedMs: Long? = null
)

/** One cancellable sequence owns both launches and their background-play confirmation. */
internal class StartupAppSequence(
    private val canRun: () -> Boolean,
    private val isHomeForeground: () -> Boolean,
    private val stillInApp: suspend (AutoLaunchTarget) -> Boolean?,
    private val isAlreadyPlaying: (String) -> Boolean,
    private val tryResumeInBackground: (String) -> Boolean,
    private val isPlaybackActive: (String) -> Boolean,
    private val openPackage: (String) -> Boolean,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val epochMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long? = { null },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    suspend fun run(packages: List<String>, onCompleted: () -> Unit): AutoLaunchTarget? {
        var target: AutoLaunchTarget? = null
        var nextLaunchAt = nowMs()
        for (pkg in packages) {
            val remaining = nextLaunchAt - nowMs()
            if (remaining > 0L) wait(remaining)
            if (!canRun()) return null
            val foregroundAllowed = if (isHomeForeground()) true else target?.let { stillInApp(it) }
            if (!canRun()) return null
            when (foregroundAllowed) {
                true -> Unit
                false -> return null
                null -> return target
            }
            nextLaunchAt = nowMs() + AutoLaunchTimingPolicy.BETWEEN_APPS_DELAY_MS

            if (isAlreadyPlaying(pkg)) {
                onCompleted()
                continue
            }
            if (tryResumeInBackground(pkg)) {
                wait(BackgroundMusicResumePolicy.CONFIRM_DELAY_MS)
                if (!canRun()) return null
                val stillAllowed = if (isHomeForeground()) true else target?.let { stillInApp(it) }
                if (!canRun()) return null
                when (stillAllowed) {
                    true -> Unit
                    false -> return null
                    null -> return target
                }
                if (runCatching { isPlaybackActive(pkg) }.getOrDefault(false)) {
                    onCompleted()
                    continue
                }
            }
            val openedAt = epochMs()
            val openedElapsed = elapsedMs()
            if (openPackage(pkg)) {
                target = AutoLaunchTarget(pkg, openedAt, openedElapsed)
                onCompleted()
            }
        }
        return target
    }
}
