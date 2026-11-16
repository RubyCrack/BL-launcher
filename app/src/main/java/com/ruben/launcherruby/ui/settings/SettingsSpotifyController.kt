package com.ruben.launcherruby.ui.settings

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.features.spotify.auth.*
import com.ruben.launcherruby.features.spotify.SpotifyServices
import kotlinx.coroutines.flow.collectLatest
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.common.SpotifyIconResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class SettingsSpotifyController(
    private val activity: AppCompatActivity,
    private val profiles: ProfilePrefsManager,
    private val scope: LifecycleCoroutineScope,
    private val model: SettingsSpotifyViewModel,
    private val guard: DrivingActionGuard,
    private val openBrowser: (String) -> Boolean = { url ->
        try { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))); true }
        catch (_: android.content.ActivityNotFoundException) { false }
        catch (_: SecurityException) { false }
    }
) {
    private var bound: TabFunctionsMusicPlaybackBinding? = null
    private var collector: Job? = null
    private var loadedAvatarUrl: String? = null

    fun bind(binding: TabFunctionsMusicPlaybackBinding) {
        bound = binding
        renderSpotifyIcon(binding)
        binding.btnSpotifyConnect.setOnClickListener { guard.runWhenStationary("conectar Spotify") { model.connect(profiles.activeProfile) } }
        binding.btnSpotifyProbe.setOnClickListener { model.probe(profiles.activeProfile) }
        binding.btnSpotifyDisconnect.setOnClickListener { model.disconnect(profiles.activeProfile) }
        binding.btnSpotifyCancel.setOnClickListener { model.cancelAuthorization() }
    }
    fun refreshTheme() {
        bound?.let(::renderSpotifyIcon)
    }
    fun onShow(binding: TabFunctionsMusicPlaybackBinding): Job {
        collector?.cancel()
        loadedAvatarUrl = null
        bind(binding)
        model.loadLocal(profiles.activeProfile)
        return scope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.onSettingsResumed()
                // Profile identity may refresh on return; playback checks remain explicit.
                model.loadLocal(profiles.activeProfile)
                try {
                    model.state.collectLatest { state ->
                        render(binding, state)
                        if (state is SpotifyConnectionState.AwaitingConsent) {
                            model.browserLaunchResult(state.request.generation, openBrowser(state.request.authorizationUrl))
                        }
                        val avatar = user(state)?.avatarUrl
                        if (!avatar.isNullOrBlank() && loadedAvatarUrl != avatar) {
                            val profile = profiles.activeProfile
                            val services = SpotifyServices.get(activity.applicationContext)
                            val generation = services.accounts.generation(profile)
                            val size = (64 * activity.resources.displayMetrics.density).toInt()
                            val image = services.artwork.load(profile, generation, avatar, size)
                            if (!activity.isDestroyed && !activity.isFinishing &&
                                profile == profiles.activeProfile &&
                                generation == services.accounts.generation(profile) &&
                                image != null
                            ) {
                                loadedAvatarUrl = avatar
                                binding.imgSpotifyAvatar.setImageBitmap(image)
                            }
                        }
                    }
                } finally { model.cancelProbe() }
            }
        }.also { collector = it }
    }
    fun onPause() { model.cancelProbe() }
    fun close() {
        collector?.cancel(); collector = null
        loadedAvatarUrl = null
        bound?.let {
            it.btnSpotifyConnect.setOnClickListener(null); it.btnSpotifyProbe.setOnClickListener(null)
            it.btnSpotifyDisconnect.setOnClickListener(null); it.btnSpotifyCancel.setOnClickListener(null)
        }
        bound = null
    }
    private fun render(binding: TabFunctionsMusicPlaybackBinding, state: SpotifyConnectionState) {
        val text = when (state) {
            SpotifyConnectionState.LoadingLocal -> activity.getString(R.string.spotify_loading_local)
            SpotifyConnectionState.Disconnected -> activity.getString(R.string.spotify_link_prompt)
            is SpotifyConnectionState.AwaitingConsent, SpotifyConnectionState.Authorizing -> activity.getString(R.string.spotify_authorizing)
            is SpotifyConnectionState.Connected -> activity.getString(R.string.spotify_account_ready)
            SpotifyConnectionState.Checking -> activity.getString(R.string.spotify_checking)
            is SpotifyConnectionState.Checked -> if (!state.probe.available) activity.getString(R.string.spotify_player_waiting)
                else activity.getString(if (state.probe.isPlaying) R.string.spotify_player_playing else R.string.spotify_player_paused,
                    state.probe.deviceName ?: activity.getString(R.string.spotify_unknown_device))
            is SpotifyConnectionState.Failed -> activity.getString(when (state.reason) {
                SpotifyFailure.NETWORK -> R.string.spotify_error_network
                SpotifyFailure.INVALID_RESPONSE -> R.string.spotify_error_response
                SpotifyFailure.RECONNECT_REQUIRED -> R.string.spotify_error_reconnect
                SpotifyFailure.FORBIDDEN -> R.string.spotify_error_forbidden
                SpotifyFailure.RATE_LIMITED -> R.string.spotify_error_rate
                SpotifyFailure.PORT_IN_USE -> R.string.spotify_error_port
                SpotifyFailure.NO_BROWSER -> R.string.spotify_error_browser
                SpotifyFailure.STORAGE -> R.string.spotify_error_storage
                SpotifyFailure.EXPIRED -> R.string.spotify_error_expired
                SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED -> R.string.spotify_play_permission
                SpotifyFailure.NOT_FOUND -> R.string.spotify_playlist_missing
                SpotifyFailure.NO_ACTIVE_DEVICE -> R.string.spotify_no_active_device
            })
        }
        if (binding.txtSpotifyStatus.text.toString() != text) binding.txtSpotifyStatus.text = text
        val consent = state is SpotifyConnectionState.AwaitingConsent || state == SpotifyConnectionState.Authorizing
        val busy = consent || state == SpotifyConnectionState.Checking || state == SpotifyConnectionState.LoadingLocal
        binding.spotifyProgress.visibility = if (busy) View.VISIBLE else View.GONE
        val user = user(state)
        binding.spotifyIdentity.visibility = if (user != null) View.VISIBLE else View.GONE
        val avatarUrl = user?.avatarUrl
        if (avatarUrl.isNullOrBlank() || loadedAvatarUrl != avatarUrl) {
            loadedAvatarUrl = null
            binding.imgSpotifyAvatar.setImageResource(android.R.drawable.ic_menu_myplaces)
        }
        binding.txtSpotifyUserName.text = user?.displayName.orEmpty()
        val product = when (user?.product) {
            "premium" -> R.string.spotify_product_premium
            "free", "open" -> R.string.spotify_product_free
            else -> null
        }
        binding.txtSpotifyProduct.visibility = if (product != null) View.VISIBLE else View.GONE
        binding.txtSpotifyProduct.text = product?.let(activity::getString).orEmpty()
        enabled(binding.btnSpotifyConnect, !busy)
        enabled(binding.btnSpotifyProbe, !busy && model.hasLocalAccount)
        enabled(binding.btnSpotifyDisconnect, !busy && (model.hasLocalAccount || state is SpotifyConnectionState.Failed))
        binding.btnSpotifyCancel.visibility = if (consent) View.VISIBLE else View.GONE
    }
    private fun user(state: SpotifyConnectionState): SpotifyUserProfile? = when (state) {
        is SpotifyConnectionState.Connected -> state.user
        is SpotifyConnectionState.Checked -> state.user
        else -> null
    }
    private fun enabled(view: TextView, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.45f
    }

    private fun renderSpotifyIcon(binding: TabFunctionsMusicPlaybackBinding) {
        val theme = profiles.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        val drawable = SpotifyIconResolver.drawableFor("com.spotify.music", theme)
            ?: R.drawable.ic_spotify_dark
        binding.imgSpotifyLogo.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            imageTintList = null
            clearColorFilter()
            setImageResource(drawable)
        }
    }
}
