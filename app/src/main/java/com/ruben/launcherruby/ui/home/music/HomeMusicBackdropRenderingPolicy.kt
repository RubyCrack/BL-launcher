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

internal data class HomeMusicBackdropFade(
    val startPx: Int,
    val endPx: Int,
    val darkAtStart: Boolean = false
)

/** All fade stops are pixels inside the current backdrop parent's content viewport. */
internal data class HomeMusicBackdropGeometry(
    val profile: HomeMusicBackdropProfile,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val horizontalFade: HomeMusicBackdropFade? = null,
    val bottomFade: HomeMusicBackdropFade? = null,
    val headerFade: HomeMusicBackdropFade? = null,
    val lowerFade: HomeMusicBackdropFade? = null
)

internal object HomeMusicBackdropRenderingPolicy {
    const val MAX_EDGE_PX = 384
    const val SINGLE_SCRIM_ALPHA = 0xB3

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

    fun classicGeometry(
        width: Int,
        height: Int,
        earliestTextLeft: Int,
        earliestControlTop: Int,
        horizontalFadePx: Int,
        verticalFadePx: Int,
        safetyMarginPx: Int
    ): HomeMusicBackdropGeometry {
        require(width > 0 && height > 0 && horizontalFadePx > 0 && verticalFadePx > 0)
        val textBoundary = earliestTextLeft - safetyMarginPx
        val controlBoundary = earliestControlTop - safetyMarginPx
        return HomeMusicBackdropGeometry(
            profile = HomeMusicBackdropProfile.CLASSIC,
            viewportWidth = width,
            viewportHeight = height,
            horizontalFade = HomeMusicBackdropFade(textBoundary - horizontalFadePx, textBoundary),
            bottomFade = HomeMusicBackdropFade(controlBoundary - verticalFadePx, controlBoundary)
        )
    }

    fun cardGeometry(
        width: Int,
        height: Int,
        headerBottom: Int,
        earliestLowerContentTop: Int,
        headerFadePx: Int,
        lowerFadePx: Int,
        safetyMarginPx: Int
    ): HomeMusicBackdropGeometry {
        require(width > 0 && height > 0 && headerFadePx > 0 && lowerFadePx > 0)
        val lowerBoundary = earliestLowerContentTop - safetyMarginPx
        val gap = lowerBoundary - headerBottom
        if (gap <= 1) {
            // Layouts with no usable middle band get a fully dark lower mask for safety.
            return HomeMusicBackdropGeometry(
                profile = HomeMusicBackdropProfile.CARD,
                viewportWidth = width,
                viewportHeight = height,
                headerFade = HomeMusicBackdropFade(headerBottom, headerBottom + 1, darkAtStart = true),
                lowerFade = HomeMusicBackdropFade(-height, 0)
            )
        }
        val headerDistance = minOf(headerFadePx, maxOf(1, gap / 3))
        val lowerDistance = minOf(lowerFadePx, maxOf(1, gap - headerDistance))
        return HomeMusicBackdropGeometry(
            profile = HomeMusicBackdropProfile.CARD,
            viewportWidth = width,
            viewportHeight = height,
            headerFade = HomeMusicBackdropFade(
                startPx = headerBottom,
                endPx = headerBottom + headerDistance,
                darkAtStart = true
            ),
            lowerFade = HomeMusicBackdropFade(
                startPx = lowerBoundary - lowerDistance,
                endPx = lowerBoundary
            )
        )
    }

    fun performanceGeometry(
        width: Int,
        height: Int,
        earliestTextOrControlLeft: Int,
        horizontalFadePx: Int,
        safetyMarginPx: Int
    ): HomeMusicBackdropGeometry {
        require(width > 0 && height > 0 && horizontalFadePx > 0)
        val boundary = earliestTextOrControlLeft - safetyMarginPx
        return HomeMusicBackdropGeometry(
            profile = HomeMusicBackdropProfile.PERFORMANCE,
            viewportWidth = width,
            viewportHeight = height,
            horizontalFade = HomeMusicBackdropFade(boundary - horizontalFadePx, boundary)
        )
    }

    /** Alpha of the black scrim at a normalized output pixel, matching Canvas source-over drawing. */
    fun scrimAlphaAt(geometry: HomeMusicBackdropGeometry, x: Float, y: Float): Int {
        val px = x.coerceIn(0f, 1f) * geometry.viewportWidth
        val py = y.coerceIn(0f, 1f) * geometry.viewportHeight
        val horizontal = geometry.horizontalFade?.let { fadeAlpha(it, px) * SINGLE_SCRIM_ALPHA / 255f } ?: 0f
        val bottom = geometry.bottomFade?.let { fadeAlpha(it, py) * SINGLE_SCRIM_ALPHA / 255f } ?: 0f
        val header = geometry.headerFade?.let { fadeAlpha(it, py) * SINGLE_SCRIM_ALPHA / 255f } ?: 0f
        val lower = geometry.lowerFade?.let { fadeAlpha(it, py) * SINGLE_SCRIM_ALPHA / 255f } ?: 0f
        val independentAlpha = when (geometry.profile) {
            HomeMusicBackdropProfile.CLASSIC -> compositeAlpha(horizontal, bottom)
            HomeMusicBackdropProfile.CARD -> compositeAlpha(header, lower)
            HomeMusicBackdropProfile.PERFORMANCE -> horizontal
        }
        return (independentAlpha * 255f).roundToInt()
    }

    private fun fadeAlpha(fade: HomeMusicBackdropFade, pixel: Float): Float {
        val fraction = ((pixel - fade.startPx) / (fade.endPx - fade.startPx)).coerceIn(0f, 1f)
        return if (fade.darkAtStart) 1f - fraction else fraction
    }

    private fun compositeAlpha(first: Float, second: Float): Float =
        1f - (1f - first) * (1f - second)
}
