package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.os.SystemClock
import android.widget.ImageView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.common.SpotifyIconResolver
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface HomeMusicAppIconPort {
    fun renderCached(packageName: String): Boolean
    fun load(packageName: String, onLoaded: (Boolean) -> Unit)
    fun cancelPending()
    fun renderDefault()
    fun renderThemedSpotify(resourceId: Int) = Unit
    fun scheduleRetry(delayMs: Long, onRetry: () -> Unit) = Unit
    fun cancelRetry() = Unit
}

internal class HomeMusicAppIconController(
    private val port: HomeMusicAppIconPort,
    private val onDefaultIconRendered: () -> Unit,
    private val currentTheme: () -> String = { DEFAULT_THEME },
    private val nowMs: () -> Long = SystemClock::elapsedRealtime
) {
    private var currentPackage: String? = null
    private var currentThemeName: String? = null
    private var destroyed = false
    private var defaultCallbackNotified = false
    private var failedAtMs: Long? = null
    private var automaticRetryUsed = false
    private var presentationPaused = false
    private var deferredLoadResult: Boolean? = null

    constructor(
        scope: CoroutineScope,
        context: Context,
        views: HomeViews,
        currentTheme: () -> String = { DEFAULT_THEME },
        onDefaultIconRendered: () -> Unit
    ) : this(
        port = AndroidHomeMusicAppIconPort(scope, context.applicationContext, views),
        onDefaultIconRendered = onDefaultIconRendered,
        currentTheme = currentTheme
    )

    fun render(packageName: String) = render(packageName, bypassCooldown = false)

    private fun render(packageName: String, bypassCooldown: Boolean) {
        if (destroyed || presentationPaused) return
        val theme = currentTheme()
        val samePackage = packageName == currentPackage
        if (!samePackage) {
            port.cancelRetry()
            automaticRetryUsed = false
        }
        val wasFailed = samePackage && failedAtMs != null
        val inCooldown = wasFailed && !bypassCooldown && nowMs() - (failedAtMs ?: 0L) < ICON_RETRY_MS
        if (samePackage && !wasFailed && theme == currentThemeName) return
        val onlyThemeChanged = samePackage && theme != currentThemeName && (!wasFailed || inCooldown)
        if (inCooldown && !onlyThemeChanged) return
        if (!onlyThemeChanged) {
            if (wasFailed) automaticRetryUsed = true
            failedAtMs = null
        }
        currentPackage = packageName
        currentThemeName = theme
        if (!onlyThemeChanged) {
            port.cancelRetry()
            port.cancelPending()
        }

        if (packageName.isEmpty()) {
            renderDefault()
            return
        }
        val spotifyResource = SpotifyIconResolver.drawableFor(packageName, theme)
        if (spotifyResource != null) {
            defaultCallbackNotified = false
            port.renderThemedSpotify(spotifyResource)
            return
        }
        if (onlyThemeChanged) return
        if (port.renderCached(packageName)) {
            defaultCallbackNotified = false
            return
        }

        if (!wasFailed) port.renderDefault()
        port.load(packageName) { loaded ->
            if (destroyed || packageName != currentPackage) return@load
            if (!loaded) failedAtMs = nowMs()
            if (presentationPaused) deferredLoadResult = loaded
            else applyLoadResult(packageName, loaded)
        }
    }

    private fun applyLoadResult(packageName: String, loaded: Boolean) {
        if (loaded && renderLoadedIcon(packageName)) return

        // Media sessions can publish position every second even when the icon is missing.
        if (failedAtMs == null) failedAtMs = nowMs()
        renderDefault()
        scheduleAutomaticRetry(packageName)
    }

    private fun renderLoadedIcon(packageName: String): Boolean {
        if (!port.renderCached(packageName)) return false
        automaticRetryUsed = false
        defaultCallbackNotified = false
        return true
    }

    /** Repaints only Spotify; active app icons and pending loads remain untouched. */
    fun refreshTheme(themeName: String) {
        if (destroyed || currentThemeName == themeName) return
        currentThemeName = themeName
        val packageName = currentPackage ?: return
        val spotifyResource = SpotifyIconResolver.drawableFor(packageName, themeName) ?: return
        port.renderThemedSpotify(spotifyResource)
    }

    fun pausePresentation() {
        presentationPaused = true
        port.cancelRetry()
    }

    fun resumePresentation(packageName: String) {
        if (destroyed) return
        presentationPaused = false
        val result = deferredLoadResult
        deferredLoadResult = null
        if (packageName != currentPackage) {
            render(packageName)
            return
        }
        if (result != null) {
            if (!result) {
                applyLoadResult(packageName, loaded = false)
            } else if (!renderLoadedIcon(packageName)) {
                currentPackage = null
                render(packageName)
            }
            return
        }
        scheduleAutomaticRetry(packageName)
    }

    private fun scheduleAutomaticRetry(packageName: String) {
        if (presentationPaused || automaticRetryUsed) return
        val failedAt = failedAtMs ?: return
        val remaining = (ICON_RETRY_MS - (nowMs() - failedAt)).coerceAtLeast(0L)
        port.scheduleRetry(remaining) {
            if (!destroyed && !presentationPaused && currentPackage == packageName) {
                automaticRetryUsed = true
                render(packageName, bypassCooldown = true)
            }
        }
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        port.cancelRetry()
        port.cancelPending()
    }

    private fun renderDefault() {
        port.renderDefault()
        if (!defaultCallbackNotified) {
            defaultCallbackNotified = true
            onDefaultIconRendered()
        }
    }

    private companion object {
        const val ICON_RETRY_MS = 30_000L
    }
}

private class AndroidHomeMusicAppIconPort(
    private val scope: CoroutineScope,
    private val context: Context,
    private val views: HomeViews
) : HomeMusicAppIconPort {
    private var job: Job? = null
    private var retryJob: Job? = null
    private var lastLoaded: Pair<String, android.graphics.drawable.Drawable>? = null
    private val defaultDockTint = views.btnMusic.imageTintList
    private val defaultHeaderTint = views.imgAppActual?.imageTintList

    override fun renderCached(packageName: String): Boolean {
        val loaded = lastLoaded?.takeIf { it.first == packageName }?.second.also { lastLoaded = null }
        val dockIcon = AppIconCache[packageName] ?: loaded ?: return false
        views.imgAppActual?.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            clearColorFilter()
            setImageDrawable(dockIcon.constantState?.newDrawable()?.mutate() ?: dockIcon)
        }
        views.btnMusic.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            clearColorFilter()
            setImageDrawable(dockIcon)
        }
        return true
    }

    override fun load(packageName: String, onLoaded: (Boolean) -> Unit) {
        job = scope.launch {
            val drawable = withContext(DispatcherProvider.iconLoader) {
                try {
                    AppIconCache.load(context, packageName)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            // Keep the decoded drawable for the immediate render if trim() evicted the cache in-flight.
            lastLoaded = drawable?.let { packageName to it }
            onLoaded(drawable != null)
        }
    }

    override fun cancelPending() {
        lastLoaded = null
        job?.cancel()
        job = null
    }

    override fun scheduleRetry(delayMs: Long, onRetry: () -> Unit) {
        cancelRetry()
        retryJob = scope.launch {
            delay(delayMs)
            onRetry()
        }
    }

    override fun cancelRetry() {
        retryJob?.cancel()
        retryJob = null
    }

    override fun renderDefault() {
        // Retire the previous app's logo in the metadata header as well as the dock.
        views.imgAppActual?.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            clearColorFilter()
            imageTintList = defaultHeaderTint
            setImageResource(R.drawable.ic_music_note)
        }
        views.btnMusic.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            clearColorFilter()
            imageTintList = defaultDockTint
            setImageResource(R.drawable.ic_music_note)
        }
    }

    override fun renderThemedSpotify(resourceId: Int) {
        views.imgAppActual?.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            clearColorFilter()
            setImageResource(resourceId)
        }
        views.btnMusic.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            clearColorFilter()
            setImageResource(resourceId)
        }
    }
}

private const val DEFAULT_THEME = "Dark"
