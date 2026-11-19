package com.ruben.launcherruby.ui.home.dashboard

import android.content.res.ColorStateList
import android.support.v4.media.session.PlaybackStateCompat
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState
import com.ruben.launcherruby.ui.home.telemetry.HomeStatusIconsState
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.MusicUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.music.HomeMusicPresentationPolicy

/**
 * Cruise panel del dashboard "performance" (modo safety): bajo el SafeRouteView compacto
 * (radar + range + badge LOG) van, apiladas y alineadas al mismo ancho, la tarjeta de
 * música (mini-player) y la de tiempo (temp + hora + fuente + estado de conectividad).
 *
 * Reutiliza la infra existente en vez de reconstruirla: música desde los mismos colectores
 * globales que el widget "card" (presentación musical → [onMusicUi]; MusicState → [onMusicState]);
 * tiempo desde weatherUiState ([onWeatherUi]); acciones directas
 * a [MusicManager]. La hora la pinta el ticker compartido vía views.txtClock. Sigue el patrón
 * Home*Controller (regla #5).
 */
class HomeCruisePanelController(
    private val binding: ActivityHomePerformanceBinding,
    private val musicManager: MusicManager,
) {
    private var cacheText: String? = null
    private var cacheWeather: String? = null
    private var cacheExtras: String? = null
    private var onMusicStripVisibilityChanged: (() -> Unit)? = null

    fun setMusicStripVisibilityListener(listener: (() -> Unit)?) {
        onMusicStripVisibilityChanged = listener
    }

    /** Cablea los gestos del strip. Llamar una vez tras inflar el binding Performance. */
    fun bind() {
        // Fondo del strip = play/pause. Los ImageButton consumen su propio toque.
        binding.cruiseMusicStripPerf.setOnClickListener {
            val state = musicManager.state.value
            if (
                HomeMusicPresentationPolicy.shouldToggleSurface(
                    isRadio = state.esRadio,
                    isPlaying = state.reproduciendo
                )
            ) {
                musicManager.togglePlayPause()
            }
        }
        binding.btnPrevCruise.setOnClickListener { musicManager.anterior() }
        binding.btnNextCruise.setOnClickListener { musicManager.siguiente() }
        binding.btnShuffleCruise.setOnClickListener { musicManager.toggleShuffle() }
        binding.btnRepeatCruise.setOnClickListener { musicManager.cicloRepeat() }
        
        // Activar efecto marquesina (scroll horizontal) para textos largos
        binding.txtTitleCruise.isSelected = true
        binding.txtArtistCruise.isSelected = true
    }

    fun unbind() {
        onMusicStripVisibilityChanged = null
        cacheText = null
        cacheWeather = null
        cacheExtras = null
        binding.cruiseMusicStripPerf.setOnClickListener(null)
        binding.btnPrevCruise.setOnClickListener(null)
        binding.btnNextCruise.setOnClickListener(null)
        binding.btnShuffleCruise.setOnClickListener(null)
        binding.btnRepeatCruise.setOnClickListener(null)
        binding.txtTitleCruise.isSelected = false
        binding.txtArtistCruise.isSelected = false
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

    /**
     * Shuffle/repeat desde el MusicState crudo (MusicUiState no los expone). Mismo criterio
     * que el widget card: solo si NO es radio y la app los soporta (Spotify sí)
     * → toda la columna aparece; si no, se oculta.
     */
    fun onMusicState(state: MusicManager.MusicState) {
        val esRadio = state.esRadio
        val mostrarShuffle = !esRadio && state.soportaShuffle
        val mostrarRepeat = !esRadio && state.soportaRepeat
        val key = "$esRadio|$mostrarShuffle|$mostrarRepeat|${state.shuffleOn}|" +
            "${state.repeatMode}|${state.radioSeeking}"
        if (key == cacheExtras) return

        binding.musicExtraControlsCruise.visibility =
            if (mostrarShuffle || mostrarRepeat) View.VISIBLE else View.GONE

        binding.btnShuffleCruise.visibility = if (mostrarShuffle) View.VISIBLE else View.GONE
        binding.btnShuffleCruise.imageTintList =
            ColorStateList.valueOf(if (state.shuffleOn) ACCENT else DIM)

        binding.btnRepeatCruise.visibility = if (mostrarRepeat) View.VISIBLE else View.GONE
        when (state.repeatMode) {
            PlaybackStateCompat.REPEAT_MODE_ONE -> {
                binding.btnRepeatCruise.setImageResource(R.drawable.ic_repeat_one)
                binding.btnRepeatCruise.imageTintList = ColorStateList.valueOf(ACCENT)
            }
            PlaybackStateCompat.REPEAT_MODE_ALL, PlaybackStateCompat.REPEAT_MODE_GROUP -> {
                binding.btnRepeatCruise.setImageResource(R.drawable.ic_repeat)
                binding.btnRepeatCruise.imageTintList = ColorStateList.valueOf(ACCENT)
            }
            else -> {
                binding.btnRepeatCruise.setImageResource(R.drawable.ic_repeat)
                binding.btnRepeatCruise.imageTintList = ColorStateList.valueOf(DIM)
            }
        }
        val stationButtonsEnabled = !(esRadio && state.radioSeeking)
        binding.btnPrevCruise.isEnabled = stationButtonsEnabled
        binding.btnNextCruise.isEnabled = stationButtonsEnabled
        val stationButtonAlpha = if (stationButtonsEnabled) 1f else SEEKING_BUTTON_ALPHA
        binding.btnPrevCruise.alpha = stationButtonAlpha
        binding.btnNextCruise.alpha = stationButtonAlpha
        cacheExtras = key
    }

    /** Tiempo + fuente desde el mismo WeatherUiState que el widget card. */
    fun onWeatherUi(uiState: WeatherUiState) {
        val key = "${uiState.tempStr}|${uiState.weatherDesc}|" +
            "${uiState.cityName}|${uiState.sourceLabel}|${uiState.sourceColor}|${uiState.staleAlpha}"
        if (key != cacheWeather) {
            binding.txtWeatherTempCruise.text = uiState.tempStr
            binding.txtWeatherDescCruise.text = uiState.weatherDesc
            binding.txtWeatherCityCruise.text = uiState.cityName
            binding.txtWeatherSourceCruise.text = uiState.sourceLabel   // API / CACHE / CANBUS
            binding.txtWeatherSourceCruise.setTextColor(uiState.sourceColor)
            binding.cruiseWeatherStripPerf.alpha = uiState.staleAlpha
            cacheWeather = key
        }
    }

    /** Música y tiempo comparten el gating de safety-mode con el SafeRouteView. */
    fun setSafetyMode(active: Boolean) {
        val visibility = if (active) View.VISIBLE else View.GONE
        val musicVisibilityChanged = binding.cruiseMusicStripPerf.visibility != visibility
        binding.cruiseMusicStripPerf.visibility = visibility
        binding.cruiseWeatherStripPerf.visibility = visibility
        binding.cruiseFuelStripPerf.visibility = visibility
        binding.cruiseTripStripPerf.visibility = visibility
        binding.cruiseStatusStripPerf.visibility = visibility
        if (musicVisibilityChanged) onMusicStripVisibilityChanged?.invoke()
    }

    /** Receives the shared off-main sample; weather rendering never queries services. */
    internal fun renderStatusIcons(state: HomeStatusIconsState) {
        binding.iconWifiCruise.imageTintList = ColorStateList.valueOf(if (state.wifiConnected) ACCENT else OFF)
        binding.iconBtCruise.setImageResource(if (state.bluetooth == BluetoothConnectionState.CONNECTED)
            R.drawable.ic_bluetooth_connected else R.drawable.ic_bluetooth)
        binding.iconBtCruise.imageTintList = ColorStateList.valueOf(when (state.bluetooth) {
            BluetoothConnectionState.CONNECTED -> ACCENT
            BluetoothConnectionState.AVAILABLE -> DIM
            BluetoothConnectionState.OFF, BluetoothConnectionState.UNKNOWN -> OFF
        })
        binding.iconGpsCruise.imageTintList = ColorStateList.valueOf(if (state.gpsEnabled) ACCENT else OFF)
    }

    private companion object {
        private const val ACCENT = 0xFFFFFFFF.toInt()  // activo / conectado
        private const val DIM = 0x80FFFFFF.toInt()     // disponible, inactivo
        private const val OFF = 0x40FFFFFF             // apagado / sin conexión
        private const val SEEKING_BUTTON_ALPHA = 0.45f
    }
}
