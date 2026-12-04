package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMusicBackdropHostObserverTest {

    @Test
    fun observeNullDetachesPreviousHostAndDetachResetsSize() {
        val controller = Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = FrameLayout(activity)
            activity.setContentView(container)
            val hostA = View(activity)
            val hostB = View(activity)
            container.addView(hostA, 320, 120)
            container.addView(hostB, 400, 140)
            container.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY))
            container.layout(0, 0, 800, 480)

            val events = mutableListOf<Boolean>()
            val observer = HomeMusicBackdropHostObserver { events.add(it) }

            observer.observe(hostA)
            assertEquals(listOf(true), events)

            // Detaching hostA notifies false and clears cached geometry so re-attaching re-notifies true.
            container.removeView(hostA)
            assertEquals(listOf(true, false), events)

            container.addView(hostA, 320, 120)
            container.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY))
            container.layout(0, 0, 800, 480)
            assertEquals(true, events.last())

            // observe(null) must detach completely so later layout changes do not fire events.
            val countBeforeNull = events.size
            observer.observe(null)
            hostA.layout(0, 0, 500, 200)
            assertEquals(countBeforeNull, events.size)

            observer.sync(hostB)
            val countAfterSync = events.size
            observer.sync(hostB)
            assertEquals(countAfterSync, events.size)
            observer.onDestroy()
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
