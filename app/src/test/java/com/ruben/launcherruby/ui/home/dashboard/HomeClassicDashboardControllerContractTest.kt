package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeClassicDashboardControllerContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
    ).readText()
    private val host = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
    private val startup = File("src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupTasks.kt").readText()
    private val media = File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeClassicDashboardController.kt"
    ).readText()
    private val cardController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeCardDashboardController.kt"
    ).readText()
    private val cardLayout = File("src/main/res/layout/activity_home_card.xml").readText()
    private val musicModeController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicModeControlsController.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/theme/HomeThemeMotionController.kt"
    ).readText()

    @Test
    fun activityDelegatesClassicOwnership() {
        assertTrue(activity.contains("HomeClassicDashboardController("))
        assertTrue(activity.contains("activeDashboard?.renderTelemetry("))
        assertTrue(activity.contains("activeDashboard?.onGpsSpeed("))
        assertTrue(activity.contains("activeDashboard?.renderWeather("))
        listOf("start()", "resume()", "pause()", "destroy()").forEach {
            val owner = when (it) { "destroy()" -> activity; "resume()" -> startup; else -> host }
            assertTrue("Missing Classic lifecycle $it", owner.contains("activeDashboard?.$it"))
        }
        assertFalse(activity.contains("classicUi?.txtRpm"))
        assertFalse(activity.contains("classicUi?.cardRpmMap"))
    }

    @Test
    fun controllerOwnsClassicSpecificWidgets() {
        listOf(
            "HomeMediaVolumeController(",
            "HomeClassicConnectivityController(",
            "binding.classicSpeedometer.setSpeed(",
            "binding.classicSpeedometer.setAccentColor(",
            "binding.classicSpeedCard.visibility",
            "binding.classicVolumeSeek.progressTintList",
            "binding.btnSelectorMusica.imageTintList",
            "binding.txtPhoneStatus.setTextColor(accent)",
            "views.phoneWidget =",
            "views.btnShuffle =",
            "views.btnRepeat =",
            "views.txtKmh?.setTextIfChanged("
        ).forEach { assertTrue("Missing controller ownership $it", controller.contains(it)) }
        assertFalse(controller.contains("views.iconGps ="))
        assertFalse(controller.contains("views.iconBluetooth ="))
    }

    @Test
    fun classicNoLongerConfiguresEmbeddedMapControls() {
        listOf("b.btnMiUbicacion", "b.btnZoomIn", "b.btnZoomOut", "b.btnBuscar")
            .forEach { assertFalse("Classic still binds $it", activity.contains(it)) }
    }

    @Test
    fun activityDelegatesMusicModePresentationWithoutLeakingClassicRulesIntoCard() {
        assertTrue(activity.contains("output?.renderMusicModes?.invoke()"))
        assertTrue(host.contains("renderMusicModes = { mediaCoordinator.actualizarShuffleRepeat(musicManager.state.value) }"))
        val renderer = media.substringAfter("fun actualizarShuffleRepeat")
            .substringBefore("fun aplicarColorProgreso")

        assertTrue(renderer.contains("val useClassicPresentation = output?.classicPresentation?.invoke() == true"))
        assertTrue(renderer.contains("musicModeControlsController.render("))
        assertTrue(renderer.contains("isRadio = musicManager.esRadioActiva()"))
        assertFalse(renderer.contains("MusicModeControlsPolicy.resolve("))
        assertFalse(renderer.contains("R.drawable.ic_repeat_one"))
        assertFalse(renderer.contains("R.drawable.ic_classic_repeat_one"))
        assertTrue(musicModeController.contains("if (useClassicPresentation)"))
        assertTrue(musicModeController.contains("R.drawable.ic_repeat_one"))
        assertTrue(musicModeController.contains("R.drawable.ic_classic_repeat_one"))
    }

    @Test
    fun nextTrackIsAvailableInClassicAndCard() {
        assertTrue(controller.contains("views.txtNextTrack = binding.txtNextTrack"))
        assertTrue(cardController.contains("views.txtNextTrack = binding.txtNextTrack"))
        assertTrue(host.contains("if (views.txtNextTrack != null)"))
        assertTrue(host.contains("mediaCoordinator.observeNextTrack(this)"))
        assertTrue(media.contains("val state = musicManager.nextTrack"))
        assertTrue(media.contains("if (!detached) onNextTrackChanged(it)"))
        assertTrue(media.contains("view.visibility = if (text != null) View.VISIBLE else View.GONE"))
        assertTrue(cardLayout.contains("android:id=\"@+id/txtNextTrack\""))
        assertTrue(cardLayout.contains("app:layout_constraintBottom_toTopOf=\"@id/cardNextTrackSlot\""))
        assertFalse(cardLayout.contains("PLAYING FROM PLAYLIST"))
        assertFalse(cardLayout.contains("Car Music"))
    }

    @Test
    fun activityDelegatesSharedProgressColor() {
        assertFalse(controller.contains("binding.musicProgress.progressTintList = tint"))
        assertTrue(host.contains("applyProgressColor = mediaCoordinator::aplicarColorProgreso"))
        assertTrue(media.contains("fun aplicarColorProgreso(color: Int)"))
        assertTrue(media.contains("musicModeControlsController.applyProgressColor(color)"))
        assertFalse(activity.contains("ColorUtils.setAlphaComponent(color, 51)"))
        assertTrue(musicModeController.contains("trackColor = MusicPanelContrastPolicy.PROGRESS_TRACK"))
    }

    @Test
    fun controllerOwnsStaticThemeBackgroundAndNeedleAccent() {
        assertTrue(controller.contains("fun applyThemeColors("))
        assertTrue(controller.contains("ClassicSpeedThemeStyleResolver.resolve("))
        assertTrue(controller.contains("GradientDrawable.Orientation.TL_BR"))
        assertTrue(controller.contains("binding.classicSpeedThemeBackground.background"))
        assertTrue(controller.contains("classicSpeedometer.setAccentColor(style.accentColor)"))
        assertTrue(themeMotionController.contains("dashboard.applyThemeColors("))
    }

    @Test
    fun weatherIconKeepsItsOwnSemanticVectorColors() {
        val renderWeather = controller.substringAfter("fun renderWeather")
            .substringBefore("fun onGnssSignal")
        val applyThemeColors = controller.substringAfter("fun applyThemeColors")
            .substringBefore("fun start")

        assertTrue(renderWeather.contains("binding.imgWeatherIcon.imageTintList = null"))
        assertTrue(renderWeather.contains("binding.imgWeatherIcon.setImageResource(state.iconRes)"))
        assertFalse(applyThemeColors.contains("binding.imgWeatherIcon.imageTintList"))
    }

    @Test
    fun controllerBindsAndClearsConnectivitySettingsRows() {
        assertTrue(controller.contains("ClassicSettingsNavigator.from(context)"))
        assertTrue(controller.contains("binding.rowBluetooth.setOnClickListener"))
        assertTrue(controller.contains("navigator.open(ClassicSettingsDestination.BLUETOOTH)"))
        assertTrue(controller.contains("binding.rowWifi.setOnClickListener"))
        assertTrue(controller.contains("navigator.open(ClassicSettingsDestination.WIFI)"))
        assertTrue(controller.contains("binding.rowGps.setOnClickListener"))
        assertTrue(controller.contains("navigator.open(ClassicSettingsDestination.LOCATION)"))

        val destroy = controller.substringAfter("fun destroy()")
        listOf("rowBluetooth", "rowWifi", "rowGps").forEach { row ->
            assertTrue(destroy.contains("binding.$row.setOnClickListener(null)"))
        }
    }
}
