package com.ruben.launcherruby.features.phone

import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient

/**
 * Estado de UI de la phone card que sustituye al music widget cuando hay una llamada BT.
 *
 * Logica pura y testeable: NO toca Android ni hardware. Solo traduce el callStatus crudo que
 * emite el servicio BT del OEM (onCallStatus) al modo visual y al texto a mostrar.
 *
 * Valores de status verificados contra com/jancar/sdk/bluetooth/IVIBluetooth.java (CallStatus).
 * Esta capa decide CUANDO y COMO aparece la card; el control (contestar/colgar) es otra pieza
 * que exige validacion en la radio real.
 */
enum class CallCardMode {
    /** Sin llamada: la card se oculta y se muestra el music widget normal. */
    HIDDEN,

    /** Llamada entrante sonando: ofrecer contestar / rechazar. */
    INCOMING,

    /** Llamada saliente en curso de marcado. */
    OUTGOING,

    /** Llamada en conversacion / en espera / multillamada: ofrecer colgar. */
    ACTIVE
}

data class CallCardState(
    val mode: CallCardMode,
    val primary: String,
    val secondary: String,
    val primaryIsNumber: Boolean = false
) {
    val visible: Boolean get() = mode != CallCardMode.HIDDEN

    companion object {
        val HIDDEN = CallCardState(CallCardMode.HIDDEN, "", "")

        fun isCallActive(status: Int): Boolean = JancarBluetoothClient.isCallActive(status)

        private fun modeFor(status: Int): CallCardMode = when (status) {
            JancarBluetoothClient.CALL_INCOMING,
            JancarBluetoothClient.CALL_THREE_INCOMING -> CallCardMode.INCOMING
            JancarBluetoothClient.CALL_OUTGOING,
            JancarBluetoothClient.CALL_THREE_OUTGOING -> CallCardMode.OUTGOING
            JancarBluetoothClient.CALL_TALKING,
            JancarBluetoothClient.CALL_RETAIN,
            JancarBluetoothClient.CALL_THREE_TALKING,
            JancarBluetoothClient.CALL_THREE_HANGUP -> CallCardMode.ACTIVE
            else -> CallCardMode.HIDDEN
        }

        fun from(status: Int, number: String, name: String): CallCardState {
            val mode = modeFor(status)
            if (mode == CallCardMode.HIDDEN) {
                return HIDDEN
            }
            val cleanName = name.trim()
            val cleanNumber = number.trim()
            val primary = cleanName.ifEmpty { cleanNumber }.ifEmpty { "Número desconocido" }
            val secondary = if (cleanName.isNotEmpty() && cleanName != cleanNumber) cleanNumber else ""
            return CallCardState(mode, primary, secondary, primaryIsNumber = cleanNumber.isNotEmpty() && primary == cleanNumber)
        }
    }
}
