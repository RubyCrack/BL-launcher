package com.ruben.launcherruby.ui.home

import android.app.Application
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
import kotlinx.coroutines.flow.collect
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
            var lastHealthAtMs = 0L
            var lastStatus: LauncherEventBus.TelemetryStatus? = null
            carManager.state.collect { state ->
                val speedKmh = carManager.resolvedSpeedSnapshot(state)?.speedKmh
                val ui = HomeTelemetryUiMapper.map(state, speedKmh, _telemetryUiState.value)
                val now = android.os.SystemClock.elapsedRealtime()
                if (ui.status != lastStatus || now - lastHealthAtMs >= 1_000L) {
                    LauncherEventBus.updateTelemetry(ui.status,
                        HomeTelemetryFormatter.resolveDetail(state, ui.status, carManager.lastObdEventMs))
                    lastStatus = ui.status
                    lastHealthAtMs = now
                }
                carManager.resolvedTripSpeedSnapshot(now)?.let {
                    com.ruben.launcherruby.core.safety.DrivingActionSignals.updateVehicle(it.speedKmh, it.sampledAtMs)
                }
                _telemetryUiState.value = ui
            }
        }
    }

    private fun observarWeatherManager() {
        viewModelScope.launch(DispatcherProvider.default) {
            weatherManager.state.collect { state ->
                _weatherUiState.value = HomeWeatherUiMapper.map(state)
            }
        }
    }

    private fun observarMusicManager() {
        viewModelScope.launch(DispatcherProvider.default) {
            musicManager.state.collect { state ->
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

}
