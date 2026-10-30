package com.ruben.launcherruby.ui.home.music

import kotlin.math.roundToInt

/** The same renderer serves each dashboard; only its measured viewport and scrims vary. */
internal enum class HomeMusicBackdropProfile {
    CLASSIC,
    CARD,
    PERFORMANCE
}

internal data class HomeMusicBackdropOutputSize(val width: Int, val height: Int)

internal data class HomeMusicBackdropCrop(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/** Only bitmap-affecting inputs belong in the cache key. */
internal data class HomeMusicBackdropGeometry(
    val profile: HomeMusicBackdropProfile,
    val viewportWidth: Int,
    val viewportHeight: Int
)

internal object HomeMusicBackdropRenderingPolicy {
    const val MAX_EDGE_PX = 384
    const val MIN_SCRIM_ALPHA = 0xB3
    const val EDGE_FADE_FRACTION = 0.16f

    fun edgeFadeFraction(profile: HomeMusicBackdropProfile): Float =
        if (profile == HomeMusicBackdropProfile.CARD) 0.08f else EDGE_FADE_FRACTION

    fun edgeFadeAlpha(profile: HomeMusicBackdropProfile): Int =
        if (profile == HomeMusicBackdropProfile.CARD) 0x60 else 0xFF

    fun outputSize(viewWidth: Int, viewHeight: Int): HomeMusicBackdropOutputSize {
        require(viewWidth > 0 && viewHeight > 0)
        val scale = minOf(1f, MAX_EDGE_PX.toFloat() / maxOf(viewWidth, viewHeight))
        return HomeMusicBackdropOutputSize(
            width = (viewWidth * scale).roundToInt().coerceAtLeast(1),
            height = (viewHeight * scale).roundToInt().coerceAtLeast(1)
        )
    }

    fun centerCrop(sourceWidth: Int, sourceHeight: Int, outputWidth: Int, outputHeight: Int): HomeMusicBackdropCrop {
        require(sourceWidth > 0 && sourceHeight > 0 && outputWidth > 0 && outputHeight > 0)
        val sourceAspect = sourceWidth.toFloat() / sourceHeight
        val outputAspect = outputWidth.toFloat() / outputHeight
        return if (sourceAspect > outputAspect) {
            val width = outputAspect / sourceAspect
            HomeMusicBackdropCrop((1f - width) / 2f, 0f, (1f + width) / 2f, 1f)
        } else {
            val height = sourceAspect / outputAspect
            HomeMusicBackdropCrop(0f, (1f - height) / 2f, 1f, (1f + height) / 2f)
        }
    }

}
