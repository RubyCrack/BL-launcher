package com.ruben.launcherruby.ui.home.music

import android.content.res.ColorStateList
import android.support.v4.media.session.PlaybackStateCompat
import android.view.View
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews

interface HomeMusicModeControlsViewPort {
    fun renderShuffle(
        visible: Boolean,
        enabled: Boolean,
        selected: Boolean,
        alpha: Float,
        tintColor: Int
    )

    fun renderRepeat(
        visible: Boolean,
        enabled: Boolean,
        selected: Boolean,
        repeatMode: Int,
        alpha: Float,
        iconRes: Int,
        tintColor: Int
    )

    fun applyProgressColors(progressColor: Int, trackColor: Int)
}

class HomeMusicModeControlsController(
    private val views: HomeMusicModeControlsViewPort
) {
    constructor(views: HomeViews) : this(AndroidHomeMusicModeControlsViewPort(views))

    private var cachedAccent: Int? = null
    private var cachedForeground = MusicPanelContrastPolicy.INACTIVE_FOREGROUND

    fun render(
        state: MusicManager.MusicState,
        isRadio: Boolean,
        useClassicPresentation: Boolean,
        accent: Int
    ) {
        val presentation = MusicModeControlsPolicy.resolve(
            packageName = state.paqueteApp,
            isRadio = isRadio,
            supportsShuffle = state.soportaShuffle,
            supportsRepeat = state.soportaRepeat,
            useClassicPresentation = useClassicPresentation
        )

        val foreground = safeAccent(accent)
        views.renderShuffle(
            visible = presentation.showShuffle,
            enabled = presentation.enableShuffle,
            selected = presentation.enableShuffle && state.shuffleOn,
            alpha = enabledAlpha(presentation.enableShuffle),
            tintColor = modeTint(presentation.enableShuffle, state.shuffleOn, foreground)
        )

        val repeatActive = state.repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE ||
            state.repeatMode == PlaybackStateCompat.REPEAT_MODE_ALL ||
            state.repeatMode == PlaybackStateCompat.REPEAT_MODE_GROUP
        views.renderRepeat(
            visible = presentation.showRepeat,
            enabled = presentation.enableRepeat,
            selected = presentation.enableRepeat && repeatActive,
            repeatMode = state.repeatMode,
            alpha = enabledAlpha(presentation.enableRepeat),
            iconRes = repeatIcon(state.repeatMode, useClassicPresentation),
            tintColor = modeTint(presentation.enableRepeat, repeatActive, foreground)
        )
    }

    fun applyProgressColor(color: Int) {
        views.applyProgressColors(
            progressColor = safeAccent(color),
            trackColor = MusicPanelContrastPolicy.PROGRESS_TRACK
        )
    }

    private fun safeAccent(accent: Int): Int {
        if (cachedAccent != accent) {
            cachedForeground = MusicPanelContrastPolicy.safeForeground(accent)
            cachedAccent = accent
        }
        return cachedForeground
    }

    private fun modeTint(enabled: Boolean, selected: Boolean, accent: Int): Int = when {
        !enabled -> DISABLED_TINT
        selected -> accent
        else -> MusicPanelContrastPolicy.INACTIVE_FOREGROUND
    }

    private fun repeatIcon(repeatMode: Int, classic: Boolean): Int =
        if (repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE) {
            if (classic) R.drawable.ic_classic_repeat_one else R.drawable.ic_repeat_one
        } else {
            if (classic) R.drawable.ic_classic_repeat else R.drawable.ic_repeat
        }

    private fun enabledAlpha(enabled: Boolean): Float = if (enabled) 1f else DISABLED_ALPHA

    private companion object {
        const val DISABLED_ALPHA = 0.45f
        const val DISABLED_TINT = 0x80FFFFFF.toInt()
    }
}

private class AndroidHomeMusicModeControlsViewPort(
    private val views: HomeViews
) : HomeMusicModeControlsViewPort {
    private var lastShuffleView: View? = null
    private var lastShuffleTint: Int? = null
    private var lastRepeatView: View? = null
    private var lastRepeatIconRes: Int? = null
    private var lastRepeatTint: Int? = null

    override fun renderShuffle(
        visible: Boolean,
        enabled: Boolean,
        selected: Boolean,
        alpha: Float,
        tintColor: Int
    ) {
        views.btnShuffle?.apply {
            if (lastShuffleView !== this) {
                lastShuffleView = this
                lastShuffleTint = null
            }
            val targetVis = visible.toVisibility()
            if (visibility != targetVis) visibility = targetVis
            if (isEnabled != enabled) isEnabled = enabled
            if (isSelected != selected) isSelected = selected
            if (this.alpha != alpha) this.alpha = alpha
            if (lastShuffleTint != tintColor) {
                imageTintList = ColorStateList.valueOf(tintColor)
                lastShuffleTint = tintColor
            }
            val desc = context.getString(
                when {
                    !enabled -> R.string.music_shuffle_unavailable
                    selected -> R.string.music_shuffle_on
                    else -> R.string.music_shuffle_off
                }
            )
            if (contentDescription != desc) contentDescription = desc
        }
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
        views.btnRepeat?.apply {
            if (lastRepeatView !== this) {
                lastRepeatView = this
                lastRepeatIconRes = null
                lastRepeatTint = null
            }
            val targetVis = visible.toVisibility()
            if (visibility != targetVis) visibility = targetVis
            if (isEnabled != enabled) isEnabled = enabled
            if (isSelected != selected) isSelected = selected
            if (this.alpha != alpha) this.alpha = alpha
            if (lastRepeatIconRes != iconRes) {
                setImageResource(iconRes)
                lastRepeatIconRes = iconRes
            }
            if (lastRepeatTint != tintColor) {
                imageTintList = ColorStateList.valueOf(tintColor)
                lastRepeatTint = tintColor
            }
            val desc = context.getString(
                when {
                    !enabled -> R.string.music_repeat_unavailable
                    !selected -> R.string.music_repeat_off
                    repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE -> R.string.music_repeat_one
                    else -> R.string.music_repeat_all
                }
            )
            if (contentDescription != desc) contentDescription = desc
        }
    }

    override fun applyProgressColors(progressColor: Int, trackColor: Int) {
        // HomeDashboardCoordinator/ThemeManager overwrite progress tints with raw accent first,
        // so always restore progressColor (HorizontalFillProgressView/PillProgressView skip no-ops internally).
        views.musicProgress?.apply {
            progressTintList = ColorStateList.valueOf(progressColor)
            progressBackgroundTintList = ColorStateList.valueOf(trackColor)
        }
        views.musicProgressBlock?.apply {
            setProgressColor(progressColor)
            setTrackColor(trackColor)
        }
        views.musicProgressRing?.apply {
            setProgressColor(progressColor)
            setTrackColor(trackColor)
        }
    }

    private fun Boolean.toVisibility(): Int = if (this) View.VISIBLE else View.GONE
}
