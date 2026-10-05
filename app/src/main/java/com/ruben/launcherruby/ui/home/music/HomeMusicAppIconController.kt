package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.widget.ImageView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface HomeMusicAppIconPort {
    fun renderCached(packageName: String): Boolean
    fun load(packageName: String, onLoaded: (Boolean) -> Unit)
    fun cancelPending()
    fun renderDefault()
}

internal class HomeMusicAppIconController(
    private val port: HomeMusicAppIconPort,
    private val onDefaultIconRendered: () -> Unit
) {
    private var currentPackage: String? = null
    private var destroyed = false

    constructor(
        scope: CoroutineScope,
        context: Context,
        views: HomeViews,
        onDefaultIconRendered: () -> Unit
    ) : this(
        port = AndroidHomeMusicAppIconPort(scope, context.applicationContext, views),
        onDefaultIconRendered = onDefaultIconRendered
    )

    fun render(packageName: String) {
        if (destroyed || packageName == currentPackage) return
        currentPackage = packageName
        port.cancelPending()

        if (packageName.isEmpty()) {
            renderDefault()
            return
        }
        if (port.renderCached(packageName)) return

        port.load(packageName) { loaded ->
            if (destroyed || packageName != currentPackage) return@load
            if (loaded && port.renderCached(packageName)) return@load

            // Permite reintentar el mismo paquete en la siguiente emisión de estado.
            currentPackage = null
            renderDefault()
        }
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        port.cancelPending()
    }

    private fun renderDefault() {
        port.renderDefault()
        onDefaultIconRendered()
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
            setImageDrawable(AppIconCache[packageName])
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
            val loaded = withContext(DispatcherProvider.io) {
                AppIconCache.load(context, packageName) != null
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
}
