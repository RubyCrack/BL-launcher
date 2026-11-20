package com.ruben.launcherruby.ui.home.navigation

import com.ruben.launcherruby.features.maps.navigation.NavigationState

/** Pure navigation-banner decisions, independent from Android views. */
class HomeNavigationPresentation {

    data class Model(
        val cardVisible: Boolean,
        val distance: String? = null,
        val instruction: String? = null,
        val maneuver: NavigationState.Maneuver? = null,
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

    fun render(state: NavigationState.State) {
        val model = if (!state.active) {
            Model(cardVisible = false)
        } else {
            Model(
                cardVisible = true,
                distance = state.distance.ifBlank { "—" },
                instruction = state.instruction,
                maneuver = displayManeuver(state.maneuver),
                eta = state.eta.takeIf { it.isNotBlank() },
                etaVisible = state.eta.isNotBlank()
            )
        }
        renderer?.render(model)
    }

    fun clear() {
        renderer = null
    }

    private fun displayManeuver(maneuver: NavigationState.Maneuver): NavigationState.Maneuver =
        if (maneuver == NavigationState.Maneuver.UNKNOWN) NavigationState.Maneuver.STRAIGHT else maneuver
}
