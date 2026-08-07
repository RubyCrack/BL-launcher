package com.ruben.launcherruby.ui.home.navigation

import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.navigation.NavigationState

/** Owns the Home navigation banner's presentation and view references. */
class HomeNavigationController {

    data class NavigationViews(
        val card: View?,
        val progress: ProgressBar?,
        val distance: TextView?,
        val street: TextView?,
        val turn: ImageView?,
        val eta: TextView?
    )

    private var views: NavigationViews? = null

    fun bind(views: NavigationViews) {
        this.views = views
    }

    fun showLoading(distance: String, instruction: String) {
        val views = views ?: return
        views.card?.visibility = View.VISIBLE
        views.progress?.visibility = View.VISIBLE
        views.distance?.text = distance
        views.street?.text = instruction
    }

    fun render(state: NavigationState.State) {
        val views = views ?: return
        if (!state.active) {
            views.card?.visibility = View.GONE
            views.progress?.visibility = View.GONE
            return
        }

        views.turn?.setImageResource(maneuverIcon(state.maneuver))
        views.distance?.text = state.distance.ifBlank { "--" }
        views.street?.text = state.instruction
        views.eta?.let { eta ->
            if (state.eta.isBlank()) {
                eta.visibility = View.GONE
            } else {
                eta.text = state.eta
                eta.visibility = View.VISIBLE
            }
        }
        views.progress?.visibility = View.GONE
        views.card?.visibility = View.VISIBLE
    }

    fun clear() {
        views = null
    }

    private fun maneuverIcon(maneuver: NavigationState.Maneuver): Int = when (maneuver) {
        NavigationState.Maneuver.STRAIGHT -> R.drawable.ic_nav_straight
        NavigationState.Maneuver.TURN_LEFT -> R.drawable.ic_nav_turn_left
        NavigationState.Maneuver.TURN_RIGHT -> R.drawable.ic_nav_turn_right
        NavigationState.Maneuver.UTURN -> R.drawable.ic_nav_uturn
        NavigationState.Maneuver.ROUNDABOUT -> R.drawable.ic_nav_roundabout
        NavigationState.Maneuver.DESTINATION -> R.drawable.ic_nav_destination
        NavigationState.Maneuver.UNKNOWN -> R.drawable.ic_nav_straight
    }
}
