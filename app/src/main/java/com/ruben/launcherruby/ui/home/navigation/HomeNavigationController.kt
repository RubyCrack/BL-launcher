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
    private var lastModel: HomeNavigationPresentation.Model? = null
    private val presentation = HomeNavigationPresentation()

    fun bind(views: NavigationViews) {
        this.views = views
        lastModel = null
        views.progress?.visibility = View.GONE
        presentation.bind(::render)
    }

    fun render(state: NavigationState.State) {
        presentation.render(state)
    }

    fun clear() {
        presentation.clear()
        views = null
        lastModel = null
    }

    private fun render(model: HomeNavigationPresentation.Model) {
        val views = views ?: return
        val previous = lastModel
        if (previous == model) return
        lastModel = model

        if (previous?.cardVisible != model.cardVisible) {
            views.card?.visibility = if (model.cardVisible) View.VISIBLE else View.GONE
        }
        model.distance?.let { distance ->
            if (previous?.distance != distance) {
                views.distance?.text = distance
            }
        }
        model.instruction?.let { instruction ->
            if (previous?.instruction != instruction) {
                views.street?.text = instruction
            }
        }
        model.maneuver?.let { maneuver ->
            if (previous?.maneuver != maneuver) {
                val icon = iconResource(maneuver)
                views.turn?.visibility = if (icon == null) View.INVISIBLE else View.VISIBLE
                if (icon != null) views.turn?.setImageResource(icon)
            }
        }
        model.etaVisible?.let { visible ->
            views.eta?.let { eta ->
                if (visible && previous?.eta != model.eta) {
                    eta.text = model.eta
                }
                if (previous?.etaVisible != visible) {
                    eta.visibility = if (visible) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun iconResource(maneuver: NavigationState.Maneuver): Int? = when (maneuver) {
        NavigationState.Maneuver.STRAIGHT -> R.drawable.ic_nav_straight
        NavigationState.Maneuver.UNKNOWN -> null
        NavigationState.Maneuver.TURN_LEFT -> R.drawable.ic_nav_turn_left
        NavigationState.Maneuver.TURN_RIGHT -> R.drawable.ic_nav_turn_right
        NavigationState.Maneuver.UTURN -> R.drawable.ic_nav_uturn
        NavigationState.Maneuver.ROUNDABOUT -> R.drawable.ic_nav_roundabout
        NavigationState.Maneuver.DESTINATION -> R.drawable.ic_nav_destination
    }
}
