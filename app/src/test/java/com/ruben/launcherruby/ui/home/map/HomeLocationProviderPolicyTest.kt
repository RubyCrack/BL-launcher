package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLocationProviderPolicyTest {

    @Test
    fun gpsDisablingFallsBackToNetworkAndRequestsReselection() {
        val transition = HomeLocationProviderPolicy.resolve(
            currentProvider = HomeLocationProvider.GPS,
            gpsProviderEnabled = false,
            networkProviderEnabled = true
        )

        assertEquals(HomeLocationProvider.NETWORK, transition.preferredProvider)
        assertTrue(transition.shouldReselect)
    }

    @Test
    fun enablingGpsWhileUsingNetworkRestoresGpsPreference() {
        val transition = HomeLocationProviderPolicy.resolve(
            currentProvider = HomeLocationProvider.NETWORK,
            gpsProviderEnabled = true,
            networkProviderEnabled = true
        )

        assertEquals(HomeLocationProvider.GPS, transition.preferredProvider)
        assertTrue(transition.shouldReselect)
    }

    @Test
    fun providerEnabledAfterEmptyStartupCanStartTheSession() {
        val noProvider = HomeLocationProviderPolicy.resolve(
            currentProvider = null,
            gpsProviderEnabled = false,
            networkProviderEnabled = false
        )
        val enabledLater = HomeLocationProviderPolicy.resolve(
            currentProvider = noProvider.preferredProvider,
            gpsProviderEnabled = true,
            networkProviderEnabled = false
        )

        assertFalse(noProvider.shouldReselect)
        assertEquals(HomeLocationProvider.GPS, enabledLater.preferredProvider)
        assertTrue(enabledLater.shouldReselect)
    }

    @Test
    fun unchangedProviderDoesNotRequestAnotherRegistration() {
        val transition = HomeLocationProviderPolicy.resolve(
            currentProvider = HomeLocationProvider.NETWORK,
            gpsProviderEnabled = false,
            networkProviderEnabled = true
        )

        assertEquals(HomeLocationProvider.NETWORK, transition.preferredProvider)
        assertFalse(transition.shouldReselect)
    }

    @Test
    fun gpsRegistrationFailureMakesOneNetworkAttempt() {
        val attempted = mutableListOf<HomeLocationProvider>()
        val selected = HomeLocationProviderRegistrationPolicy.firstRegisteredProvider(
            preferredProvider = HomeLocationProvider.GPS,
            networkProviderEnabled = true
        ) { provider ->
            attempted += provider
            provider == HomeLocationProvider.NETWORK
        }

        assertEquals(listOf(HomeLocationProvider.GPS, HomeLocationProvider.NETWORK), attempted)
        assertEquals(HomeLocationProvider.NETWORK, selected)
    }

    @Test
    fun failedGpsAndNetworkRegistrationsLeaveNoProviderSelected() {
        val attempted = mutableListOf<HomeLocationProvider>()
        val selected = HomeLocationProviderRegistrationPolicy.firstRegisteredProvider(
            preferredProvider = HomeLocationProvider.GPS,
            networkProviderEnabled = true
        ) { provider ->
            attempted += provider
            false
        }

        assertEquals(listOf(HomeLocationProvider.GPS, HomeLocationProvider.NETWORK), attempted)
        assertNull(selected)
    }
}
