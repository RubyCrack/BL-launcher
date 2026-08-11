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
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.views.BlurUtils
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.MusicArtworkPublication
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotStore
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.hardware.apps.AppIconCache
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * HomeAlbumArtController — gestiona el ciclo de vida de la carátula musical.
 *
 * Extraído de HomeActivity (paso 3 del troceado) para aislar:
 *   - 9 variables de estado (palette cache, fallback job, aura blur, hasRealAlbumArt…)
 *   - 11 funciones (actualizarCaratula, aplicarFondoDinamico, aplicarEfectoAura, …)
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
    private val lifecycleScope: LifecycleCoroutineScope,
    private val prefsCache: HomePrefsCache,
    private val profilePrefs: ProfilePrefsManager,
    private val views: HomeViews,
    private val musicManager: MusicManager,
    private val vinylController: HomeVinylController,
    private val fmTunerActive: () -> Boolean,
    private val isActivityDestroyed: () -> Boolean,
    private val onApplyTheme: () -> Unit,
    private val onApplyCanvasMode: () -> Unit,
    private val onApplyProgressColor: (Int) -> Unit,
    private val onSyncLeds: (Int?) -> Unit,
    private val accentColor: () -> Int,
    private val decorativeEffectsAllowed: () -> Boolean = { true },
    private val backdropTransitionAllowed: () -> Boolean = { true }
) {
    private val appContext = context.applicationContext

    private var cachePaletteKey: Long = -1L
    private var cachePaletteResult: HomePaletteExtractor.Result? = null
    private var paletteSolicitadaKey: Long = -1L
    private var dynamicMusicPaletteApplied = false
    private var hasVisibleAlbumArt = false
    private var albumFallbackJob: Job? = null
    private var albumSnapshotReadJob: Job? = null
    private var albumSnapshotWriteJob: Job? = null
    private var radioIconJob: Job? = null
    private var blurJob: Job? = null
    private var paletteJob: Job? = null
    private val handoffState = HomeAlbumArtHandoffState()
    private val acceptedArtworkTracks = HomeAcceptedArtworkTrackState()
    private val fallbackLifecycle = HomeAlbumArtFallbackLifecycleState()
    private val snapshotWriteState = HomeAlbumArtSnapshotWriteState()
    private val snapshotStore = AlbumArtSnapshotStore(appContext)
    private var visibleArtworkKey: AlbumArtSnapshotKey? = null
    private var visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
    private var latestPublication = musicManager.artworkPublicationFlow.value
    private var currentPublicationToken: HomeAlbumArtHandoffState.PublicationToken? = null
    private var pendingRadioIconKey: AlbumArtSnapshotKey? = null
    private var lastRenderedArtwork: RenderedArtwork? = null
    private val backdropController = HomeMusicBackdropController(
        context = appContext,
        lifecycleScope = lifecycleScope,
        views = views,
        animatedBackgroundMode = { prefsCache.animatedBgMode },
        backgroundStyle = { prefsCache.musicBackgroundStyle },
        isActivityDestroyed = isActivityDestroyed,
        transitionAllowed = backdropTransitionAllowed
    )
    private val presentationLifecycle = HomeMusicPresentationLifecycleState()
    private val backdropRefreshState = HomeMusicBackdropRefreshState()
    private val blurResourceOwner = HomeMusicBlurResourceOwner(
        cancelBackdropWork = backdropController::onTrimMemory,
        cancelAuraWork = {
            blurJob?.cancel()
            blurJob = null
        },
        cancelPaletteWork = {
            paletteJob?.cancel()
            paletteJob = null
        },
        requestBlurRelease = BlurUtils::releaseAsync
    )

    // ── Puntos de entrada públicos ────────────────────────────────────────

    fun isMusicCanvasActivo(): Boolean =
        MusicBackgroundStylePolicy.areCanvasControlsEnabled(
            animatedMode = prefsCache.animatedBgMode,
            style = prefsCache.musicBackgroundStyle,
            canvasEnabled = prefsCache.musicCanvasBackground
        ) &&
            latestPublication.state.esCaratulaParaPalette &&
            dynamicMusicPaletteApplied &&
            prefsCache.motion.canvas

    fun clearDynamicPalette() {
        dynamicMusicPaletteApplied = false
        backdropController.reapplyPresentation()
    }

    fun onMusicPublication(publication: MusicArtworkPublication) {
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
        if (transition.isReplay) {
            latestPublication = publication
            publication.artwork?.let { bitmap ->
                persistSnapshotIfEligible(key, publication.state, bitmap)
            }
            return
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
        if (clearedVisible) clearVisibleArtwork(clearBackdrop = usesRadioIcon)

        if (usesRadioIcon) {
            if (pendingRadioIconKey != null && pendingRadioIconKey != key) {
                radioIconJob?.cancel()
                radioIconJob = null
                pendingRadioIconKey = null
            }
            albumSnapshotReadJob?.cancel()
            albumSnapshotReadJob = null
            albumFallbackJob?.cancel()
            albumFallbackJob = null
            fallbackLifecycle.clear()
            handoffState.invalidateSnapshotRequests()
            showRadioIcon(
                packageName = publication.source.packageName.ifBlank { key.packageName },
                key = key,
                token = transition.token
            )
            return
        }

        val wasWaitingForRadioIcon = pendingRadioIconKey != null
        radioIconJob?.cancel()
        radioIconJob = null
        pendingRadioIconKey = null
        publication.artwork?.let { bitmap ->
            renderRealArtwork(publication, key, transition.token, bitmap)
            return
        }

        val startsNewHandoff = transition.keyChanged ||
            transition.trackChanged ||
            transition.artworkPresenceChanged ||
            clearedVisible ||
            wasWaitingForRadioIcon
        if (startsNewHandoff) {
            albumSnapshotReadJob?.cancel()
            albumSnapshotReadJob = null
        }
        if (startsNewHandoff || transition.playbackStatusChanged) {
            programarFallbackCaratula(restartDeadline = startsNewHandoff)
        }
        if (startsNewHandoff && !hasVisibleAlbumArt) {
            loadSnapshot(key)
        }
    }

    fun onActiveProfileChanged() {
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
        if (renderedArtwork == lastRenderedArtwork) {
            albumFallbackJob?.cancel()
            albumFallbackJob = null
            albumSnapshotReadJob?.cancel()
            albumSnapshotReadJob = null
            handoffState.onRealArtwork()
            fallbackLifecycle.clear()
            persistSnapshotIfEligible(key, publication.state, bitmap)
            scheduleInactiveFallback(publication.state.playbackStatus)
            return
        }
        lastRenderedArtwork = renderedArtwork
        val isNewSong = acceptedArtworkTracks.onArtwork(
            source = publication.source,
            acceptedRealArtwork = true
        )
        val doCrossfade = decorativeEffectsAllowed() &&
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
            transition.startTransition(350)
            processArtwork(
                bitmap = bitmap,
                state = publication.state,
                key = key,
                token = token,
                setBitmap = false,
                isRealArtwork = true
            )
        } else {
            processArtwork(
                bitmap = bitmap,
                state = publication.state,
                key = key,
                token = token,
                setBitmap = true,
                isRealArtwork = true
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
                aplicarEfectoAura(bitmap)
            }
        }
        backdropController.reapplyPresentation()
    }

    fun onResume() {
        presentationLifecycle.resume()
        fallbackLifecycle.resume()
        backdropController.onResume()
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
        presentationLifecycle.pause()
        fallbackLifecycle.pause()
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        paletteJob?.cancel()
        paletteJob = null
        blurJob?.cancel()
        blurJob = null
        backdropController.onPause()
    }

    fun onDestroy() {
        presentationLifecycle.pause()
        fallbackLifecycle.pause()
        albumFallbackJob?.cancel()
        albumSnapshotReadJob?.cancel()
        albumSnapshotWriteJob?.cancel()
        radioIconJob?.cancel()
        albumFallbackJob = null
        albumSnapshotReadJob = null
        albumSnapshotWriteJob = null
        radioIconJob = null
        pendingRadioIconKey = null
        blurResourceOwner.onDestroy()
        backdropController.onDestroy()
    }

    fun onTrimMemory() {
        albumSnapshotReadJob?.cancel()
        albumSnapshotWriteJob?.cancel()
        albumSnapshotReadJob = null
        albumSnapshotWriteJob = null
        snapshotWriteState.onTrimMemory()
        blurResourceOwner.onUiHidden()
        cachePaletteResult = null
        cachePaletteKey = -1L
        dynamicMusicPaletteApplied = false
    }

    fun onLowMemory() {
        cachePaletteResult = null
        cachePaletteKey = -1L
        blurResourceOwner.onLowMemory()
    }

    fun reevaluateBackdropTransition() {
        backdropController.onTransitionPolicyChanged()
    }

    // ── Lógica interna ────────────────────────────────────────────────────

    private fun processArtwork(
        bitmap: Bitmap,
        state: MusicManager.MusicState,
        key: AlbumArtSnapshotKey,
        token: HomeAlbumArtHandoffState.PublicationToken,
        setBitmap: Boolean = true,
        isRealArtwork: Boolean = true
    ) {
        if (!handoffState.isCurrent(token)) return
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        hasVisibleAlbumArt = true
        visibleArtworkKey = key.takeIf { it.isValid }
        visibleArtworkOwnership = HomeAlbumArtOwnership.MUSIC
        if (isRealArtwork) {
            albumSnapshotReadJob?.cancel()
            albumSnapshotReadJob = null
            handoffState.onRealArtwork()
            fallbackLifecycle.clear()
            persistSnapshotIfEligible(key, state, bitmap)
            if (presentationLifecycle.allowsDecorativeWork) {
                backdropController.onArtwork(bitmap)
            }
        }
        if (setBitmap) views.imgAlbum?.setImageBitmap(bitmap)
        if (presentationLifecycle.allowsDecorativeWork) {
            // FIX-AUDIT-5: solo extraer Palette si el fondo dinámico está activo en modo música.
            if (state.esCaratulaParaPalette && prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC) {
                aplicarFondoDinamico(bitmap)
            } else {
                paletteJob?.cancel()
                dynamicMusicPaletteApplied = false
                views.animatedBackground?.visibility =
                    if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
                onApplyTheme()
                backdropController.reapplyPresentation()
            }
            aplicarEfectoAura(bitmap)
        }
        vinylController.onNewAlbumArt(hasBitmap = true)
    }

    private fun aplicarEfectoAura(bitmap: Bitmap) {
        if (!presentationLifecycle.allowsDecorativeWork) return
        blurJob?.cancel()
        if (
            decorativeEffectsAllowed() &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC &&
            prefsCache.motion.glow
        ) {
            blurJob = lifecycleScope.launch(DispatcherProvider.default) {
                val blurred = BlurUtils.createGlassmorphismAura(appContext, bitmap)
                withContext(DispatcherProvider.mainImmediate) {
                    if (isActive && presentationLifecycle.allowsDecorativeWork) {
                        views.albumGlowView?.setImageBitmap(blurred)
                    }
                }
            }
        } else {
            views.albumGlowView?.setImageDrawable(null)
        }
    }

    private fun loadSnapshot(key: AlbumArtSnapshotKey) {
        if (!key.isValid) return
        val request = handoffState.activate(key)
        albumSnapshotReadJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val cached = snapshotStore.read(key) ?: return@launch
            val token = currentPublicationToken
            if (
                token == null ||
                isActivityDestroyed() ||
                !handoffState.accepts(request) ||
                !handoffState.isCurrent(token)
            ) {
                if (!cached.isRecycled) cached.recycle()
                return@launch
            }
            processArtwork(
                bitmap = cached,
                state = latestPublication.state,
                key = key,
                token = token,
                isRealArtwork = false
            )
            programarFallbackCaratula(restartDeadline = true)
        }
    }

    private fun showRadioIcon(
        packageName: String,
        key: AlbumArtSnapshotKey,
        token: HomeAlbumArtHandoffState.PublicationToken
    ) {
        if (!handoffState.isCurrent(token)) return
        if (
            visibleArtworkOwnership == HomeAlbumArtOwnership.RADIO &&
            visibleArtworkKey == key &&
            views.imgAlbum?.drawable != null
        ) {
            return
        }
        if (radioIconJob?.isActive == true && pendingRadioIconKey == key) return

        AppIconCache[packageName]?.let { icon ->
            renderRadioIcon(icon, key)
            return
        }
        if (packageName.isBlank()) {
            renderRadioIcon(null, key)
            return
        }

        pendingRadioIconKey = key
        radioIconJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val icon = withContext(DispatcherProvider.io) {
                AppIconCache.load(appContext, packageName)
            }
            if (
                isActivityDestroyed() ||
                handoffState.activeKey != key ||
                !latestPublication.state.esRadio
            ) {
                return@launch
            }
            renderRadioIcon(icon, key)
            pendingRadioIconKey = null
        }
    }

    private fun renderRadioIcon(icon: Drawable?, key: AlbumArtSnapshotKey) {
        hasVisibleAlbumArt = false
        visibleArtworkKey = key.takeIf { it.isValid }
        visibleArtworkOwnership = HomeAlbumArtOwnership.RADIO
        lastRenderedArtwork = null
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        if (icon != null) {
            views.imgAlbum?.setImageDrawable(icon)
        } else {
            views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        }
        views.albumGlowView?.setImageDrawable(null)
        views.animatedBackground?.visibility =
            if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        backdropController.onFallback()
        vinylController.onNewAlbumArt(hasBitmap = false)
    }

    private fun programarFallbackCaratula(restartDeadline: Boolean = false) {
        albumFallbackJob?.cancel()
        if (latestPublication.state.esRadio) {
            albumFallbackJob = null
            return
        }
        val delayMs = fallbackLifecycle.nextDelay(
            hasVisibleArtwork = hasVisibleAlbumArt && views.imgAlbum?.drawable != null,
            playbackStatus = latestPublication.state.playbackStatus,
            nowMs = SystemClock.elapsedRealtime(),
            restart = restartDeadline
        )
        if (delayMs == null) {
            albumFallbackJob = null
            return
        }
        albumFallbackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(delayMs)
            val keepVisibleWhilePaused =
                hasVisibleAlbumArt &&
                    views.imgAlbum?.drawable != null &&
                    latestPublication.state.playbackStatus == PlaybackStatus.PAUSED
            if (
                isActive &&
                fallbackLifecycle.canDeliver &&
                !isActivityDestroyed() &&
                !keepVisibleWhilePaused
            ) {
                aplicarPlaceholderMusica()
            }
        }
    }

    private fun aplicarPlaceholderMusica() {
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
        lastRenderedArtwork = null
        fallbackLifecycle.clear()
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        views.animatedBackground?.visibility = if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        backdropController.onFallback()
        views.albumGlowView?.setImageDrawable(null)
    }

    private fun clearVisibleArtwork(clearBackdrop: Boolean) {
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        visibleArtworkOwnership = HomeAlbumArtOwnership.NONE
        lastRenderedArtwork = null
        fallbackLifecycle.clear()
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageDrawable(null)
        views.albumGlowView?.setImageDrawable(null)
        views.animatedBackground?.visibility =
            if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        if (clearBackdrop) {
            backdropController.onFallback()
        } else {
            backdropController.reapplyPresentation()
        }
        vinylController.onNewAlbumArt(hasBitmap = false)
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
        val bitmap = latestPublication.artwork ?: return null
        val rendered = lastRenderedArtwork ?: return null
        return bitmap.takeIf {
            rendered.bitmapIdentity == System.identityHashCode(bitmap) &&
                rendered.bitmapGeneration == bitmap.generationId
        }
    }

    private fun snapshotKeyFor(publication: MusicArtworkPublication): AlbumArtSnapshotKey {
        val profileId = profilePrefs.activeProfile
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
        if (!state.esCaratulaParaPalette || !key.isValid) return
        val write = HomeAlbumArtSnapshotWrite(
            key = key,
            bitmapIdentity = System.identityHashCode(bitmap),
            bitmapGeneration = bitmap.generationId
        )
        val reservation = snapshotWriteState.begin(write) ?: return

        albumSnapshotWriteJob?.cancel()
        albumSnapshotWriteJob = lifecycleScope.launch(DispatcherProvider.io) {
            var success = false
            try {
                success = snapshotStore.write(key, bitmap)
            } finally {
                snapshotWriteState.complete(reservation, success)
            }
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
        if (!presentationLifecycle.allowsDecorativeWork) return
        val key = paletteKey(bitmap)
        cachePaletteResult?.takeIf { cachePaletteKey == key }?.let {
            aplicarPaletteResult(it)
            return
        }

        paletteSolicitadaKey = key
        paletteJob?.cancel()
        paletteJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val result = withContext(DispatcherProvider.default) {
                HomePaletteExtractor.extract(bitmap)
            } ?: return@launch

            if (
                !isActive ||
                isActivityDestroyed() ||
                paletteSolicitadaKey != key ||
                !latestPublication.state.esCaratulaParaPalette ||
                !presentationLifecycle.allowsDecorativeWork
            ) {
                return@launch
            }

            cachePaletteKey = key
            cachePaletteResult = result
            aplicarPaletteResult(result)
        }
    }

    private fun paletteKey(bitmap: Bitmap): Long =
        (System.identityHashCode(bitmap).toLong() shl 32) xor bitmap.generationId.toLong()

    private fun aplicarPaletteResult(result: HomePaletteExtractor.Result) {
        if (isActivityDestroyed()) return
        val mode = prefsCache.animatedBgMode
        
        views.animatedBackground?.visibility = if (mode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        
        if (mode == Prefs.BG_MODE_MUSIC) {
            dynamicMusicPaletteApplied = true
            onApplyCanvasMode()
            views.animatedBackground?.setColores(result.vibrant, result.dimmed)
            // Con wallpaper activo, no tintamos backgroundGradient con el color del álbum: mantenemos
            // la foto + scrim. El gradiente animado del panel musical sí refleja el álbum.
            if (prefsCache.globalDynamicBackground && !LauncherBackgrounds.isWallpaperActive(profilePrefs)) {
                views.backgroundGradient?.setColorFilter(result.dimmed, android.graphics.PorterDuff.Mode.MULTIPLY)
            } else {
                views.backgroundGradient?.clearColorFilter()
            }
            onApplyProgressColor(result.vibrant)
            views.radioWaveView?.setColor(result.vibrant)
            if (decorativeEffectsAllowed()) onSyncLeds(result.led)
        } else {
            dynamicMusicPaletteApplied = false
            onApplyTheme()
            val themeColor = accentColor()
            onApplyProgressColor(themeColor)
            views.radioWaveView?.setColor(themeColor)
            if (decorativeEffectsAllowed()) onSyncLeds(themeColor)
        }
        backdropController.reapplyPresentation()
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
