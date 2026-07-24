package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.palette.graphics.Palette
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.views.BlurUtils
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotPolicy
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotStore
import com.ruben.launcherruby.ui.home.HomePrefsCache
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HomeAlbumArtHandoffState {
    data class Request(
        val key: AlbumArtSnapshotKey,
        val realArtworkVersionAtRequest: Long
    )

    var activeKey: AlbumArtSnapshotKey? = null
        private set

    private var realArtworkVersion = 0L
    private var previousPlaying: Boolean? = null

    fun activate(key: AlbumArtSnapshotKey): Request {
        activeKey = key
        return Request(key, realArtworkVersion)
    }

    fun onRealArtwork() {
        invalidateSnapshotRequests()
    }

    fun invalidateSnapshotRequests() {
        realArtworkVersion++
    }

    fun onPlaybackChanged(isPlaying: Boolean): Boolean {
        val shouldRearmFallback = previousPlaying == false && isPlaying
        previousPlaying = isPlaying
        return shouldRearmFallback
    }

    fun accepts(request: Request): Boolean =
        AlbumArtSnapshotPolicy.accepts(
            requested = request.key,
            active = activeKey,
            realArtworkVersionAtRequest = request.realArtworkVersionAtRequest,
            currentRealArtworkVersion = realArtworkVersion
        )
}

/**
 * HomeAlbumArtController — gestiona el ciclo de vida de la carátula musical.
 *
 * Extraído de HomeActivity (paso 3 del troceado) para aislar:
 *   - 9 variables de estado (palette cache, fallback job, aura blur, hasRealAlbumArt…)
 *   - 11 funciones (actualizarCaratula, aplicarFondoDinamico, aplicarEfectoAura, …)
 *
 * Entrada pública:
 *   - [onAlbumArtReceived]: llamar desde el collector de caratulaFlow.
 *   - [reaplicarFondoMusicalActual]: llamar en onResume.
 *   - [clearDynamicPalette]: llamar cuando un tema explícito aplasta la paleta dinámica.
 *   - [isMusicCanvasActivo]: consultar para decidir el modo canvas del fondo animado.
 *   - [onPause] / [onDestroy] / [onTrimMemory]: delegar callbacks de ciclo de vida.
 */
class HomeAlbumArtController(
    context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val prefsCache: HomePrefsCache,
    private val profilePrefs: ProfilePrefsManager,
    private val views: HomeViews,
    private val musicManager: MusicManager,
    private val stateProvider: () -> MusicManager.MusicState?,
    private val vinylController: HomeVinylController,
    private val fmTunerActive: () -> Boolean,
    private val isActivityDestroyed: () -> Boolean,
    private val onApplyTheme: () -> Unit,
    private val onApplyCanvasMode: () -> Unit,
    private val onApplyProgressColor: (Int) -> Unit,
    private val onSyncLeds: (Int?) -> Unit,
    private val onShowRadioIcon: (String) -> Unit,
    private val accentColor: () -> Int,
    private val decorativeEffectsAllowed: () -> Boolean = { true }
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
    private var blurJob: Job? = null
    private var paletteJob: Job? = null
    private var cacheUltimoTituloCaratula: String? = null
    private val handoffState = HomeAlbumArtHandoffState()
    private val snapshotStore = AlbumArtSnapshotStore(appContext)
    private var visibleArtworkKey: AlbumArtSnapshotKey? = null
    private var lastSnapshotWrite: SnapshotWrite? = null

    // ── Puntos de entrada públicos ────────────────────────────────────────

    fun isMusicCanvasActivo(): Boolean =
        prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC &&
            prefsCache.musicCanvasBackground &&
            stateProvider()?.esCaratulaParaPalette == true &&
            dynamicMusicPaletteApplied &&
            prefsCache.motion.canvas

    fun clearDynamicPalette() {
        dynamicMusicPaletteApplied = false
    }

    fun onMusicStateChanged(state: MusicManager.MusicState) {
        val key = snapshotKeyFor(state)
        val previousKey = handoffState.activeKey
        val shouldRearmFallback = handoffState.onPlaybackChanged(state.reproduciendo)
        if (previousKey == key) {
            if (state.esRadioNativaSinCaratula) {
                albumSnapshotReadJob?.cancel()
                albumSnapshotReadJob = null
                handoffState.invalidateSnapshotRequests()
                procesarNuevaCaratula(null)
            } else if (
                shouldRearmFallback &&
                hasVisibleAlbumArt &&
                views.imgAlbum?.drawable != null &&
                musicManager.caratulaFlow.value == null &&
                albumFallbackJob?.isActive != true
            ) {
                programarFallbackCaratula()
            }
            return
        }

        val request = handoffState.activate(key)
        albumSnapshotReadJob?.cancel()
        albumSnapshotReadJob = null
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        clearArtworkFromDifferentSource(key)

        if (state.esRadioNativaSinCaratula) {
            procesarNuevaCaratula(null)
            return
        }

        programarFallbackCaratula()
        if (!key.isValid) return

        albumSnapshotReadJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            val cached = snapshotStore.read(key) ?: return@launch
            if (isActivityDestroyed() || !handoffState.accepts(request)) {
                if (!cached.isRecycled) cached.recycle()
                return@launch
            }
            procesarNuevaCaratula(cached, isRealArtwork = false)
            visibleArtworkKey = key
            programarFallbackCaratula()
        }
    }

    fun onAlbumArtReceived(bitmap: Bitmap?) {
        val currentTitle = musicManager.state.value.titulo
        val isNewSong = currentTitle != cacheUltimoTituloCaratula
        cacheUltimoTituloCaratula = currentTitle

        val doCrossfade = decorativeEffectsAllowed() &&
            isNewSong &&
            stateProvider()?.reproduciendo == true &&
            !fmTunerActive() &&
            views.imgAlbum?.drawable != null

        if (doCrossfade && bitmap != null) {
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
            procesarNuevaCaratula(bitmap, setBitmap = false)
        } else {
            procesarNuevaCaratula(bitmap, setBitmap = true)
        }
    }

    fun reaplicarFondoMusicalActual() {
        if (prefsCache.animatedBgMode != Prefs.BG_MODE_MUSIC) return
        musicManager.caratulaFlow.value?.let { bitmap ->
            if (stateProvider()?.esCaratulaParaPalette == true) {
                aplicarFondoDinamico(bitmap)
            }
            aplicarEfectoAura(bitmap)
        }
    }

    fun onPause() {
        blurJob?.cancel()
    }

    fun onDestroy() {
        paletteJob?.cancel()
        blurJob?.cancel()
        albumFallbackJob?.cancel()
        albumSnapshotReadJob?.cancel()
        albumSnapshotWriteJob?.cancel()
        albumFallbackJob = null
        albumSnapshotReadJob = null
        albumSnapshotWriteJob = null
    }

    fun onTrimMemory() {
        cachePaletteResult = null
        cachePaletteKey = -1L
        dynamicMusicPaletteApplied = false
    }

    // ── Lógica interna ────────────────────────────────────────────────────

    private fun procesarNuevaCaratula(
        bitmap: Bitmap?,
        setBitmap: Boolean = true,
        isRealArtwork: Boolean = true
    ) {
        if (bitmap != null) {
            albumFallbackJob?.cancel()
            albumFallbackJob = null
            hasVisibleAlbumArt = true
            if (isRealArtwork) {
                albumSnapshotReadJob?.cancel()
                albumSnapshotReadJob = null
                handoffState.onRealArtwork()
                val key = snapshotKeyFor(stateProvider() ?: musicManager.state.value)
                visibleArtworkKey = key.takeIf { it.isValid }
                persistSnapshotIfEligible(key, bitmap)
            }
            if (setBitmap) views.imgAlbum?.setImageBitmap(bitmap)
            // FIX-AUDIT-5: solo extraer Palette si el fondo dinámico está activo en modo música.
            if (stateProvider()?.esCaratulaParaPalette == true && prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC) {
                aplicarFondoDinamico(bitmap)
            } else {
                paletteJob?.cancel()
                dynamicMusicPaletteApplied = false
                views.animatedBackground?.visibility = if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
                onApplyTheme()
            }
            aplicarEfectoAura(bitmap)
        } else {
            manejarSinCaratula()
        }
        vinylController.onNewAlbumArt(hasBitmap = bitmap != null)
    }

    private fun aplicarEfectoAura(bitmap: Bitmap) {
        blurJob?.cancel()
        if (
            decorativeEffectsAllowed() &&
            prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC &&
            prefsCache.motion.glow
        ) {
            blurJob = lifecycleScope.launch(DispatcherProvider.default) {
                val blurred = BlurUtils.createGlassmorphismAura(appContext, bitmap)
                withContext(DispatcherProvider.mainImmediate) {
                    if (isActive) views.albumGlowView?.setImageBitmap(blurred)
                }
            }
        } else {
            views.albumGlowView?.setImageDrawable(null)
        }
    }

    private fun manejarSinCaratula() {
        if (musicManager.esRadioActiva()) {
            albumFallbackJob?.cancel()
            albumFallbackJob = null
            hasVisibleAlbumArt = false
            visibleArtworkKey = null
            onShowRadioIcon(musicManager.state.value.paqueteApp)
            return
        }
        programarFallbackCaratula()
    }

    private fun programarFallbackCaratula() {
        albumFallbackJob?.cancel()
        val delayMs = AlbumArtSnapshotPolicy.missingArtworkDelay(
            hasVisibleArtwork = hasVisibleAlbumArt && views.imgAlbum?.drawable != null,
            isPlaying = stateProvider()?.reproduciendo == true
        )
        if (delayMs == null) {
            albumFallbackJob = null
            return
        }
        albumFallbackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(delayMs)
            val keepVisibleWhilePaused = AlbumArtSnapshotPolicy.missingArtworkDelay(
                hasVisibleArtwork = hasVisibleAlbumArt && views.imgAlbum?.drawable != null,
                isPlaying = stateProvider()?.reproduciendo == true
            ) == null
            if (isActive && !isActivityDestroyed() && !keepVisibleWhilePaused) {
                aplicarPlaceholderMusica()
            }
        }
    }

    private fun aplicarPlaceholderMusica() {
        albumFallbackJob?.cancel()
        albumFallbackJob = null
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        views.animatedBackground?.visibility = if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        views.albumGlowView?.setImageDrawable(null)
    }

    private fun clearArtworkFromDifferentSource(nextKey: AlbumArtSnapshotKey) {
        if (visibleArtworkKey == null || visibleArtworkKey == nextKey) return
        hasVisibleAlbumArt = false
        visibleArtworkKey = null
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageDrawable(null)
        views.albumGlowView?.setImageDrawable(null)
        views.animatedBackground?.visibility =
            if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        vinylController.onNewAlbumArt(hasBitmap = false)
    }

    private fun snapshotKeyFor(state: MusicManager.MusicState): AlbumArtSnapshotKey {
        val packageName = state.paqueteApp.ifBlank {
            profilePrefs.getString(Prefs.Key.MUSICA_PKG_PREF, "")
        }
        return AlbumArtSnapshotKey(profilePrefs.activeProfile, packageName)
    }

    private fun persistSnapshotIfEligible(
        key: AlbumArtSnapshotKey,
        bitmap: Bitmap
    ) {
        if (stateProvider()?.esCaratulaParaPalette != true || !key.isValid) return
        val write = SnapshotWrite(
            key = key,
            bitmapIdentity = System.identityHashCode(bitmap),
            bitmapGeneration = bitmap.generationId
        )
        if (write == lastSnapshotWrite) return

        lastSnapshotWrite = write
        albumSnapshotWriteJob?.cancel()
        albumSnapshotWriteJob = lifecycleScope.launch(DispatcherProvider.io) {
            snapshotStore.write(key, bitmap)
        }
    }

    private fun aplicarFondoDinamico(bitmap: Bitmap) {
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

            if (isActivityDestroyed() || paletteSolicitadaKey != key || stateProvider()?.esCaratulaParaPalette != true) {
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
    }

    private data class SnapshotWrite(
        val key: AlbumArtSnapshotKey,
        val bitmapIdentity: Int,
        val bitmapGeneration: Int
    )
}
