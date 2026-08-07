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
    private val presentation = HomeNavigationPresentation()

    fun bind(views: NavigationViews) {
        this.views = views
        presentation.bind(::render)
    }

    fun showLoading(distance: String, instruction: String) {
        presentation.showLoading(distance, instruction)
    }

    fun render(state: NavigationState.State) {
        presentation.render(state)
    }

    fun clear() {
        presentation.clear()
        views = null
    }

    private fun render(model: HomeNavigationPresentation.Model) {
        val views = views ?: return
        views.card?.visibility = if (model.cardVisible) View.VISIBLE else View.GONE
        views.progress?.visibility = if (model.progressVisible) View.VISIBLE else View.GONE
        model.distance?.let { views.distance?.text = it }
        model.instruction?.let { views.street?.text = it }
        model.maneuver?.let { views.turn?.setImageResource(iconResource(it)) }
        model.etaVisible?.let { visible ->
            views.eta?.let { eta ->
                if (visible) {
                    eta.text = model.eta
                    eta.visibility = View.VISIBLE
                } else {
                    eta.visibility = View.GONE
                }
            }
        }
    }

    private fun iconResource(icon: HomeNavigationPresentation.ManeuverIcon): Int = when (icon) {
        HomeNavigationPresentation.ManeuverIcon.STRAIGHT -> R.drawable.ic_nav_straight
        HomeNavigationPresentation.ManeuverIcon.TURN_LEFT -> R.drawable.ic_nav_turn_left
        HomeNavigationPresentation.ManeuverIcon.TURN_RIGHT -> R.drawable.ic_nav_turn_right
        HomeNavigationPresentation.ManeuverIcon.UTURN -> R.drawable.ic_nav_uturn
        HomeNavigationPresentation.ManeuverIcon.ROUNDABOUT -> R.drawable.ic_nav_roundabout
        HomeNavigationPresentation.ManeuverIcon.DESTINATION -> R.drawable.ic_nav_destination
    }
}
