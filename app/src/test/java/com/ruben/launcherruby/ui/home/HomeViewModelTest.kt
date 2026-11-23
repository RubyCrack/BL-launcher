package com.ruben.launcherruby.ui.home

import android.app.Application
import android.os.Looper
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import io.mockk.every
import io.mockk.spyk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeViewModelTest {

    @Test
    fun musicPresentationShortCircuitsNotificationPermissionWhenMediaIsActive() {
        val app = RuntimeEnvironment.getApplication()
        val viewModel = HomeViewModel(app)
        val spiedManager = spyk(viewModel.musicManager)
        every { spiedManager.tienePermisoNotificaciones() } returns false
        HomeViewModel::class.java.getDeclaredField("musicManager")
            .apply { isAccessible = true }
            .set(viewModel, spiedManager)
        try {
            val activePackageUi = viewModel.musicPresentation(
                MusicManager.MusicState(
                    paqueteApp = "com.spotify.music",
                    titulo = "Track",
                    artista = "Artist",
                    reproduciendo = true,
                    playbackStatus = PlaybackStatus.PLAYING
                )
            )
            assertEquals("Track", activePackageUi.tituloMostrable)

            val activeRadioUi = viewModel.musicPresentation(
                MusicManager.MusicState(
                    esRadio = true,
                    frecuenciaRadio = "98.5 MHz",
                    titulo = "FM 98.5",
                    playbackStatus = PlaybackStatus.PLAYING
                )
            )
            assertEquals("FM 98.5", activeRadioUi.tituloMostrable)

            verify(exactly = 0) { spiedManager.tienePermisoNotificaciones() }

            val idleUi = viewModel.musicPresentation(
                MusicManager.MusicState(
                    paqueteApp = "",
                    playbackStatus = PlaybackStatus.IDLE
                )
            )
            assertEquals(app.getString(R.string.music_access_required), idleUi.tituloMostrable)
            verify(exactly = 1) { spiedManager.tienePermisoNotificaciones() }
        } finally {
            HomeViewModel::class.java.getDeclaredMethod("onCleared")
                .apply { isAccessible = true }
                .invoke(viewModel)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
