package com.ruben.launcherruby.ui.home.dashboard

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState

class HomeClassicDashboardController(
    context: Context,
    lifecycleScope: LifecycleCoroutineScope,
    private val binding: ActivityHomeBinding,
    private val views: HomeViews,
    private val onWeatherRefresh: () -> Unit
) {
    private val volumeController = HomeMediaVolumeController(
        context = context,
        seekBar = binding.classicVolumeSeek,
        decrease = binding.btnVolumeDown,
        increase = binding.btnVolumeUp
    )
    private val connectivityController = HomeClassicConnectivityController(
        context = context,
        lifecycleScope = lifecycleScope,
        bluetoothViews = HomeClassicConnectivityController.RowViews(
            binding.iconBluetooth,
            binding.txtBluetoothTitle,
            binding.txtBluetoothDetail
        ),
        wifiViews = HomeClassicConnectivityController.RowViews(
            binding.iconWifi,
            binding.txtWifiTitle,
            binding.txtWifiDetail
        ),
        gpsViews = HomeClassicConnectivityController.RowViews(
            binding.iconGps,
            binding.txtGpsTitle,
            binding.txtGpsDetail
        )
    )

    fun bindShell() {
        views.txtClock = binding.txtClockMap
        views.txtSongName = binding.txtSongName
        views.txtArtistAndAlbum = binding.txtArtistAndAlbum
        views.imgAppActual = binding.imgAppActual
        views.btnPlayPause = binding.btnPlayPause
        views.imgAlbum = binding.imgAlbum
        views.albumCard = binding.cardAlbum
        views.albumGlowView = binding.albumGlowView
        views.musicWidget = binding.musicWidget
        views.btnSelectorMusica = binding.btnSelectorMusica
        views.musicProgress = binding.musicProgress
        views.musicProgressBlock = binding.musicProgressBlock
        views.musicProgressRing = binding.musicProgressRing
        views.musicProgressTouch = binding.musicProgressTouch
        views.txtTimeCurrent = binding.txtTimeCurrent
        views.txtTimeTotal = binding.txtTimeTotal
        views.radioWaveView = binding.radioWaveView
        views.controlsLayout = binding.controlsLayout
        views.btnPrev = binding.btnPrev
        views.btnNext = binding.btnNext
        views.btnShuffle = binding.btnShuffle
        views.btnRepeat = binding.btnRepeat
        views.animatedBackground = binding.musicAnimatedBackground
        views.backgroundGradient = null
        views.txtThermalWarningGlobal = binding.txtThermalWarningGlobal
        views.txtKmh = binding.txtKmh

        views.phoneWidget = binding.phoneWidget
        views.phoneAnimatedBackground = binding.phoneAnimatedBackground
        views.imgPhoneIcon = binding.imgPhoneIcon
        views.txtPhoneStatus = binding.txtPhoneStatus
        views.txtPhonePrimary = binding.txtPhonePrimary
        views.txtPhoneSecondary = binding.txtPhoneSecondary

        with(binding.classicVerticalDock) {
            views.btnHome = btnHome
            views.btnPhone = btnPhone
            views.btnApps = btnApps
            views.btnMusic = btnMusic
            views.btnNav = btnNav
            views.btnWeb = btnWeb
            views.btnSettings = btnSettings
        }

        binding.classicWeatherCard.setOnClickListener { onWeatherRefresh() }
    }

    fun renderSpeed(speedKmh: Int?) {
        binding.classicSpeedometer.setSpeed(speedKmh)
    }

    fun setSpeedVisible(visible: Boolean) {
        binding.classicSpeedCard.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    fun renderWeather(state: WeatherUiState) {
        binding.txtWeatherTemperature.text = state.tempStr
        binding.txtMapEmoji.text = state.emoji
        binding.txtWeatherDescription.text = state.weatherDesc
        binding.txtWeatherCity.text = state.cityName
        binding.txtWeatherSource.text = state.sourceLabel
        binding.txtWeatherSource.setTextColor(state.sourceColor)
        binding.txtWeatherTemperature.alpha = state.staleAlpha
        binding.txtMapEmoji.alpha = state.staleAlpha
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot) {
        connectivityController.onGnssSignal(snapshot)
    }

    fun setAccentColor(color: Int) {
        val tint = ColorStateList.valueOf(color)
        binding.classicSpeedometer.setAccentColor(color)
        binding.classicVolumeSeek.progressTintList = tint
        binding.classicVolumeSeek.thumbTintList = tint
        binding.musicProgress.progressTintList = tint
        binding.btnSelectorMusica.imageTintList = tint
        binding.btnPlayPause.imageTintList = tint
        binding.btnVolumeDown.imageTintList = tint
        binding.btnVolumeUp.imageTintList = tint
        binding.txtMapEmoji.setTextColor(color)
        binding.txtWeatherCity.setTextColor(color)
        binding.txtPhoneStatus.setTextColor(color)
    }

    fun start() {
        volumeController.start()
        connectivityController.start()
    }

    fun resume() {
        volumeController.start()
        volumeController.refresh()
        connectivityController.start()
        connectivityController.refresh()
    }

    fun pause() {
        volumeController.stop()
        connectivityController.stop()
    }

    fun destroy() {
        binding.classicWeatherCard.setOnClickListener(null)
        connectivityController.stop()
        volumeController.release()
    }
}
