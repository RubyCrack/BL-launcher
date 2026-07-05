package com.ruben.launcherruby.features.maps.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Estado de navegación en vivo, alimentado al parsear la notificación persistente de la app
 * de Google Maps (vía NotificationReceiver). NO consume ninguna API de rutas: solo lee el texto
 * que Maps ya publica (próxima maniobra, distancia, calle, ETA) mientras navegas con Maps de fondo.
 *
 * Se publica/limpia desde el hilo del NotificationListener; StateFlow es thread-safe y HomeActivity
 * lo colecta en Main. No retiene la StatusBarNotification (solo strings) → sin leaks de Context.
 */
object NavigationState {

    enum class Maneuver {
        STRAIGHT, TURN_LEFT, TURN_RIGHT, UTURN, ROUNDABOUT, DESTINATION, UNKNOWN
    }

    data class State(
        val active: Boolean = false,
        val maneuver: Maneuver = Maneuver.UNKNOWN,
        val distance: String = "",     // "300 m", "1,2 km"
        val instruction: String = "",  // calle / instrucción ("Calle Mayor")
        val eta: String = ""           // hora de llegada o tiempo restante ("14:32", "12 min")
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun publish(state: State) {
        if (_state.value != state) _state.value = state
    }

    fun clear() {
        if (_state.value.active) _state.value = State()
    }
}
