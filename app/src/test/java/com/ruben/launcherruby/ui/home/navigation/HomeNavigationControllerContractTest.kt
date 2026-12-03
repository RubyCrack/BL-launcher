package com.ruben.launcherruby.ui.home.navigation

import android.app.Application
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeNavigationControllerContractTest {

    @Test
    fun renderShowsDashForBlankDistanceUpdatesEtaAndHidesWhenInactive() {
        val context = RuntimeEnvironment.getApplication().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val views = HomeNavigationController.NavigationViews(
            card = View(context).apply { visibility = View.GONE },
            progress = ProgressBar(context).apply { visibility = View.VISIBLE },
            distance = TextView(context),
            street = TextView(context),
            turn = ImageView(context),
            eta = TextView(context)
        )
        val controller = HomeNavigationController()
        controller.bind(views)

        controller.render(
            NavigationState.State(
                active = true,
                distance = " ",
                instruction = "Gira a la izquierda",
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                eta = "12 min"
            )
        )

        assertEquals(View.VISIBLE, views.card!!.visibility)
        assertEquals(View.GONE, views.progress!!.visibility)
        assertEquals("—", views.distance!!.text.toString())
        assertEquals("Gira a la izquierda", views.street!!.text.toString())
        assertEquals("12 min", views.eta!!.text.toString())
        assertEquals(View.VISIBLE, views.eta!!.visibility)
        assertEquals(R.drawable.ic_nav_turn_left, Shadows.shadowOf(views.turn!!.drawable).createdFromResId)

        controller.render(
            NavigationState.State(
                active = true,
                distance = "300 m",
                instruction = "Sigue recto",
                maneuver = NavigationState.Maneuver.STRAIGHT,
                eta = ""
            )
        )

        assertEquals("300 m", views.distance!!.text.toString())
        assertEquals(View.GONE, views.eta!!.visibility)
        assertEquals(R.drawable.ic_nav_straight, Shadows.shadowOf(views.turn!!.drawable).createdFromResId)

        controller.render(NavigationState.State(active = true, instruction = "Continúa", maneuver = NavigationState.Maneuver.UNKNOWN))
        assertEquals(View.INVISIBLE, views.turn!!.visibility)
        assertEquals("Continúa", views.street!!.text.toString())
        controller.render(NavigationState.State(active = true, maneuver = NavigationState.Maneuver.TURN_RIGHT))
        assertEquals(View.VISIBLE, views.turn!!.visibility)

        controller.render(NavigationState.State(active = false))
        assertEquals(View.GONE, views.card!!.visibility)
        assertEquals(View.GONE, views.progress!!.visibility)
    }

    @Test
    fun clearDetachesViewsSoSubsequentRendersDoNotMutateOldWidgets() {
        val context = RuntimeEnvironment.getApplication().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val card = View(context).apply { visibility = View.GONE }
        val street = TextView(context).apply { text = "Inicial" }
        val controller = HomeNavigationController()
        controller.bind(
            HomeNavigationController.NavigationViews(
                card = card,
                progress = null,
                distance = null,
                street = street,
                turn = null,
                eta = null
            )
        )

        controller.clear()
        controller.render(NavigationState.State(active = true, instruction = "Nueva calle"))

        assertEquals(View.GONE, card.visibility)
        assertEquals("Inicial", street.text.toString())
    }

    @Test
    fun renderSkipsRedundantIconAndUnchangedTextUpdatesWhenOnlyDistanceChanges() {
        val context = RuntimeEnvironment.getApplication().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val imageResources = mutableListOf<Int>()
        val streetTexts = mutableListOf<String>()
        val etaTexts = mutableListOf<String>()
        val distanceTexts = mutableListOf<String>()

        val turn = object : ImageView(context) {
            private var ready = false
            init { ready = true }
            override fun setImageResource(resId: Int) {
                super.setImageResource(resId)
                if (ready) imageResources += resId
            }
        }
        val street = object : TextView(context) {
            private var ready = false
            init { ready = true }
            override fun setText(text: CharSequence?, type: BufferType?) {
                super.setText(text, type)
                if (ready) streetTexts += text?.toString().orEmpty()
            }
        }
        val eta = object : TextView(context) {
            private var ready = false
            init { ready = true }
            override fun setText(text: CharSequence?, type: BufferType?) {
                super.setText(text, type)
                if (ready) etaTexts += text?.toString().orEmpty()
            }
        }
        val distance = object : TextView(context) {
            private var ready = false
            init { ready = true }
            override fun setText(text: CharSequence?, type: BufferType?) {
                super.setText(text, type)
                if (ready) distanceTexts += text?.toString().orEmpty()
            }
        }

        val controller = HomeNavigationController()
        controller.bind(
            HomeNavigationController.NavigationViews(
                card = View(context).apply { visibility = View.GONE },
                progress = null,
                distance = distance,
                street = street,
                turn = turn,
                eta = eta
            )
        )

        controller.render(
            NavigationState.State(
                active = true,
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                distance = "300 m",
                instruction = "Calle Mayor",
                eta = "12 min"
            )
        )
        controller.render(
            NavigationState.State(
                active = true,
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                distance = "250 m",
                instruction = "Calle Mayor",
                eta = "12 min"
            )
        )

        assertEquals(listOf(R.drawable.ic_nav_turn_left), imageResources)
        assertEquals(listOf("Calle Mayor"), streetTexts)
        assertEquals(listOf("12 min"), etaTexts)
        assertEquals(listOf("300 m", "250 m"), distanceTexts)
    }
}
