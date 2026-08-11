package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.BlurUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeMusicBackdropController(
    context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val views: HomeViews,
    private val animatedBackgroundMode: () -> Int,
    private val backgroundStyle: () -> String,
    private val isActivityDestroyed: () -> Boolean,
    private val motionAllowed: () -> Boolean = { true }
) {
    private val appContext = context.applicationContext
    private val backdropState = HomeMusicBackdropState()

    private var backdropJob: Job? = null
    private var displayedBackdrop: Bitmap? = null

    fun onArtwork(bitmap: Bitmap) {
        if (!isArtworkPresentationEnabled()) {
            onFallback()
            return
        }
        val identity = ArtworkIdentity(
            bitmapIdentity = System.identityHashCode(bitmap),
            generationId = bitmap.generationId
        )
        val token = backdropState.begin(identity) ?: return

        backdropJob?.cancel()
        backdropJob = lifecycleScope.launch(DispatcherProvider.default) {
            val processed = BlurUtils.createMusicBackdrop(appContext, bitmap)
            withContext(DispatcherProvider.mainImmediate) {
                if (
                    !isActive ||
                    !backdropState.isPending(token) ||
                    isActivityDestroyed() ||
                    !isArtworkPresentationEnabled()
                ) {
                    return@withContext
                }
                if (processed == null) {
                    backdropState.cancelPending()
                    showFallback()
                    return@withContext
                }
                if (backdropState.complete(token)) showBackdrop(processed, allowCrossfade = true)
            }
        }
    }

    fun onFallback() {
        backdropJob?.cancel()
        backdropJob = null
        backdropState.clear()
        showFallback()
    }

    fun onStyleOrProfileChanged(bitmap: Bitmap?) {
        if (bitmap != null && isArtworkPresentationEnabled()) onArtwork(bitmap) else onFallback()
    }

    fun reapplyPresentation() {
        if (backdropState.isShowing && displayedBackdrop != null && isArtworkPresentationEnabled()) {
            showBackdrop(displayedBackdrop!!, allowCrossfade = false)
        } else {
            showFallback()
        }
    }

    fun onPause() {
        backdropJob?.cancel()
        backdropJob = null
        backdropState.cancelPending()
    }

    fun onDestroy() {
        backdropJob?.cancel()
        backdropJob = null
        backdropState.clear()
        displayedBackdrop = null
    }

    fun onTrimMemory() {
        onFallback()
        BlurUtils.release()
    }

    private fun isArtworkPresentationEnabled(): Boolean =
        MusicBackgroundStylePolicy.isArtworkEnabled(
            animatedMode = animatedBackgroundMode(),
            style = backgroundStyle(),
            hasBackdropView = views.musicAlbumBackdrop != null
        )

    private fun showBackdrop(backdrop: Bitmap, allowCrossfade: Boolean) {
        val backdropView = views.musicAlbumBackdrop ?: return
        val previous = displayedBackdrop
        if (allowCrossfade && motionAllowed() && previous != null) {
            val transition = TransitionDrawable(
                arrayOf(
                    BitmapDrawable(backdropView.resources, previous),
                    BitmapDrawable(backdropView.resources, backdrop)
                )
            )
            backdropView.setImageDrawable(transition)
            transition.startTransition(CROSSFADE_DURATION_MS)
        } else {
            backdropView.setImageBitmap(backdrop)
        }
        displayedBackdrop = backdrop
        backdropView.visibility = View.VISIBLE
        views.animatedBackground?.visibility = View.GONE
    }

    private fun showFallback() {
        displayedBackdrop = null
        views.musicAlbumBackdrop?.apply {
            setImageDrawable(null)
            visibility = View.GONE
        }
        views.animatedBackground?.visibility =
            if (animatedBackgroundMode() == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
    }

    private companion object {
        private const val CROSSFADE_DURATION_MS = 220
    }
}
