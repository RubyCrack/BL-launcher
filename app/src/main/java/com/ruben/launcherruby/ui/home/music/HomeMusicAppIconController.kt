package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.widget.ImageView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.common.SpotifyIconResolver
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface HomeMusicAppIconPort {
    fun renderCached(packageName: String): Boolean
    fun load(packageName: String, onLoaded: (Boolean) -> Unit)
    fun cancelPending()
    fun renderDefault()
    fun renderThemedSpotify(resourceId: Int) = Unit
}

internal class HomeMusicAppIconController(
    private val port: HomeMusicAppIconPort,
    private val onDefaultIconRendered: () -> Unit,
    private val currentTheme: () -> String = { DEFAULT_THEME }
) {
    private var currentPackage: String? = null
    private var currentThemeName: String? = null
    private var destroyed = false
    private var defaultCallbackNotified = false

    constructor(
        scope: CoroutineScope,
        context: Context,
        views: HomeViews,
        onDefaultIconRendered: () -> Unit
    ) : this(
        port = AndroidHomeMusicAppIconPort(scope, context.applicationContext, views),
        onDefaultIconRendered = onDefaultIconRendered,
        currentTheme = { DEFAULT_THEME }
    )

    constructor(
        scope: CoroutineScope,
        context: Context,
        views: HomeViews,
        currentTheme: () -> String,
        onDefaultIconRendered: () -> Unit
    ) : this(
        port = AndroidHomeMusicAppIconPort(scope, context.applicationContext, views),
        onDefaultIconRendered = onDefaultIconRendered,
        currentTheme = currentTheme
    )

    fun render(packageName: String) {
        val theme = currentTheme()
        if (destroyed || (packageName == currentPackage && theme == currentThemeName)) return
        val onlyThemeChanged = (packageName == currentPackage && theme != currentThemeName)
        currentPackage = packageName
        currentThemeName = theme
        if (!onlyThemeChanged) {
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

        port.renderDefault()
        port.load(packageName) { loaded ->
            if (destroyed || packageName != currentPackage) return@load
            if (loaded && port.renderCached(packageName)) {
                defaultCallbackNotified = false
                return@load
            }

            // Permite reintentar el mismo paquete en la siguiente emisión de estado.
            currentPackage = null
            renderDefault()
        }
    }

    /** Repaints only Spotify; active app icons and pending loads remain untouched. */
    fun refreshTheme(themeName: String) {
        if (destroyed || currentThemeName == themeName) return
        currentThemeName = themeName
        val packageName = currentPackage ?: return
        val spotifyResource = SpotifyIconResolver.drawableFor(packageName, themeName) ?: return
        port.renderThemedSpotify(spotifyResource)
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        port.cancelPending()
    }

    private fun renderDefault() {
        port.renderDefault()
        if (!defaultCallbackNotified) {
            defaultCallbackNotified = true
            onDefaultIconRendered()
        }
    }
}

private class AndroidHomeMusicAppIconPort(
    private val scope: CoroutineScope,
    private val context: Context,
    private val views: HomeViews
) : HomeMusicAppIconPort {
    private var job: Job? = null
    private val defaultDockTint = views.btnMusic.imageTintList
    private val defaultHeaderTint = views.imgAppActual?.imageTintList

    override fun renderCached(packageName: String): Boolean {
        val dockIcon = AppIconCache[packageName] ?: return false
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
            val loaded = withContext(DispatcherProvider.telemetry) {
                try {
                    AppIconCache.load(context, packageName) != null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            onLoaded(loaded)
        }
    }

    override fun cancelPending() {
        job?.cancel()
        job = null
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
