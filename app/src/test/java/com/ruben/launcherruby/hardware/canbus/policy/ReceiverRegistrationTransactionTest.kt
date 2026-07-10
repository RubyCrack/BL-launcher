package com.ruben.launcherruby.hardware.canbus.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ReceiverRegistrationTransactionTest {

    @Test
    fun register_falloEnElSegundoRegistro_revierteElPrimero() {
        val events = mutableListOf<String>()
        val transaction = ReceiverRegistrationTransaction<String>()

        assertThrows(IllegalStateException::class.java) {
            transaction.register("can") {
                events += "register can"
            }
            transaction.register("torque") {
                events += "register torque"
                throw IllegalStateException("Torque unavailable")
            }
        }
        transaction.rollback { receiver -> events += "unregister $receiver" }

        assertEquals(
            listOf("register can", "register torque", "unregister can"),
            events
        )
    }
}
