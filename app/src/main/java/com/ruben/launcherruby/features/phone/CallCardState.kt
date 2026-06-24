package com.ruben.launcherruby.features.phone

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
    val secondary: String
) {
    val visible: Boolean get() = mode != CallCardMode.HIDDEN

    companion object {
        // IVIBluetooth.CallStatus (fuente de la verdad OEM).
        private const val NORMAL = 0
        private const val INCOMING = 1
        private const val OUTGOING = 2
        private const val HANGUP = 3
        private const val TALKING = 4
        private const val THREE_INCOMING = 5
        private const val RETAIN = 6
        private const val THREE_OUTGOING = 7
        private const val THREE_TALKING = 8
        private const val THREE_HANGUP = 9

        fun from(status: Int, number: String, name: String): CallCardState {
            val mode = when (status) {
                INCOMING, THREE_INCOMING -> CallCardMode.INCOMING
                OUTGOING, THREE_OUTGOING -> CallCardMode.OUTGOING
                TALKING, RETAIN, THREE_TALKING, THREE_HANGUP -> CallCardMode.ACTIVE
                else -> CallCardMode.HIDDEN // NORMAL, HANGUP, desconocido
            }
            if (mode == CallCardMode.HIDDEN) {
                return CallCardState(CallCardMode.HIDDEN, "", "")
            }
            val cleanName = name.trim()
            val cleanNumber = number.trim()
            val primary: String
            val secondary: String
            when {
                cleanName.isNotEmpty() -> {
                    primary = cleanName
                    secondary = cleanNumber
                }
                cleanNumber.isNotEmpty() -> {
                    primary = cleanNumber
                    secondary = ""
                }
                else -> {
                    primary = "Número desconocido"
                    secondary = ""
                }
            }
            return CallCardState(mode, primary, secondary)
        }
    }
}
