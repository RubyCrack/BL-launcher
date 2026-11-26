package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicArtworkPublication
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

/**
 * HomeAlbumArtController — gestiona el ciclo de vida de la carátula musical.
 *
 * Extraído de HomeActivity (paso 3 del troceado) para aislar la publicación y presentación de
 * carátula. El trabajo/cache de Palette pertenece a [HomeAlbumArtVisualEffectsController],
 * la aplicación de colores a [HomeArtworkPaletteController], el backdrop a
 * [HomeMusicBackdropController] y la liberación global a [HomeMusicBlurResourceOwner].
 *
 * Entrada pública:
 *   - [onMusicPublication]: llamar desde el collector de artworkPublicationFlow.
 *   - [reaplicarFondoMusicalActual]: llamar en onResume.
 *   - [clearDynamicPalette]: llamar cuando un tema explícito aplasta la paleta dinámica.
 *   - [isMusicCanvasActivo]: consultar para decidir el modo canvas del fondo animado.
 *   - [onPause] / [onDestroy] / [onTrimMemory] / [onLowMemory]: delegar lifecycle y memoria.
 */
class HomeAlbumArtController(
    context: Context,
    lifecycleScope: LifecycleCoroutineScope,
    private val prefsCache: HomePrefsCache,
    private val profilePrefs: ProfilePrefsManager,
    private val views: HomeViews,
    private val musicManager: MusicManager,
    private val vinylController: HomeVinylController,
    private val fmTunerActive: () -> Boolean,
    private val isActivityDestroyed: () -> Boolean,
    private val onApplyTheme: () -> Unit,
    private val onApplyCanvasMode: () -> Unit,
    onApplyProgressColor: (Int) -> Unit,
    onSyncLeds: (Int?) -> Unit,
    accentColor: () -> Int,
    onArtworkThemeColorsChanged: (dominantColor: Int?, vibrantColor: Int?) -> Unit = { _, _ -> },
    private val decorativeEffectsAllowed: () -> Boolean = { true },
    private val backdropTransitionAllowed: () -> Boolean = { true },
    private val onRestoreGlobalBackground: () -> Unit = onApplyTheme
) {
    private val appContext = context.applicationContext
    private val asyncCoordinator = HomeAlbumArtAsyncCoordinator.create(
        context = appContext,
        scope = lifecycleScope
    )

    private var suppressedArtworkAccentIdentity: ArtworkIdentity? = null
    private var hasVisibleAlbumArt = false
    private val handoffState = HomeAlbumArtHandoffState()
    private val acceptedArtworkTracks = HomeAcceptedArtworkTrackState()
    private val fallbackLifecycle = HomeAlbumArtFallbackLifecycleState()
    private var visibleArtworkKey: AlbumArtSnapshotKey? = null
    private var visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
    private var observedProfile = profilePrefs.activeProfile
    private var minimumContextRevision = 0L
    private var latestPublication = musicManager.artworkPublicationFlow.value
    private var currentPublicationToken: HomeAlbumArtHandoffState.PublicationToken? = null
    private var lastRenderedArtwork: RenderedArtwork? = null
    private val albumTransition = HomeAlbumArtTransitionCompletion<Drawable>(
        current = { views.imgAlbum?.drawable },
        render = { views.imgAlbum?.setImageDrawable(it) },
        schedule = { runnable, delay -> views.imgAlbum?.postDelayed(runnable, delay) },
        unschedule = { views.imgAlbum?.removeCallbacks(it) }
    )
    private val backdropController = HomeMusicBackdropController(
        views = views,
        animatedBackgroundMode = { prefsCache.animatedBgMode },
        backgroundStyle = { prefsCache.musicBackgroundStyle },
        isActivityDestroyed = isActivityDestroyed,
        transitionAllowed = backdropTransitionAllowed
    )
    private val paletteController = HomeArtworkPaletteController(
        views = views,
        animatedBackgroundMode = { prefsCache.animatedBgMode },
        globalDynamicBackground = { prefsCache.globalDynamicBackground },
        wallpaperActive = { LauncherBackgrounds.isWallpaperActive(profilePrefs) },
        isActivityDestroyed = isActivityDestroyed,
        onApplyTheme = onApplyTheme,
        onApplyCanvasMode = onApplyCanvasMode,
        onApplyProgressColor = onApplyProgressColor,
        onSyncLeds = onSyncLeds,
        accentColor = accentColor,
        onArtworkThemeColorsChanged = onArtworkThemeColorsChanged,
        decorativeEffectsAllowed = decorativeEffectsAllowed,
        reapplyBackdrop = backdropController::reapplyPresentation,
        backgroundStyle = { prefsCache.musicBackgroundStyle },
        onRestoreGlobalBackground = onRestoreGlobalBackground
    )
    private val presentationLifecycle = HomeMusicPresentationLifecycleState()
    private val backdropRefreshState = HomeMusicBackdropRefreshState()
    private val visualEffectsController = HomeAlbumArtVisualEffectsController(scope = lifecycleScope)
    private val blurResourceOwner = HomeMusicBlurResourceOwner(
        cancelBackdropWork = backdropController::onTrimMemory,
        onVisualEffectsUiHidden = visualEffectsController::onMemoryPressure,
        onVisualEffectsLowMemory = visualEffectsController::onMemoryPressure,
        onVisualEffectsDestroy = visualEffectsController::onDestroy
    )
    private val backdropHostGlobalLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        refreshBackdropForHostPresentationChange()
    }
    private val backdropHostAttachStateListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            if (view === observedBackdropHost) {
                lastBackdropHostShown = false
                registerBackdropHostGlobalLayoutListener(view)
                refreshBackdropForHostPresentationChange()
            }
        }
        override fun onViewDetachedFromWindow(view: View) {
            if (view === observedBackdropHost) {
                removeBackdropHostGlobalLayoutListener()
                lastBackdropHostShown = false
            }
        }
    }
    private var observedBackdropHost: View? = null
    private var observedBackdropHostTree: ViewTreeObserver? = null
    private var lastBackdropHostShown = false
    private var lastBackdropHostWidth = -1
    private var lastBackdropHostHeight = -1

    init { ensureBackdropHostListener() }

    private fun ensureBackdropHostListener() {
        val host = views.musicBackdropHost ?: return
        if (observedBackdropHost === host) {
            if (host.isAttachedToWindow && observedBackdropHostTree == null) {
                registerBackdropHostGlobalLayoutListener(host)
                refreshBackdropForHostPresentationChange()
            }
            return
        }
        observedBackdropHost?.removeOnAttachStateChangeListener(backdropHostAttachStateListener)
        removeBackdropHostGlobalLayoutListener()
        observedBackdropHost = host
        lastBackdropHostShown = false
        lastBackdropHostWidth = -1
        lastBackdropHostHeight = -1
        host.addOnAttachStateChangeListener(backdropHostAttachStateListener)
        if (host.isAttachedToWindow) {
            registerBackdropHostGlobalLayoutListener(host)
            refreshBackdropForHostPresentationChange()
        }
    }

    private fun registerBackdropHostGlobalLayoutListener(host: View) {
        removeBackdropHostGlobalLayoutListener()
        val tree = host.viewTreeObserver.takeIf { it.isAlive } ?: return
        observedBackdropHostTree = tree
        tree.addOnGlobalLayoutListener(backdropHostGlobalLayoutListener)
    }

    private fun removeBackdropHostGlobalLayoutListener() {
        val tree = observedBackdropHostTree?.takeIf { it.isAlive }
            ?: observedBackdropHost?.viewTreeObserver?.takeIf { it.isAlive }
        tree?.removeOnGlobalLayoutListener(backdropHostGlobalLayoutListener)
        observedBackdropHostTree = null
    }

    private fun refreshBackdropForHostPresentationChange() {
        val host = observedBackdropHost ?: return
        val isShown = host.isShown
        val wasShown = lastBackdropHostShown
        lastBackdropHostShown = isShown
        if (!isShown) {
            lastBackdropHostWidth = -1
            lastBackdropHostHeight = -1
            if (wasShown) currentRealArtwork()?.let(backdropController::onArtwork)
            return
        }
        val width = host.width
        val height = host.height
        if (wasShown && width == lastBackdropHostWidth && height == lastBackdropHostHeight) return
        lastBackdropHostWidth = width
        lastBackdropHostHeight = height
        if (!MusicBackgroundStylePolicy.isArtworkEnabled(
                prefsCache.animatedBgMode,
                prefsCache.musicBackgroundStyle,
                views.musicAlbumBackdrop != null
            )
        ) {
            return
        }
        if (presentationLifecycle.allowsDecorativeWork) {
            currentRealArtwork()?.let(backdropController::onArtwork)
        }
    }

    private fun setMusicGradientVisibility(visibility: Int) {
        val global = views.animatedBackground
        global?.visibility = if (
            visibility == View.VISIBLE ||
            (global !== views.musicAnimatedBackground && views.backgroundGradient == null)
        ) View.VISIBLE else visibility
        views.musicAnimatedBackground?.takeIf { it !== global }?.visibility = visibility
    }

    private fun clearVisualEffectsAndApplyStaticGradient() {
        visualEffectsController.cancelPalette()
        paletteController.resetDynamicPalette()
        setMusicGradientVisibility(if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE)
        onApplyTheme()
    }

    // ── Puntos de entrada públicos ────────────────────────────────────────

    fun isMusicCanvasActivo(): Boolean =
        MusicBackgroundStylePolicy.areCanvasControlsEnabled(
            animatedMode = prefsCache.animatedBgMode,
            style = prefsCache.musicBackgroundStyle,
            canvasEnabled = prefsCache.musicCanvasBackground
        ) &&
            latestPublication.state.esCaratulaParaPalette &&
            paletteController.dynamicMusicPaletteApplied &&
            prefsCache.motion.canvas

    fun clearDynamicPalette() {
        paletteController.resetDynamicPalette()
        paletteController.clearArtworkThemeColors()
        backdropController.reapplyPresentation()
    }

    /** Clears the dashboard accent when its graphics or animated-background mode changes. */
    fun clearArtworkThemeColor() {
        paletteController.clearArtworkThemeColors()
    }

    /** Keeps the selected theme visible until the current track supplies different artwork. */
    fun suppressArtworkThemeColorForCurrentArtwork() {
        suppressedArtworkAccentIdentity = currentRealArtwork()?.let(::artworkIdentity)
        paletteController.clearArtworkThemeColors()
    }

    fun onMusicPublication(publication: MusicArtworkPublication) {
        retirePreviousProfile()
        if (publication.source.profileId != profilePrefs.activeProfile ||
            publication.source.contextRevision < minimumContextRevision) return
        ensureBackdropHostListener()
        val key = snapshotKeyFor(publication)
        val renderSignature = HomeAlbumArtRenderSignature(
            usesRadioIcon = publication.state.esRadio && publication.artwork == null,
            esCaratulaParaPalette = publication.state.esCaratulaParaPalette
        )
        val transition = handoffState.onPublication(
            source = publication.source,
            key = key,
            nextPlaybackStatus = publication.state.playbackStatus,
            hasRealArtwork = publication.artwork != null,
            renderSignature = renderSignature
        ) ?: return
        val artworkChanged = transition.keyChanged || transition.trackChanged
        if (artworkChanged) visualEffectsController.cancelPalette()
        if (artworkChanged || !publication.state.esCaratulaParaPalette || publication.artwork == null) {
            paletteController.clearArtworkThemeColors()
        }
        if (transition.isReplay) {
            latestPublication = publication
            publication.artwork?.let { bitmap ->
                persistSnapshotIfEligible(key, publication.state, bitmap)
            }
            return
        }

        if (transition.trackChanged) {
            suppressedArtworkAccentIdentity = null
        }
        latestPublication = publication
        currentPublicationToken = transition.token
        val usesRadioIcon = renderSignature.usesRadioIcon
        val clearedVisible = (publication.artwork != null || usesRadioIcon) &&
            HomeAlbumArtTransitionPolicy.shouldClearVisible(
                previousKey = visibleArtworkKey,
                nextKey = key,
                visibleOwnership = visibleArtworkOwnership,
                nextUsesRadioIcon = usesRadioIcon
            )
        if (clearedVisible) clearVisibleArtwork(clearBackdrop = usesRadioIcon, notifyVinyl = publication.artwork == null)

        if (usesRadioIcon) {
            asyncCoordinator.cancelSnapshotRead()
            asyncCoordinator.cancelFallback()
            fallbackLifecycle.clear()
            handoffState.invalidateSnapshotRequests()
            showRadioIcon(
                packageName = publication.source.packageName.ifBlank { key.packageName },
                key = key,
                token = transition.token
            )
            return
        }

        val wasWaitingForRadioIcon = asyncCoordinator.hasPendingRadioIcon
        publication.artwork?.let { bitmap ->
            asyncCoordinator.cancelSnapshotRead()
            asyncCoordinator.cancelRadioIcon()
            asyncCoordinator.cancelFallback()
            renderRealArtwork(publication, key, transition.token, bitmap)
            return
        }
        asyncCoordinator.cancelRadioIcon()

        val startsNewHandoff = transition.keyChanged ||
            transition.trackChanged ||
            transition.artworkPresenceChanged ||
            clearedVisible ||
            wasWaitingForRadioIcon
        if (startsNewHandoff) {
            asyncCoordinator.cancelSnapshotRead()
        }
        if (startsNewHandoff || transition.playbackStatusChanged) {
            programarFallbackCaratula(restartDeadline = startsNewHandoff)
        }
        if (startsNewHandoff && !hasVisibleAlbumArt) {
            loadSnapshot(key)
        }
    }

    private fun retirePreviousProfile() {
        if (observedProfile != profilePrefs.activeProfile) {
            observedProfile = profilePrefs.activeProfile
            minimumContextRevision = maxOf(minimumContextRevision, latestPublication.source.contextRevision + 1)
            asyncCoordinator.cancelSnapshotRead()
            asyncCoordinator.cancelRadioIcon()
            asyncCoordinator.cancelFallback()
            handoffState.invalidateSnapshotRequests()
            visualEffectsController.cancelPalette()
            paletteController.clearArtworkThemeColors()
            clearVisibleArtwork(clearBackdrop = true)
        }
    }

    fun onActiveProfileChanged() {
        suppressArtworkThemeColorForCurrentArtwork()
        retirePreviousProfile()
        onMusicPublication(musicManager.artworkPublicationFlow.value)
        refreshBackdropPresentation()
    }

    private fun renderRealArtwork(
        publication: MusicArtworkPublication,
        key: AlbumArtSnapshotKey,
        token: HomeAlbumArtHandoffState.PublicationToken,
        bitmap: Bitmap
    ) {
        if (!handoffState.isCurrent(token)) return
        val renderedArtwork = RenderedArtwork(
            key = key,
            packageName = publication.source.packageName,
            title = publication.source.title,
            artist = publication.source.artist,
            album = publication.source.album,
            bitmapIdentity = System.identityHashCode(bitmap),
            bitmapGeneration = bitmap.generationId,
            esCaratulaParaPalette = publication.state.esCaratulaParaPalette
        )
        if (renderedArtwork == lastRenderedArtwork && acceptedArtworkTracks.belongsTo(publication.source)) {
            asyncCoordinator.cancelFallback()
            asyncCoordinator.cancelSnapshotRead()
            handoffState.onRealArtwork()
            fallbackLifecycle.clear()
            persistSnapshotIfEligible(key, publication.state, bitmap)
            scheduleInactiveFallback(publication.state.playbackStatus)
            return
        }
        albumTransition.settle()
        lastRenderedArtwork = renderedArtwork
        val isNewSong = acceptedArtworkTracks.onArtwork(
            source = publication.source,
            acceptedRealArtwork = true
        )
        val doCrossfade = backdropTransitionAllowed() &&
            presentationLifecycle.allowsDecorativeWork &&
            isNewSong &&
            publication.state.reproduciendo &&
            !fmTunerActive() &&
            views.imgAlbum?.drawable != null

        if (doCrossfade) {
            val currentDrawable = views.imgAlbum?.drawable
            val oldDrawable = if (currentDrawable is TransitionDrawable) {
                currentDrawable.getDrawable(1).constantState?.newDrawable()?.mutate()
            } else {
                currentDrawable?.constantState?.newDrawable()?.mutate()
            } ?: ColorDrawable(Color.TRANSPARENT)
            val newDrawable = BitmapDrawable(appContext.resources, bitmap)
            val transition = TransitionDrawable(arrayOf(oldDrawable, newDrawable))
            transition.isCrossFadeEnabled = true
            views.imgAlbum?.setImageDrawable(transition)
            val duration = vinylController.artworkTransitionDurationMs
            transition.startTransition(duration.toInt())
            albumTransition.start(transition, newDrawable, duration)
            processArtwork(
                bitmap = bitmap,
                state = publication.state,
                key = key,
                token = token,
                setBitmap = false,
                isRealArtwork = true,
                isNewTrack = isNewSong
            )
        } else {
            processArtwork(
                bitmap = bitmap,
                state = publication.state,
                key = key,
                token = token,
                setBitmap = true,
                isRealArtwork = true,
                isNewTrack = isNewSong
            )
        }
        scheduleInactiveFallback(publication.state.playbackStatus)
    }

    private fun scheduleInactiveFallback(playbackStatus: PlaybackStatus) {
        if (
            playbackStatus == PlaybackStatus.IDLE ||
            playbackStatus == PlaybackStatus.DISCONNECTED
        ) {
            programarFallbackCaratula(restartDeadline = true)
        }
    }

    fun reaplicarFondoMusicalActual() {
        val currentArtwork = currentRealArtwork()
        if (
            presentationLifecycle.allowsDecorativeWork &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC
        ) {
            currentArtwork?.let { bitmap ->
                if (latestPublication.state.esCaratulaParaPalette) {
                    aplicarFondoDinamico(bitmap)
                }
            }
        }
        backdropController.reapplyPresentation()
    }

    fun onResume() {
        if (!JancarMcuEventMonitor.state.value.powerAwake) return
        ensureBackdropHostListener()
        presentationLifecycle.resume()
        fallbackLifecycle.resume()
        backdropController.onResume()
        visualEffectsController.onResume()
        onMusicPublication(musicManager.artworkPublicationFlow.value)
        refreshBackdropPresentation()
        if (
            fallbackLifecycle.shouldRearmOnResume(
                hasRealArtwork = latestPublication.artwork != null,
                playbackStatus = latestPublication.state.playbackStatus
            )
        ) {
            programarFallbackCaratula(restartDeadline = false)
        }
    }

    fun onPause() {
        albumTransition.settle()
        presentationLifecycle.pause()
        fallbackLifecycle.pause()
        asyncCoordinator.cancelFallback()
        visualEffectsController.onPause()
        backdropController.onPause()
    }

    fun onDestroy() {
        albumTransition.cancel()
        observedBackdropHost?.removeOnAttachStateChangeListener(backdropHostAttachStateListener)
        removeBackdropHostGlobalLayoutListener()
        observedBackdropHost = null
        lastBackdropHostWidth = -1
        lastBackdropHostHeight = -1
        views.imgAlbum?.setImageDrawable(null)
        presentationLifecycle.pause()
        fallbackLifecycle.pause()
        asyncCoordinator.onDestroy()
        blurResourceOwner.onDestroy()
        backdropController.onDestroy()
    }

    /** Re-renders accepted artwork after a performance cruise strip becomes visible. */
    fun onBackdropHostVisibilityChanged() {
        ensureBackdropHostListener()
        refreshBackdropForHostPresentationChange()
    }

    fun onTrimMemory() {
        asyncCoordinator.onTrimMemory()
        blurResourceOwner.onUiHidden()
        paletteController.resetDynamicPalette()
        suppressedArtworkAccentIdentity = null
        paletteController.clearArtworkThemeColors()
        onApplyCanvasMode()
    }

    fun onLowMemory() {
        asyncCoordinator.onTrimMemory()
        blurResourceOwner.onLowMemory()
        backdropController.onFallback()
        paletteController.resetDynamicPalette()
        suppressedArtworkAccentIdentity = null
        paletteController.clearArtworkThemeColors()
        onApplyCanvasMode()
    }

    fun reevaluateBackdropTransition() {
        if (!backdropTransitionAllowed()) albumTransition.settle()
        backdropController.onTransitionPolicyChanged()
    }

    // ── Lógica interna ────────────────────────────────────────────────────

    private fun processArtwork(
        bitmap: Bitmap,
        state: MusicManager.MusicState,
        key: AlbumArtSnapshotKey,
        token: HomeAlbumArtHandoffState.PublicationToken,
        setBitmap: Boolean = true,
        isRealArtwork: Boolean = true,
        isNewTrack: Boolean = false
    ) {
        if (key.profileId != profilePrefs.activeProfile || !handoffState.isCurrent(token)) return
        if (!isRealArtwork || !state.esCaratulaParaPalette) {
            paletteController.clearArtworkThemeColors()
        }
        val incomingArtworkIdentity = artworkIdentity(bitmap)
        if (suppressedArtworkAccentIdentity != null &&
            suppressedArtworkAccentIdentity != incomingArtworkIdentity
        ) {
            suppressedArtworkAccentIdentity = null
        }
        asyncCoordinator.cancelFallback()
        hasVisibleAlbumArt = true
        visibleArtworkKey = key.takeIf { it.isValid }
        visibleArtworkOwnership = HomeAlbumArtOwnership.MUSIC
        if (isRealArtwork) {
            asyncCoordinator.cancelSnapshotRead()
            asyncCoordinator.cancelRadioIcon()
            handoffState.onRealArtwork()
            fallbackLifecycle.clear()
            persistSnapshotIfEligible(key, state, bitmap)
            if (presentationLifecycle.allowsDecorativeWork) {
                backdropController.onArtwork(bitmap)
            }
        }
        if (setBitmap) {
            albumTransition.cancel()
            views.imgAlbum?.setImageBitmap(bitmap)
        }
        if (presentationLifecycle.allowsDecorativeWork) {
            // FIX-AUDIT-5: solo extraer Palette si el fondo dinámico está activo en modo música.
            if (state.esCaratulaParaPalette && prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC) {
                aplicarFondoDinamico(bitmap)
            } else {
                visualEffectsController.cancelPalette()
                clearVisualEffectsAndApplyStaticGradient()
                backdropController.reapplyPresentation()
            }
        }
        vinylController.onNewAlbumArt(hasBitmap = true, isNewTrack = isNewTrack)
    }

    private fun loadSnapshot(key: AlbumArtSnapshotKey) {
        if (!key.isValid) return
        val request = handoffState.activate(key)
        asyncCoordinator.readSnapshot(
            key = key,
            canDeliver = {
                val token = currentPublicationToken
                token != null && key.profileId == profilePrefs.activeProfile && !isActivityDestroyed() &&
                    handoffState.accepts(request) && handoffState.isCurrent(token)
            }
        ) { cached ->
            val token = currentPublicationToken
            if (token == null) {
                if (!cached.isRecycled) cached.recycle()
                return@readSnapshot
            }
            processArtwork(bitmap = cached, state = latestPublication.state, key = key, token = token, isRealArtwork = false)
            programarFallbackCaratula(restartDeadline = true)
        }
    }

    private fun showRadioIcon(
        packageName: String,
        key: AlbumArtSnapshotKey,
        token: HomeAlbumArtHandoffState.PublicationToken
    ) {
        if (!handoffState.isCurrent(token)) return
        if (visibleArtworkOwnership == HomeAlbumArtOwnership.RADIO &&
            visibleArtworkKey == key && views.imgAlbum?.drawable != null
        ) return
        val request = HomeAlbumArtRadioRequest(packageName = packageName, key = key, publicationToken = token)
        if (packageName.isBlank()) {
            asyncCoordinator.cancelRadioIcon()
            renderRadioIcon(null, key)
            return
        }

        asyncCoordinator.requestRadioIcon(
            request = request,
            canDeliver = {
                key.profileId == profilePrefs.activeProfile && !isActivityDestroyed() && handoffState.isCurrent(token) &&
                    handoffState.activeKey == key && latestPublication.state.esRadio
            }
        ) { icon ->
            renderRadioIcon(icon, key)
        }
    }

    private fun renderRadioIcon(icon: Drawable?, key: AlbumArtSnapshotKey) {
        albumTransition.cancel()
        hasVisibleAlbumArt = false
        visibleArtworkKey = key.takeIf { it.isValid }
        visibleArtworkOwnership = HomeAlbumArtOwnership.RADIO
        lastRenderedArtwork = null
        clearVisualEffectsAndApplyStaticGradient()
        if (icon != null) views.imgAlbum?.setImageDrawable(icon) else views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        backdropController.onFallback()
        vinylController.onNewAlbumArt(hasBitmap = false, isNewTrack = false)
    }

    private fun programarFallbackCaratula(restartDeadline: Boolean = false) {
        asyncCoordinator.cancelFallback()
        if (latestPublication.state.esRadio) return
        val delayMs = fallbackLifecycle.nextDelay(
            hasVisibleArtwork = hasVisibleAlbumArt && views.imgAlbum?.drawable != null &&
                (latestPublication.state.playbackStatus != PlaybackStatus.PAUSED || hasCurrentTrackArtwork()),
            playbackStatus = latestPublication.state.playbackStatus,
            nowMs = SystemClock.elapsedRealtime(),
            restart = restartDeadline
        ) ?: return
        asyncCoordinator.scheduleFallback(
            delayMs = delayMs,
            canDeliver = {
                val keepVisibleWhilePaused = hasCurrentTrackArtwork() &&
                    latestPublication.state.playbackStatus == PlaybackStatus.PAUSED
                fallbackLifecycle.canDeliver && latestPublication.source.profileId == profilePrefs.activeProfile && !isActivityDestroyed() && !keepVisibleWhilePaused
            }
        ) { aplicarPlaceholderMusica() }
    }

    private fun hasCurrentTrackArtwork(): Boolean =
        hasVisibleAlbumArt && views.imgAlbum?.drawable != null &&
            lastRenderedArtwork?.key == snapshotKeyFor(latestPublication) &&
            acceptedArtworkTracks.belongsTo(latestPublication.source)

    private fun aplicarPlaceholderMusica() {
        albumTransition.cancel()
        asyncCoordinator.cancelFallback()
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
        lastRenderedArtwork = null
        fallbackLifecycle.clear()
        clearVisualEffectsAndApplyStaticGradient()
        views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        backdropController.onFallback()
        vinylController.onNewAlbumArt(hasBitmap = false, isNewTrack = false)
    }

    private fun clearVisibleArtwork(clearBackdrop: Boolean, notifyVinyl: Boolean = true) {
        albumTransition.cancel()
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
        lastRenderedArtwork = null
        fallbackLifecycle.clear()
        clearVisualEffectsAndApplyStaticGradient()
        views.imgAlbum?.setImageDrawable(null)
        if (clearBackdrop) {
            backdropController.onFallback()
        } else {
            backdropController.reapplyPresentation()
        }
        if (notifyVinyl) vinylController.onNewAlbumArt(hasBitmap = false, isNewTrack = false)
    }

    private fun refreshBackdropPresentation() {
        val currentArtwork = currentRealArtwork()
        when (
            backdropRefreshState.resolve(
                nextPresentationKey = HomeMusicBackdropPresentationKey(
                    profileId = profilePrefs.activeProfile,
                    animatedMode = prefsCache.animatedBgMode,
                    backgroundStyle = prefsCache.musicBackgroundStyle
                ),
                hasCurrentRealArtwork = currentArtwork != null
            )
        ) {
            HomeMusicBackdropRefreshAction.KEEP_CURRENT -> Unit
            HomeMusicBackdropRefreshAction.SUBMIT_ARTWORK ->
                backdropController.onStyleOrProfileChanged(currentArtwork)
            HomeMusicBackdropRefreshAction.FALLBACK -> backdropController.onFallback()
        }
        backdropController.reapplyPresentation()
    }

    private fun currentRealArtwork(): Bitmap? {
        if (latestPublication.source.profileId != profilePrefs.activeProfile) return null
        val bitmap = latestPublication.artwork ?: return null
        val rendered = lastRenderedArtwork ?: return null
        return bitmap.takeIf {
            rendered.bitmapIdentity == System.identityHashCode(bitmap) &&
                rendered.bitmapGeneration == bitmap.generationId
        }
    }

    private fun snapshotKeyFor(publication: MusicArtworkPublication): AlbumArtSnapshotKey {
        val profileId = publication.source.profileId
        val packageName = publication.source.packageName.ifBlank {
            profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, "")
        }
        return AlbumArtSnapshotKey(profileId, packageName)
    }

    private fun persistSnapshotIfEligible(
        key: AlbumArtSnapshotKey,
        state: MusicManager.MusicState,
        bitmap: Bitmap
    ) {
        if (key.profileId != profilePrefs.activeProfile || !state.esCaratulaParaPalette || !key.isValid) return
        val write = HomeAlbumArtSnapshotWrite(
            key = key,
            bitmapIdentity = System.identityHashCode(bitmap),
            bitmapGeneration = bitmap.generationId
        )
        asyncCoordinator.writeSnapshot(write, bitmap)
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        if (!presentationLifecycle.allowsDecorativeWork) return
        val key = snapshotKeyFor(latestPublication)
        val track = latestPublication.source.trackIdentity()
        visualEffectsController.requestPalette(
            identity = artworkIdentity(bitmap),
            produce = { HomePaletteExtractor.extract(bitmap) },
            canDeliver = {
                !isActivityDestroyed() && key.profileId == profilePrefs.activeProfile &&
                    snapshotKeyFor(latestPublication) == key &&
                    latestPublication.source.trackIdentity() == track &&
                    latestPublication.state.esCaratulaParaPalette &&
                    presentationLifecycle.allowsDecorativeWork
            },
            onReady = ::aplicarPaletteResult
        )
    }

    private fun artworkIdentity(bitmap: Bitmap) = ArtworkIdentity(
        bitmapIdentity = System.identityHashCode(bitmap),
        generationId = bitmap.generationId
    )

    private fun aplicarPaletteResult(result: HomePaletteExtractor.Result) {
        paletteController.apply(result, acceptedRealArtwork = hasAcceptedRealArtworkForPalette())
    }

    private fun hasAcceptedRealArtworkForPalette(): Boolean {
        if (!latestPublication.state.esCaratulaParaPalette) return false
        val rendered = lastRenderedArtwork ?: return false
        val currentArtwork = currentRealArtwork() ?: return false
        return rendered.esCaratulaParaPalette &&
            rendered.key == snapshotKeyFor(latestPublication) &&
            visibleArtworkOwnership == HomeAlbumArtOwnership.MUSIC &&
            artworkIdentity(currentArtwork) != suppressedArtworkAccentIdentity
    }

    private data class RenderedArtwork(
        val key: AlbumArtSnapshotKey,
        val packageName: String,
        val title: String,
        val artist: String,
        val album: String,
        val bitmapIdentity: Int,
        val bitmapGeneration: Int,
        val esCaratulaParaPalette: Boolean
    )
}

/** Retires both layers of a completed crossfade without overwriting a newer presentation. */
internal class HomeAlbumArtTransitionCompletion<T : Any>(
    private val current: () -> T?,
    private val render: (T) -> Unit,
    private val schedule: (Runnable, Long) -> Unit,
    private val unschedule: (Runnable) -> Unit
) {
    private var completion: Runnable? = null
    private var settleAction: (() -> Unit)? = null

    fun start(transition: T, finalDrawable: T, durationMs: Long) {
        cancel()
        val settle = { if (current() === transition) render(finalDrawable) }
        val callback = object : Runnable {
            override fun run() {
                if (completion !== this) return
                completion = null
                settleAction = null
                settle()
            }
        }
        settleAction = settle
        completion = callback
        schedule(callback, durationMs)
    }

    fun settle() {
        val action = settleAction
        cancel()
        action?.invoke()
    }

    fun cancel() {
        completion?.let(unschedule)
        completion = null
        settleAction = null
    }
}
