package com.ruben.launcherruby.ui.settings

import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SettingsSpotifyCardTest {
    @Test fun rendersBusyIdentityAndPlayerStatesInLightAndDarkThemes() {
        for (theme in listOf(R.style.Theme_LauncherRuby, androidx.appcompat.R.style.Theme_AppCompat_Light)) {
            val owner = Robolectric.buildActivity(AppCompatActivity::class.java)
            owner.get().setTheme(theme)
            val activity = owner.setup().get()
            try {
                val binding = TabFunctionsMusicPlaybackBinding.inflate(activity.layoutInflater)
                val controller = SettingsSpotifyController(activity, mockk<ProfilePrefsManager>(), mockk<LifecycleCoroutineScope>(),
                    SettingsSpotifyViewModel(mockk<SpotifyAccountRepository>()), mockk<DrivingActionGuard>())
                val render = controller.javaClass.getDeclaredMethod("render", TabFunctionsMusicPlaybackBinding::class.java,
                    SpotifyConnectionState::class.java).apply { isAccessible = true }
                for (busy in listOf(SpotifyConnectionState.Authorizing, SpotifyConnectionState.Checking, SpotifyConnectionState.LoadingLocal)) {
                    render.invoke(controller, binding, busy)
                    assertEquals(View.VISIBLE, binding.spotifyProgress.visibility)
                    assertFalse(binding.btnSpotifyConnect.isEnabled)
                }
                val user = SpotifyUserProfile("driver", "Nombre del conductor", "premium", null)
                render.invoke(controller, binding, SpotifyConnectionState.Connected(user))
                assertEquals("Nombre del conductor", binding.txtSpotifyUserName.text.toString())
                assertEquals("Premium", binding.txtSpotifyProduct.text.toString())
                assertEquals(View.GONE, binding.spotifyProgress.visibility)
                for ((playing, label) in listOf(true to "Reproduciendo en: AC8257", false to "En pausa en: AC8257")) {
                    render.invoke(controller, binding, SpotifyConnectionState.Checked(SpotifyPlaybackProbe("AC8257", null, playing, true), user))
                    assertEquals(label, binding.txtSpotifyStatus.text.toString())
                }
                render.invoke(controller, binding, SpotifyConnectionState.Checked(SpotifyPlaybackProbe(null, null, false, false), user.copy(product = "open")))
                assertEquals("Conexión correcta · Sin reproducción activa", binding.txtSpotifyStatus.text.toString())
                assertEquals("Free", binding.txtSpotifyProduct.text.toString())
                render.invoke(controller, binding, SpotifyConnectionState.Disconnected)
                assertEquals(View.GONE, binding.spotifyIdentity.visibility)
                assertEquals("", binding.txtSpotifyUserName.text.toString())
            } finally { owner.pause().stop().destroy() }
        }
    }
}
