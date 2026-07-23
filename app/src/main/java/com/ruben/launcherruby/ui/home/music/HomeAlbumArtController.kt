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
    private var hasRealAlbumArt = false
    private var albumFallbackJob: Job? = null
    private var blurJob: Job? = null
    private var paletteJob: Job? = null
    private var cacheUltimoTituloCaratula: String? = null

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
        if (stateProvider()?.esCaratulaParaPalette == true) {
            musicManager.caratulaFlow.value?.let { bitmap ->
                aplicarFondoDinamico(bitmap)
                aplicarEfectoAura(bitmap)
            }
        }
    }

    fun onPause() {
        blurJob?.cancel()
    }

    fun onDestroy() {
        paletteJob?.cancel()
        blurJob?.cancel()
        albumFallbackJob?.cancel()
        albumFallbackJob = null
    }

    fun onTrimMemory() {
        cachePaletteResult = null
        cachePaletteKey = -1L
        dynamicMusicPaletteApplied = false
    }

    // ── Lógica interna ────────────────────────────────────────────────────

    private fun procesarNuevaCaratula(bitmap: Bitmap?, setBitmap: Boolean = true) {
        if (bitmap != null) {
            albumFallbackJob?.cancel()
            hasRealAlbumArt = true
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
            hasRealAlbumArt = false
            onShowRadioIcon(musicManager.state.value.paqueteApp)
            return
        }
        if (debeMantenerCaratulaDuranteTransicion()) {
            programarFallbackCaratula()
            return
        }
        aplicarPlaceholderMusica()
    }

    private fun debeMantenerCaratulaDuranteTransicion(): Boolean =
        stateProvider()?.reproduciendo == true &&
            hasRealAlbumArt &&
            !fmTunerActive() &&
            views.imgAlbum?.drawable != null

    private fun programarFallbackCaratula() {
        albumFallbackJob?.cancel()
        albumFallbackJob = lifecycleScope.launch(DispatcherProvider.mainImmediate) {
            delay(ALBUM_ART_HANDOFF_TIMEOUT_MS)
            if (isActive && !isActivityDestroyed() && debeMantenerCaratulaDuranteTransicion()) {
                aplicarPlaceholderMusica()
            }
        }
    }

    private fun aplicarPlaceholderMusica() {
        albumFallbackJob?.cancel()
        hasRealAlbumArt = false
        paletteJob?.cancel()
        blurJob?.cancel()
        dynamicMusicPaletteApplied = false
        views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
        views.animatedBackground?.visibility = if (prefsCache.animatedBgMode == Prefs.BG_MODE_OFF) View.GONE else View.VISIBLE
        onApplyTheme()
        views.albumGlowView?.setImageDrawable(null)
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

    companion object {
        private const val ALBUM_ART_HANDOFF_TIMEOUT_MS = 8_000L
    }
}
