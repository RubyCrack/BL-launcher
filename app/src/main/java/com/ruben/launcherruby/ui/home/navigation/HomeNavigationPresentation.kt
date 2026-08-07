package com.ruben.launcherruby.ui.home.navigation

import com.ruben.launcherruby.features.maps.navigation.NavigationState

/** Pure navigation-banner decisions, independent from Android views. */
class HomeNavigationPresentation {

    enum class ManeuverIcon {
        STRAIGHT,
        TURN_LEFT,
        TURN_RIGHT,
        UTURN,
        ROUNDABOUT,
        DESTINATION
    }

    data class Model(
        val cardVisible: Boolean,
        val progressVisible: Boolean,
        val distance: String? = null,
        val instruction: String? = null,
        val maneuver: ManeuverIcon? = null,
        val eta: String? = null,
        val etaVisible: Boolean? = null
    )

    fun interface Renderer {
        fun render(model: Model)
    }

    private var renderer: Renderer? = null

    fun bind(renderer: Renderer) {
        this.renderer = renderer
    }

    fun showLoading(distance: String, instruction: String) {
        renderer?.render(
            Model(
                cardVisible = true,
                progressVisible = true,
                distance = distance,
                instruction = instruction
            )
        )
    }

    fun render(state: NavigationState.State) {
        val model = if (!state.active) {
            Model(cardVisible = false, progressVisible = false)
        } else {
            Model(
                cardVisible = true,
                progressVisible = false,
                distance = state.distance.ifBlank { "—" },
                instruction = state.instruction,
                maneuver = maneuverIcon(state.maneuver),
                eta = state.eta.takeIf { it.isNotBlank() },
                etaVisible = state.eta.isNotBlank()
            )
        }
        renderer?.render(model)
    }

    fun clear() {
        renderer = null
    }

    private fun maneuverIcon(maneuver: NavigationState.Maneuver): ManeuverIcon = when (maneuver) {
        NavigationState.Maneuver.STRAIGHT -> ManeuverIcon.STRAIGHT
        NavigationState.Maneuver.TURN_LEFT -> ManeuverIcon.TURN_LEFT
        NavigationState.Maneuver.TURN_RIGHT -> ManeuverIcon.TURN_RIGHT
        NavigationState.Maneuver.UTURN -> ManeuverIcon.UTURN
        NavigationState.Maneuver.ROUNDABOUT -> ManeuverIcon.ROUNDABOUT
        NavigationState.Maneuver.DESTINATION -> ManeuverIcon.DESTINATION
        NavigationState.Maneuver.UNKNOWN -> ManeuverIcon.STRAIGHT
    }
}
