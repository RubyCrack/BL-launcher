package com.ruben.launcherruby.ui.home

import android.app.Application
import android.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.features.weather.WeatherManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.MusicAccessPolicy
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter
import com.ruben.launcherruby.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    // FIX-C2/C3: Una sola instancia de ProfilePrefsManager compartida por todos
    // los managers del ViewModel. Antes, cada manager creaba la suya con su propio
    // lock y currentProfile → podían ver perfiles diferentes tras un cambio rápido.
    private val profilePrefs = ProfilePrefsManager(application)

    val carManager = CarTelemetryManager(application, profilePrefs)
    val weatherManager = WeatherManager(application, profilePrefs)
    val musicManager = MusicManager(application, profilePrefs)

    private val _telemetryUiState = MutableStateFlow(TelemetryUiState())
    val telemetryUiState: StateFlow<TelemetryUiState> = _telemetryUiState.asStateFlow()

    private val _weatherUiState = MutableStateFlow(WeatherUiState())
    val weatherUiState: StateFlow<WeatherUiState> = _weatherUiState.asStateFlow()

    private val _musicUiState = MutableStateFlow(MusicUiState())
    val musicUiState: StateFlow<MusicUiState> = _musicUiState.asStateFlow()

    init {
        observarCarManager()
        observarWeatherManager()
        observarMusicManager()
    }

    private fun observarCarManager() {
        viewModelScope.launch(DispatcherProvider.default) {
            carManager.state.collectLatest { state ->
                val telemetryStatus = resolveTelemetryStatus(state)
                val statusDetail = HomeTelemetryFormatter.resolveDetail(
                    state, telemetryStatus, carManager.lastObdEventMs
                )
                
                _telemetryUiState.value = createTelemetryUiState(state, telemetryStatus, statusDetail)
            }
        }
    }

    // Caché selectiva: solo String.format (voltaje ~15μs) y formatBoost (~10μs)
    // Int.toString() y template strings son baratos (~0.5μs) — no necesitan caché.
    @Volatile private var lastVoltage: Float = Float.NaN
    @Volatile private var lastVoltageText: String = "--"
    @Volatile private var lastBoost: Float = Float.NaN
    @Volatile private var lastBoostText: String = "-- bar"

    private fun createTelemetryUiState(
        state: CarTelemetryManager.CarState,
        telemetryStatus: LauncherEventBus.TelemetryStatus,
        statusDetail: String
    ): TelemetryUiState {
        // velocidad resuelta mantiene 0 como valor real de vehículo detenido y null como
        // ausencia de una muestra CAN/OBD válida. No usar state.velocidad directamente:
        // resolvePriorities usa 0 como valor de compatibilidad cuando ambas fuentes faltan.
        val speedKmh = carManager.resolvedSpeedSnapshot(state)?.speedKmh
        val rpmText = if (state.rpm > 0) state.rpm.toString() else "--"
        val coolantText = if (HomeTelemetryFormatter.isKnownTelemetry(state.coolantTemp)) "${state.coolantTemp}°C" else "--"
        val loadText = if (!HomeTelemetryFormatter.isUnknownTelemetry(state.engineLoad)) "${state.engineLoad.toInt()}%" else "--"

        if (state.batteryVoltage != lastVoltage && !(state.batteryVoltage.isNaN() && lastVoltage.isNaN())) {
            lastVoltageText = if (!HomeTelemetryFormatter.isUnknownTelemetry(state.batteryVoltage)) String.format(java.util.Locale.US, "%.1fv", state.batteryVoltage) else "--"
            lastVoltage = state.batteryVoltage
        }
        if (state.turboBoost != lastBoost && !(state.turboBoost.isNaN() && lastBoost.isNaN())) {
            lastBoostText = HomeTelemetryFormatter.formatBoost(state.turboBoost)
            lastBoost = state.turboBoost
        }

        return TelemetryUiState(
            status = telemetryStatus,
            statusDetail = statusDetail,
            rpm = state.rpm,
            rpmText = rpmText,
            rpmBorderColor = resolveRpmBorderColor(state.rpm),
            speedText = HomeTelemetryFormatter.formatSpeed(speedKmh),
            boostText = lastBoostText,
            coolantText = coolantText,
            loadText = loadText,
            voltageText = lastVoltageText,
            isTimeout = state.timeout,
            requiresWeatherFallback = state.timeout,
            speed = speedKmh,
            ambientTemp = state.temperaturaExterior,
            lightsMask = state.lucesEncendidas,
            doorsMask = state.puertaAbierta,
            rangeKm = state.rangeKm,
            rawState = state
        )
    }

    private fun resolveTelemetryStatus(state: CarTelemetryManager.CarState): LauncherEventBus.TelemetryStatus {
        if (state.timeout && (state.everReceivedCan || state.everReceivedObd)) {
            return LauncherEventBus.TelemetryStatus.TIMEOUT
        }
        return HomeTelemetryFormatter.resolveStatus(state)
    }

    private fun resolveRpmBorderColor(rpm: Int): Int {
        return when {
            rpm >= 4000 -> COLOR_RPM_REDLINE
            rpm >= 3000 -> COLOR_RPM_POWER
            else -> COLOR_RPM_NORMAL
        }
    }


    private fun observarWeatherManager() {
        viewModelScope.launch(DispatcherProvider.default) {
            weatherManager.state.collectLatest { state ->
                _weatherUiState.value = HomeWeatherUiMapper.map(state)
            }
        }
    }

    private fun observarMusicManager() {
        viewModelScope.launch(DispatcherProvider.default) {
            musicManager.state.collectLatest { state ->
                publishMusicUiState(state)
            }
        }
    }

    fun refreshMusicPresentation() {
        publishMusicUiState(musicManager.state.value)
    }

    private fun publishMusicUiState(state: MusicManager.MusicState) {
        val showAccessGuidance = MusicAccessPolicy.shouldShowGuidance(
            notificationAccessEnabled = musicManager.tienePermisoNotificaciones(),
            hasActiveMedia = state.paqueteApp.isNotBlank() || state.playbackStatus != PlaybackStatus.IDLE
        )
        val tituloMostrable = if (showAccessGuidance) {
            getApplication<Application>().getString(R.string.music_access_required)
        } else {
            when {
                    state.esRadioNativaSinCaratula ->
                        state.titulo.ifBlank { state.frecuenciaRadio }.ifBlank { state.appName }.ifBlank { "Radio FM" }
                    state.titulo.isNotBlank() -> state.titulo
                    state.appName.isNotBlank() -> state.appName
                    else -> getApplication<Application>().getString(R.string.sin_reproduccion)
                }
        }

        val subtituloMostrable = if (showAccessGuidance) {
            getApplication<Application>().getString(R.string.music_access_hint)
        } else {
            when {
                    state.radioSeeking -> getApplication<Application>().getString(R.string.radio_seeking)
                    state.playbackStatus == PlaybackStatus.BUFFERING ->
                        getApplication<Application>().getString(R.string.music_buffering)
                    state.playbackStatus == PlaybackStatus.DISCONNECTED ->
                        getApplication<Application>().getString(R.string.music_disconnected)
                    state.playbackStatus == PlaybackStatus.PAUSED ->
                        getApplication<Application>().getString(R.string.music_paused)
                    state.artista.isNotBlank() -> state.artista
                    state.album.isNotBlank() -> state.album
                    state.paqueteApp.isNotBlank() && state.reproduciendo -> "Reproduciendo"
                    state.paqueteApp.isNotBlank() -> getApplication<Application>().getString(R.string.sin_reproduccion)
                    else -> ""
                }
        }

        _musicUiState.value = MusicUiState(
            tituloMostrable = tituloMostrable,
            subtituloMostrable = subtituloMostrable,
            isPlaying = state.reproduciendo
        )
    }

    /** Reconcile the retained managers with profile changes made by another Activity instance. */
    fun synchronizeActiveProfile(): String {
        val profile = profilePrefs.activeProfile
        musicManager.synchronizeActiveProfile()
        return profile
    }

    fun registrarTelemetria() {
        synchronizeActiveProfile()
        carManager.registrar()
    }

    fun desregistrarTelemetria() {
        carManager.desregistrar()
    }

    override fun onCleared() {
        super.onCleared()
        carManager.desregistrar()
        weatherManager.liberar()
        musicManager.liberar()
    }

    companion object {
        private val COLOR_RPM_REDLINE = Color.parseColor("#FF1744")
        private val COLOR_RPM_POWER   = Color.parseColor("#FF9100")
        private val COLOR_RPM_NORMAL  = Color.parseColor("#33FFFFFF")
    }
}
