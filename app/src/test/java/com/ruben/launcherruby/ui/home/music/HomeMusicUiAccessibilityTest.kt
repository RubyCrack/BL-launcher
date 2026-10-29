package com.ruben.launcherruby.ui.home.music

import android.app.Application
import android.widget.ImageButton
import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMusicUiAccessibilityTest {
    @Test fun playPauseAnnouncesTheAvailableActionAfterEveryStateChange() {
        val context = RuntimeEnvironment.getApplication()
        val button = ImageButton(context).apply {
            contentDescription = context.getString(R.string.music_play_pause)
        }
        val controller = HomeMusicUiController()
        controller.bindViews(HomeMusicUiController.MusicViews(
            musicProgress = null, musicProgressBlock = null, musicProgressRing = null,
            albumCard = null, txtTimeCurrent = null, txtTimeTotal = null,
            btnPlayPause = button, controlsLayout = null, btnPrev = null, btnNext = null
        ), isCardLayout = false)

        for ((playing, action) in listOf(true to "Pausar", false to "Reproducir", true to "Pausar")) {
            controller.updateControls(false, false, true, "line", 180_000L, playing, false)
            assertEquals(action, button.contentDescription.toString())
        }
    }
}
