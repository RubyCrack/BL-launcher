package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.views.BlurUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HomeMusicBackdropController(
    private val views: HomeViews,
    private val animatedBackgroundMode: () -> Int,
    private val backgroundStyle: () -> String,
    private val isActivityDestroyed: () -> Boolean,
    private val transitionAllowed: () -> Boolean = { true },
    scope: CoroutineScope? = null,
    private val worker: CoroutineDispatcher = DispatcherProvider.artwork,
    private val render: (Bitmap, HomeMusicBackdropGeometry) -> Bitmap? = { bitmap, geometry ->
        BlurUtils.createMusicBackdrop(bitmap, geometry)
    }
) {
    private val backdropState = HomeMusicBackdropState(initiallyActive = false)
    private val ownedScope: CoroutineScope? =
        if (scope == null) CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate) else null
    private val renderScope: CoroutineScope = scope ?: checkNotNull(ownedScope)

    private var destroyed = false
    private var backdropOperation: Job? = null
    private var displayedBackdrop: Bitmap? = null
    private var activeTransition: TransitionDrawable? = null
    private var transitionRunnable: Runnable? = null

    fun onArtwork(bitmap: Bitmap) {
        if (destroyed) return
        if (!isArtworkPresentationEnabled()) {
            onFallback()
            return
        }
        if (!isBackdropHostVisible()) {
            cancelPendingArtwork()
            return
        }

        val backdropView = views.musicAlbumBackdrop ?: return
        val parent = backdropView.parent as? ViewGroup
        val geometry = parent?.let { HomeMusicBackdropGeometryResolver.resolve(it, views.musicBackdropProfile) }
        if (geometry == null) {
            // Wait until the current viewport has a usable size.
            cancelBackdropWork()
            backdropState.clear()
            showFallback()
            return
        }

        val geometryChanged = backdropState.clearIfGeometryChanged(geometry)
        if (geometryChanged) {
            // A resized viewport needs a new crop and perimeter fades.
            cancelBackdropWork()
            showFallback()
        }

        val requestKey = HomeMusicBackdropRequestKey(
            artwork = ArtworkIdentity(
                bitmapIdentity = System.identityHashCode(bitmap),
                generationId = bitmap.generationId
            ),
            geometry = geometry
        )
        if (backdropState.hasCurrent(requestKey)) {
            cancelPendingArtwork()
            return
        }
        if (backdropState.isPending(requestKey)) return

        val token = backdropState.begin(requestKey)
        if (token == null) return

        backdropOperation?.cancel()
        backdropOperation = renderScope.launch {
            var processed: Bitmap? = null
            var published = false
            try {
                withContext(worker) {
                    ensureActive()
                    processed = render(bitmap, requestKey.geometry)
                    ensureActive()
                    processed?.prepareToDraw()
                }
                ensureActive()
                if (
                    destroyed ||
                    !backdropState.isPending(token) ||
                    isActivityDestroyed() ||
                    !isArtworkPresentationEnabled() ||
                    !isBackdropHostVisible()
                ) {
                    return@launch
                }
                val backdrop = processed
                if (backdrop == null) {
                    backdropState.clear()
                    showFallback()
                    return@launch
                }
                showBackdrop(backdrop, allowCrossfade = !geometryChanged)
                backdropState.complete(token)
                published = true
            } catch (_: CancellationException) {
                // Superseded or paused/destroyed.
            } catch (error: Throwable) {
                Log.w("HomeMusicBackdrop", "Music artwork backdrop failed", error)
                if (!destroyed && backdropState.isPending(token) && !isActivityDestroyed()) onFallback()
            } finally {
                if (backdropState.isPending(token)) backdropState.cancelPending()
                if (!published && displayedBackdrop !== processed) {
                    processed?.takeUnless { it.isRecycled }?.recycle()
                }
            }
        }
    }

    fun cancelPendingArtwork() {
        cancelBackdropWork()
        backdropState.cancelPending()
    }

    fun onHostHidden() {
        cancelPendingArtwork()
        collapseBackdropTransition()
    }

    fun onFallback() {
        if (destroyed) return
        backdropOperation?.cancel()
        backdropOperation = null
        backdropState.clear()
        showFallback()
    }

    fun onStyleOrProfileChanged(bitmap: Bitmap?) {
        if (destroyed) return
        if (bitmap != null && isArtworkPresentationEnabled()) onArtwork(bitmap) else onFallback()
    }

    fun reapplyPresentation() {
        if (destroyed) return
        if (!isArtworkPresentationEnabled()) {
            // Dropping the image must also retire its identity and pending producer. Otherwise
            // enabling artwork again can mistake a cleared backdrop for an already displayed one.
            onFallback()
            return
        }
        val backdrop = displayedBackdrop
        if (backdropState.isShowing && backdrop != null) {
            val transition = activeTransition
            val view = views.musicAlbumBackdrop
            if (transition != null && view?.drawable === transition && transitionAllowed()) {
                showArtworkLayer(view)
            } else {
                showBackdrop(backdrop, allowCrossfade = false)
            }
        } else {
            showFallback()
        }
    }

    fun onResume() {
        if (destroyed) return
        backdropState.resume()
        reapplyPresentation()
    }

    fun onPause() {
        backdropState.pause()
        cancelBackdropWork()
        collapseBackdropTransition()
    }

    fun onDestroy() {
        destroyed = true
        backdropState.pause()
        backdropOperation?.cancel()
        backdropOperation = null
        ownedScope?.cancel()
        cancelBackdropTransition()
        backdropState.clear()
        displayedBackdrop = null
        views.musicAlbumBackdrop?.apply {
            setImageDrawable(null)
            visibility = View.GONE
        }
    }

    fun onTrimMemory() {
        if (destroyed) return
        backdropState.trimMemory()
        cancelBackdropWork()
        if (isActivityDestroyed()) return
        if (backdropState.isShowing) collapseBackdropTransition() else showFallback()
    }

    fun onTransitionPolicyChanged() {
        if (activeTransition != null && !transitionAllowed()) {
            collapseBackdropTransition()
        }
    }

    private fun isArtworkPresentationEnabled(): Boolean =
        MusicBackgroundStylePolicy.isArtworkEnabled(
            animatedMode = animatedBackgroundMode(),
            style = backgroundStyle(),
            hasBackdropView = views.musicAlbumBackdrop != null
        )

    private fun isBackdropHostVisible(): Boolean = views.musicBackdropHost?.isShown != false

    private fun showBackdrop(backdrop: Bitmap, allowCrossfade: Boolean) {
        val backdropView = views.musicAlbumBackdrop ?: return
        cancelBackdropTransition()
        val previous = displayedBackdrop
        if (allowCrossfade && transitionAllowed() && previous != null) {
            val transition = TransitionDrawable(
                arrayOf(
                    BitmapDrawable(backdropView.resources, previous),
                    BitmapDrawable(backdropView.resources, backdrop)
                )
            )
            backdropView.setImageDrawable(transition)
            displayedBackdrop = backdrop
            transition.startTransition(CROSSFADE_DURATION_MS.toInt())
            activeTransition = transition
            val completion = Runnable {
                if (activeTransition === transition && backdropView.drawable === transition) {
                    backdropView.setImageDrawable(transition.getDrawable(1))
                }
                if (activeTransition === transition) {
                    activeTransition = null
                    transitionRunnable = null
                }
            }
            transitionRunnable = completion
            if (!backdropView.postDelayed(completion, CROSSFADE_DURATION_MS)) {
                collapseBackdropTransition()
            }
        } else {
            setBackdropBitmapIfChanged(backdropView, backdrop)
            displayedBackdrop = backdrop
        }
        showArtworkLayer(backdropView)
    }

    private fun showArtworkLayer(backdropView: ImageView) {
        backdropView.visibility = View.VISIBLE
        views.musicAnimatedBackground?.visibility = View.GONE
    }

    private fun setBackdropBitmapIfChanged(view: ImageView, bitmap: Bitmap) {
        // Read the actual presentation so an externally replaced drawable is still restored.
        if ((view.drawable as? BitmapDrawable)?.bitmap !== bitmap) view.setImageBitmap(bitmap)
    }

    private fun showFallback() {
        cancelBackdropTransition()
        displayedBackdrop = null
        views.musicAlbumBackdrop?.apply {
            if (drawable != null) setImageDrawable(null)
            visibility = View.GONE
        }
        views.musicAnimatedBackground?.visibility =
            if (animatedBackgroundMode() == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
    }

    private fun cancelBackdropTransition() {
        val backdropView = views.musicAlbumBackdrop
        transitionRunnable?.let { runnable ->
            if (backdropView != null) backdropView.removeCallbacks(runnable)
        }
        transitionRunnable = null
        activeTransition = null
    }

    private fun cancelBackdropWork() {
        backdropOperation?.cancel()
        backdropOperation = null
    }

    private fun collapseBackdropTransition() {
        val backdropView = views.musicAlbumBackdrop
        val backdrop = displayedBackdrop
        cancelBackdropTransition()
        if (backdropView != null && backdrop != null && backdropView.visibility == View.VISIBLE) {
            setBackdropBitmapIfChanged(backdropView, backdrop)
        }
    }

    private companion object {
        private const val CROSSFADE_DURATION_MS = 220L
    }
}
