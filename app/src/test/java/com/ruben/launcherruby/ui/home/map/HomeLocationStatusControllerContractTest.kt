package com.ruben.launcherruby.ui.home.map

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocationStatusControllerContractTest {

    @Test
    fun disabledGpsPublishesUnavailableSpeedWithoutRegisteringLocation() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val start = source.substringAfter("fun startGps(")
            .substringBefore("private fun inyectarAyudaAGpsSiArranqueFrio")

        assertTrue(start.contains("if (!prefs.getBoolean(Prefs.Key.GPS_ACTIVADO, true))"))
        assertTrue(start.contains("updateSpeedText(\"--\")"))
        assertTrue(start.contains("publishHomeGpsStatus(HomeGpsStatus.DISABLED)"))
        assertTrue(start.indexOf("updateSpeedText(\"--\")") < start.indexOf("registerProviderChangeReceiver()"))
    }

    @Test
    fun visibleSpeedConvertsLocationMetersPerSecondAndHiddenSpeedDoesNotPublish() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val callback = source.substringAfter("override fun onLocationChanged(location: Location)")
            .substringBefore("private fun registrarFrecuenciaGps(")

        assertTrue(callback.contains("location.speed * KMH_MULTIPLIER"))
        assertTrue(source.contains("private const val KMH_MULTIPLIER = 3.6f"))
        assertTrue(callback.contains("if (speedVisible && speedText != controller.lastSpeedText)"))
        assertTrue(callback.contains("controller.updateSpeedText(speedText)"))
    }

    @Test
    fun stoppingHomeInvalidatesListenerBeforeUnregisteringAndDropsSpeedState() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val stop = source.substringAfter("fun stopGpsForScreenStop()")
            .substringBefore("private fun publishHomeGpsStatus(")

        assertTrue(stop.contains("cleanupGpsResources()"))
        assertTrue(stop.contains("locationListener?.active = false"))
        assertTrue(stop.contains("locationManager?.removeUpdates(it)"))
        assertTrue(stop.indexOf("locationListener?.active = false") < stop.indexOf("locationManager?.removeUpdates(it)"))
        assertTrue(stop.contains("locationListener = null"))
        assertTrue(stop.contains("lastSpeedText = null"))
    }

    @Test
    fun controllerPublishesTypedGnssSignalWithoutReplacingFusionCallback() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()

        assertTrue(source.contains("updateGnssSignal: (GnssSignalSnapshot) -> Unit"))
        assertTrue(source.contains("GnssSignalSnapshot(nuevaCalidad, usados, cn0Max)"))
        assertTrue(source.contains("updateGnssQuality(nuevaCalidad)"))
        assertTrue(source.contains("if (snapshot != controller.lastGnssSignal)"))
        assertTrue(source.contains("updateGnssSignal(GnssSignalSnapshot())"))
    }

    @Test
    fun fixExpiryAndGpsStopInvalidateRadarPosition() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val expiry = source.substringAfter("private fun onFreshLocationFix()")
            .substringBefore("private fun cancelGpsFixExpiry()")
        val stop = source.substringAfter("fun stopGps()")
            .substringBefore("fun updateStatusIcons()")

        assertTrue(expiry.contains("onFixExpired()"))
        assertTrue(stop.contains("onFixExpired()"))
    }

    @Test
    fun cachedLocationCannotMasqueradeAsALiveFix() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val startup = source.substringAfter("fun startGps(")
            .substringBefore("private fun inyectarAyudaAGpsSiArranqueFrio")

        assertFalse(startup.contains("getLastKnownLocation("))
    }

    @Test
    fun providerChangeReceiverReselectsAndIsRemovedWithGpsSession() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val receiver = source.substringAfter("private fun registerProviderChangeReceiver()")
            .substringBefore("private fun unregisterProviderChangeReceiver()")
        val cleanup = source.substringAfter("private fun cleanupGpsResources()")
            .substringBefore("private fun publishHomeGpsStatus(")

        assertTrue(receiver.contains("LocationManager.PROVIDERS_CHANGED_ACTION"))
        assertTrue(receiver.contains("refreshLocationProvider()"))
        assertTrue(receiver.contains("providersChangedReceiver != null"))
        assertTrue(cleanup.contains("unregisterProviderChangeReceiver()"))
    }

    @Test
    fun exhaustedProviderRegistrationFallbackPublishesDisabled() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/home/map/HomeLocationStatusController.kt"
        ).readText()
        val registration = source.substringAfter(
            "val registeredProvider = HomeLocationProviderRegistrationPolicy.firstRegisteredProvider"
        ).substringBefore("return true")

        assertTrue(registration.contains("if (registeredProvider == null)"))
        assertTrue(registration.contains("publishHomeGpsStatus(HomeGpsStatus.DISABLED)"))
    }
}
