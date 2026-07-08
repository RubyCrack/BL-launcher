package com.ruben.launcherruby.ui.home.dashboard

import android.graphics.Bitmap
import android.view.View
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.MusicUiState

/**
 * Cruise panel del dashboard "performance" (modo safety): mini-player de música que
 * ocupa la mitad inferior del panel izquierdo, bajo el SafeRouteView compacto
 * (radar + range + badge LOG). Aprovecha el espacio que el SafeRouteView deja vacío
 * casi siempre ("Vía libre").
 *
 * Reutiliza la infra de música existente en lugar de reconstruirla: los datos llegan
 * de los mismos colectores globales que alimentan el widget del dashboard "card"
 * (viewModel.musicUiState → [onMusicUi]; musicManager.caratulaFlow → [onAlbumArt]) y
 * las acciones van directas a [MusicManager] (idénticas al widget card:
 * togglePlayPause / siguiente / anterior, que ya enrutan radio internamente).
 *
 * Interacción (spec 2026-07-08): el fondo del strip alterna play/pause; los botones
 * ⏮/⏭ consumen su propio toque (no disparan el toggle). No hay botón play/pause
 * dedicado para ahorrar ancho. Sigue el patrón Home*Controller (regla #5).
 */
class HomeCruisePanelController(
    private val binding: ActivityHomePerformanceBinding,
    private val musicManager: MusicManager,
) {
    private var cacheText: String? = null

    /** Cablea los gestos del strip. Llamar una vez tras inflar el binding Performance. */
    fun bind() {
        // Fondo del strip = play/pause. Los ImageButton ⏮/⏭ consumen su propio toque.
        binding.cruiseMusicStripPerf.setOnClickListener { musicManager.togglePlayPause() }
        binding.btnPrevCruise.setOnClickListener { musicManager.anterior() }
        binding.btnNextCruise.setOnClickListener { musicManager.siguiente() }
    }

    /** Título/artista desde el mismo MusicUiState que el widget card. */
    fun onMusicUi(uiState: MusicUiState) {
        val key = "${uiState.tituloMostrable}|${uiState.subtituloMostrable}"
        if (key == cacheText) return
        binding.txtTitleCruise.text = uiState.tituloMostrable.ifBlank { "--" }
        binding.txtArtistCruise.text = uiState.subtituloMostrable
        binding.txtArtistCruise.visibility =
            if (uiState.subtituloMostrable.isBlank()) View.GONE else View.VISIBLE
        cacheText = key
    }

    /** Carátula desde musicManager.caratulaFlow (ya decodificada fuera del hilo principal). */
    fun onAlbumArt(bitmap: Bitmap?) {
        if (bitmap != null) {
            binding.albumArtCruise.setImageBitmap(bitmap)
        } else {
            binding.albumArtCruise.setImageDrawable(null)
        }
    }

    /** El strip comparte el gating de safety-mode con el SafeRouteView. */
    fun setSafetyMode(active: Boolean) {
        binding.cruiseMusicStripPerf.visibility = if (active) View.VISIBLE else View.GONE
    }
}
