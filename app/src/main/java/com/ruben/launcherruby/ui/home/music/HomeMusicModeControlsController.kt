package com.ruben.launcherruby.ui.home.music

import android.content.res.ColorStateList
import android.support.v4.media.session.PlaybackStateCompat
import android.view.View
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.home.HomeViews

interface HomeMusicModeControlsViewPort {
    fun renderShuffle(visible: Boolean, enabled: Boolean, alpha: Float, tintColor: Int)
    fun renderRepeat(visible: Boolean, enabled: Boolean, alpha: Float, iconRes: Int, tintColor: Int)
    fun applyProgressColors(progressColor: Int, trackColor: Int)
}

class HomeMusicModeControlsController(
    private val views: HomeMusicModeControlsViewPort
) {
    constructor(views: HomeViews) : this(AndroidHomeMusicModeControlsViewPort(views))

    fun render(
        state: MusicManager.MusicState,
        isRadio: Boolean,
        useClassicPresentation: Boolean,
        accent: Int
    ) {
        val presentation = if (useClassicPresentation) {
            MusicModeControlsPolicy.resolve(
                packageName = state.paqueteApp,
                isRadio = isRadio,
                supportsShuffle = state.soportaShuffle,
                supportsRepeat = state.soportaRepeat
            )
        } else {
            MusicModeControlsPolicy.Presentation(
                showShuffle = !isRadio && state.soportaShuffle,
                enableShuffle = state.soportaShuffle,
                showRepeat = !isRadio && state.soportaRepeat,
                enableRepeat = state.soportaRepeat
            )
        }

        views.renderShuffle(
            visible = presentation.showShuffle,
            enabled = presentation.enableShuffle,
            alpha = enabledAlpha(presentation.enableShuffle),
            tintColor = if (state.shuffleOn) accent else INACTIVE_TINT
        )

        val repeatActive = state.repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE ||
            state.repeatMode == PlaybackStateCompat.REPEAT_MODE_ALL ||
            state.repeatMode == PlaybackStateCompat.REPEAT_MODE_GROUP
        views.renderRepeat(
            visible = presentation.showRepeat,
            enabled = presentation.enableRepeat,
            alpha = enabledAlpha(presentation.enableRepeat),
            iconRes = repeatIcon(state.repeatMode, useClassicPresentation),
            tintColor = if (repeatActive) accent else INACTIVE_TINT
        )
    }

    fun applyProgressColor(color: Int) {
        views.applyProgressColors(
            progressColor = color,
            trackColor = ColorUtils.setAlphaComponent(color, TRACK_ALPHA)
        )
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
        const val TRACK_ALPHA = 51
        const val INACTIVE_TINT = 0x80FFFFFF.toInt()
    }
}

private class AndroidHomeMusicModeControlsViewPort(
    private val views: HomeViews
) : HomeMusicModeControlsViewPort {
    override fun renderShuffle(visible: Boolean, enabled: Boolean, alpha: Float, tintColor: Int) {
        views.btnShuffle?.apply {
            visibility = visible.toVisibility()
            isEnabled = enabled
            this.alpha = alpha
            imageTintList = ColorStateList.valueOf(tintColor)
        }
    }

    override fun renderRepeat(
        visible: Boolean,
        enabled: Boolean,
        alpha: Float,
        iconRes: Int,
        tintColor: Int
    ) {
        views.btnRepeat?.apply {
            visibility = visible.toVisibility()
            isEnabled = enabled
            this.alpha = alpha
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(tintColor)
        }
    }

    override fun applyProgressColors(progressColor: Int, trackColor: Int) {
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
