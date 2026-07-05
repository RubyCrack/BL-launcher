package com.ruben.launcherruby.hardware.canbus.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CanHealthRecoveryPolicyTest {

    @Test fun respetaPeriodoDeGraciaTrasConexion() {
        val policy = policy()
        policy.observeConnection(connected = true, nowMs = 1_000L)

        assertNull(policy.nextRecovery(nowMs = 15_999L))
        assertEquals(1, policy.nextRecovery(nowMs = 16_000L)?.attempt)
    }

    @Test fun separaLosReintentos() {
        val policy = policy()
        policy.observeConnection(connected = true, nowMs = 0L)

        assertEquals(1, policy.nextRecovery(nowMs = 15_000L)?.attempt)
        assertNull(policy.nextRecovery(nowMs = 44_999L))
        assertEquals(2, policy.nextRecovery(nowMs = 45_000L)?.attempt)
    }

    @Test fun limitaElNumeroDeRecuperaciones() {
        val policy = policy()
        policy.observeConnection(connected = true, nowMs = 0L)

        assertEquals(1, policy.nextRecovery(nowMs = 15_000L)?.attempt)
        assertEquals(2, policy.nextRecovery(nowMs = 45_000L)?.attempt)
        assertEquals(3, policy.nextRecovery(nowMs = 75_000L)?.attempt)
        assertNull(policy.nextRecovery(nowMs = 105_000L))
    }

    @Test fun datoUtilReiniciaLaVentanaYLosIntentos() {
        val policy = policy()
        policy.observeConnection(connected = true, nowMs = 0L)
        assertEquals(1, policy.nextRecovery(nowMs = 15_000L)?.attempt)

        policy.observeUsefulData(nowMs = 20_000L)

        assertNull(policy.nextRecovery(nowMs = 34_999L))
        assertEquals(1, policy.nextRecovery(nowMs = 35_000L)?.attempt)
    }

    @Test fun desconexionCancelaLaRecuperacionPendiente() {
        val policy = policy()
        policy.observeConnection(connected = true, nowMs = 0L)
        policy.observeConnection(connected = false, nowMs = 5_000L)

        assertNull(policy.nextRecovery(nowMs = 100_000L))
    }

    private fun policy() = CanHealthRecoveryPolicy(
        gracePeriodMs = 15_000L,
        retryIntervalMs = 30_000L,
        maxAttempts = 3
    )
}
