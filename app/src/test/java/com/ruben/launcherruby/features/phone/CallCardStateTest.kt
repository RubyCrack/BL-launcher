package com.ruben.launcherruby.features.phone

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Logica pura: traduce el callStatus crudo del servicio BT del OEM (IVIBluetooth.CallStatus)
 * a un estado de UI para la phone card que sustituye al music widget.
 *
 * Valores verificados contra com/jancar/sdk/bluetooth/IVIBluetooth.java (CallStatus):
 *   NORMAL=0  INCOMING=1  OUTGOING=2  HANGUP=3  TALKING=4
 *   THREE_INCOMING=5  RETAIN=6  THREE_OUTGOING=7  THREE_TALKING=8  THREE_HANGUP=9
 */
class CallCardStateTest {
    @org.junit.Test fun playbackInterruptionUsesTheSameCallStatesAsTheCard() {
        for (status in -1..12) {
            org.junit.Assert.assertEquals(CallCardState.from(status, "", "").visible, CallCardState.isCallActive(status))
        }
    }


    @Test fun normal_ocultaLaCard_paraMostrarMusica() {
        val state = CallCardState.from(status = 0, number = "", name = "")
        assertEquals(CallCardMode.HIDDEN, state.mode)
        assertEquals(true, state === CallCardState.HIDDEN)
    }

    @Test fun unknown_ocultaLaCard() {
        val state = CallCardState.from(status = -1, number = "", name = "")
        assertEquals(CallCardMode.HIDDEN, state.mode)
    }

    @Test fun hangup_ocultaLaCard() {
        val state = CallCardState.from(status = 3, number = "+34600111222", name = "Mamá")
        assertEquals(CallCardMode.HIDDEN, state.mode)
    }

    @Test fun incoming_conContacto_muestraNombreYNumero() {
        val state = CallCardState.from(status = 1, number = "+34600111222", name = "Mamá")
        assertEquals(CallCardMode.INCOMING, state.mode)
        assertEquals("Mamá", state.primary)
        assertEquals("+34600111222", state.secondary)
        assertEquals(false, state.primaryIsNumber)
    }

    @Test fun threeIncoming_tambienEsEntrante() {
        val state = CallCardState.from(status = 5, number = "+34600111222", name = "")
        assertEquals(CallCardMode.INCOMING, state.mode)
    }

    @Test fun incoming_sinNombre_usaNumeroComoPrincipal() {
        val state = CallCardState.from(status = 1, number = "+34600111222", name = "")
        assertEquals(CallCardMode.INCOMING, state.mode)
        assertEquals("+34600111222", state.primary)
        assertEquals("", state.secondary)
        assertEquals(true, state.primaryIsNumber)
    }

    @Test fun incoming_sinNombreNiNumero_muestraDesconocido() {
        val state = CallCardState.from(status = 1, number = "", name = "")
        assertEquals(CallCardMode.INCOMING, state.mode)
        assertEquals("Número desconocido", state.primary)
        assertEquals("", state.secondary)
        assertEquals(false, state.primaryIsNumber)
    }

    @Test fun outgoing_esLlamadaSaliente() {
        val state = CallCardState.from(status = 2, number = "+34600111222", name = "Taller")
        assertEquals(CallCardMode.OUTGOING, state.mode)
        assertEquals("Taller", state.primary)
    }

    @Test fun threeOutgoing_tambienEsSaliente() {
        val state = CallCardState.from(status = 7, number = "+34600111222", name = "")
        assertEquals(CallCardMode.OUTGOING, state.mode)
    }

    @Test fun talking_esLlamadaActiva() {
        val state = CallCardState.from(status = 4, number = "+34600111222", name = "Mamá")
        assertEquals(CallCardMode.ACTIVE, state.mode)
        assertEquals("Mamá", state.primary)
    }

    @Test fun retainYMultillamada_sonActivas() {
        assertEquals(CallCardMode.ACTIVE, CallCardState.from(6, "n", "").mode)
        assertEquals(CallCardMode.ACTIVE, CallCardState.from(8, "n", "").mode)
        assertEquals(CallCardMode.ACTIVE, CallCardState.from(9, "n", "").mode)
    }

    @Test fun visible_esTrueSalvoEnHidden() {
        assertEquals(false, CallCardState.from(0, "", "").visible)
        assertEquals(false, CallCardState.from(3, "", "").visible)
        assertEquals(true, CallCardState.from(1, "", "").visible)
        assertEquals(true, CallCardState.from(4, "", "").visible)
    }

    @Test fun incoming_cuandoNombreEsIgualAlNumero_noDuplicaSecundario() {
        val state = CallCardState.from(status = 1, number = "+34600111222", name = " +34600111222 ")
        assertEquals("+34600111222", state.primary)
        assertEquals("", state.secondary)
        assertEquals(true, state.primaryIsNumber)
    }
}
