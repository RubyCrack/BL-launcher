package com.ruben.launcherruby.ui.home.map

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocationStatusControllerContractTest {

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
