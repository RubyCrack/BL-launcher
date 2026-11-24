package com.ruben.launcherruby.ui.home.music

import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeMusicModeControlsControllerTest {
    private val views = FakeViewPort()
    private val controller = HomeMusicModeControlsController(views)

    @Test
    fun radioHidesBothModeControls() {
        controller.render(
            state = state(packageName = "com.spotify.music", supportsShuffle = true, supportsRepeat = true),
            isRadio = true,
            useClassicPresentation = true,
            accent = ACCENT
        )

        assertEquals(ShuffleRender(false, false, false, DISABLED_ALPHA, DIM), views.shuffle)
        assertEquals(
            RepeatRender(false, false, false, R.drawable.ic_classic_repeat, DIM),
            views.repeat
        )
    }

    @Test
    fun classicSpotifyReservesUnsupportedControls() {
        controller.render(
            state = state(packageName = "com.spotify.music"),
            isRadio = false,
            useClassicPresentation = true,
            accent = ACCENT
        )

        assertEquals(ShuffleRender(true, false, false, DISABLED_ALPHA, DIM), views.shuffle)
        assertEquals(
            RepeatRender(true, false, false, R.drawable.ic_classic_repeat, DIM),
            views.repeat
        )
    }

    @Test
    fun classicRepeatOneUsesClassicIconAndAccent() {
        controller.render(
            state = state(
                packageName = "org.example.player",
                supportsRepeat = true,
                repeatMode = PlaybackStateCompat.REPEAT_MODE_ONE
            ),
            isRadio = false,
            useClassicPresentation = true,
            accent = ACCENT
        )

        assertEquals(
            RepeatRender(true, true, true, R.drawable.ic_classic_repeat_one, SAFE_ACCENT),
            views.repeat
        )
    }

    @Test
    fun nonClassicSourceFollowsPublishedCapabilities() {
        controller.render(
            state = state(
                packageName = "org.example.player",
                supportsShuffle = true,
                supportsRepeat = false,
                shuffleOn = true
            ),
            isRadio = false,
            useClassicPresentation = false,
            accent = ACCENT
        )

        assertEquals(ShuffleRender(true, true, true, 1f, SAFE_ACCENT), views.shuffle)
        assertEquals(
            RepeatRender(false, false, false, R.drawable.ic_repeat, DIM),
            views.repeat
        )
    }

    @Test
    fun nonClassicRepeatAllUsesRegularIconAndAccent() {
        controller.render(
            state = state(
                packageName = "org.example.player",
                supportsRepeat = true,
                repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL
            ),
            isRadio = false,
            useClassicPresentation = false,
            accent = ACCENT
        )

        assertEquals(
            RepeatRender(true, true, true, R.drawable.ic_repeat, SAFE_ACCENT),
            views.repeat
        )
    }

    @Test
    fun activeModesUseReadableArtworkAccentWhileEnabledInactiveModesStayReadable() {
        val artworkAccent = 0xFF00C853.toInt()
        controller.render(
            state = state(
                packageName = "org.example.player",
                supportsShuffle = true,
                supportsRepeat = true,
                shuffleOn = true,
                repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL
            ),
            isRadio = false,
            useClassicPresentation = false,
            accent = artworkAccent
        )

        assertEquals(MusicPanelContrastPolicy.safeForeground(artworkAccent), views.shuffle?.tintColor)
        assertEquals(MusicPanelContrastPolicy.safeForeground(artworkAccent), views.repeat?.tintColor)

        controller.render(
            state = state(
                packageName = "org.example.player",
                supportsShuffle = true,
                supportsRepeat = true
            ),
            isRadio = false,
            useClassicPresentation = false,
            accent = artworkAccent
        )

        assertEquals(MusicPanelContrastPolicy.INACTIVE_FOREGROUND, views.shuffle?.tintColor)
        assertEquals(MusicPanelContrastPolicy.INACTIVE_FOREGROUND, views.repeat?.tintColor)
    }

    @Test
    fun progressUsesReadableForegroundAndOpaqueNeutralTrack() {
        controller.applyProgressColor(0xFF336699.toInt())

        assertEquals(ProgressColors(MusicPanelContrastPolicy.safeForeground(0xFF336699.toInt()), MusicPanelContrastPolicy.PROGRESS_TRACK), views.progressColors)
    }

    @Test
    fun unsupportedActiveModesDoNotAppearSelected() {
        controller.render(
            state = state("com.spotify.music", shuffleOn = true, repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL),
            isRadio = false,
            useClassicPresentation = true,
            accent = ACCENT
        )

        assertEquals(false to false, views.selectedModes)
        assertEquals(DIM, views.shuffle?.tintColor)
        assertEquals(DIM, views.repeat?.tintColor)
        assertEquals(DISABLED_ALPHA, views.shuffle?.alpha)
    }

    @Test
    fun enabledModesExposeSelectionIndependentlyOfColor() {
        controller.render(
            state = state("org.example.player", supportsShuffle = true, supportsRepeat = true,
                shuffleOn = true, repeatMode = PlaybackStateCompat.REPEAT_MODE_GROUP),
            isRadio = false,
            useClassicPresentation = false,
            accent = ACCENT
        )
        assertEquals(true to true, views.selectedModes)

        controller.render(
            state = state("org.example.player", supportsShuffle = true, supportsRepeat = true),
            isRadio = false,
            useClassicPresentation = false,
            accent = ACCENT
        )
        assertEquals(false to false, views.selectedModes)
    }

    private fun state(
        packageName: String,
        supportsShuffle: Boolean = false,
        supportsRepeat: Boolean = false,
        shuffleOn: Boolean = false,
        repeatMode: Int = PlaybackStateCompat.REPEAT_MODE_NONE
    ) = MusicManager.MusicState(
        paqueteApp = packageName,
        soportaShuffle = supportsShuffle,
        soportaRepeat = supportsRepeat,
        shuffleOn = shuffleOn,
        repeatMode = repeatMode
    )

    private class FakeViewPort : HomeMusicModeControlsViewPort {
        var shuffle: ShuffleRender? = null
        var repeat: RepeatRender? = null
        var progressColors: ProgressColors? = null
        val selectedModes: Pair<Boolean, Boolean>?
            get() = shuffle?.let { s -> repeat?.let { r -> s.selected to r.selected } }

        override fun renderShuffle(
            visible: Boolean,
            enabled: Boolean,
            selected: Boolean,
            alpha: Float,
            tintColor: Int
        ) {
            shuffle = ShuffleRender(visible, enabled, selected, alpha, tintColor)
        }

        override fun renderRepeat(
            visible: Boolean,
            enabled: Boolean,
            selected: Boolean,
            repeatMode: Int,
            alpha: Float,
            iconRes: Int,
            tintColor: Int
        ) {
            repeat = RepeatRender(visible, enabled, selected, iconRes, tintColor)
        }

        override fun applyProgressColors(progressColor: Int, trackColor: Int) {
            progressColors = ProgressColors(progressColor, trackColor)
        }
    }

    private data class ShuffleRender(
        val visible: Boolean,
        val enabled: Boolean,
        val selected: Boolean,
        val alpha: Float,
        val tintColor: Int
    )

    private data class RepeatRender(
        val visible: Boolean,
        val enabled: Boolean,
        val selected: Boolean,
        val iconRes: Int,
        val tintColor: Int
    )

    private data class ProgressColors(val progressColor: Int, val trackColor: Int)

    private companion object {
        const val DISABLED_ALPHA = 0.45f
        const val ACCENT = 0xFF00C853.toInt()
        const val DIM = 0x80FFFFFF.toInt()
        val SAFE_ACCENT = MusicPanelContrastPolicy.safeForeground(ACCENT)
    }
}
