package com.ruben.launcherruby.ui.home.music

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup

/** Dashboard-owned foreground views used to keep the actual current glyph/control bounds dark. */
internal data class HomeMusicBackdropForegroundAnchors(
    val horizontalContent: List<View> = emptyList(),
    val headerContent: List<View> = emptyList(),
    val lowerContent: List<View> = emptyList(),
    val bottomControls: List<View> = emptyList()
)

internal object HomeMusicBackdropGeometryResolver {
    fun resolve(
        parent: ViewGroup,
        profile: HomeMusicBackdropProfile,
        anchors: HomeMusicBackdropForegroundAnchors,
        density: Float
    ): HomeMusicBackdropGeometry? {
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        val height = parent.height - parent.paddingTop - parent.paddingBottom
        if (width <= 0 || height <= 0 || density <= 0f) return null

        fun bounds(views: List<View>): List<Rect> = views.mapNotNull { view ->
            if (!view.isShown || view.width <= 0 || view.height <= 0 || !isDescendant(view, parent)) {
                return@mapNotNull null
            }
            Rect().also { rect ->
                view.getDrawingRect(rect)
                parent.offsetDescendantRectToMyCoords(view, rect)
                rect.offset(-parent.paddingLeft, -parent.paddingTop)
            }.takeIf { rect ->
                rect.right > 0 && rect.bottom > 0 && rect.left < width && rect.top < height
            }
        }

        fun px(dp: Float): Int = (dp * density + 0.5f).toInt().coerceAtLeast(1)
        val safetyMargin = px(2f)
        return when (profile) {
            HomeMusicBackdropProfile.CLASSIC -> {
                val text = bounds(anchors.horizontalContent).minOfOrNull { it.left } ?: return null
                val controls = bounds(anchors.bottomControls).minOfOrNull { it.top } ?: return null
                HomeMusicBackdropRenderingPolicy.classicGeometry(
                    width = width,
                    height = height,
                    earliestTextLeft = text,
                    earliestControlTop = controls,
                    horizontalFadePx = px(24f),
                    verticalFadePx = px(26f),
                    safetyMarginPx = safetyMargin
                )
            }
            HomeMusicBackdropProfile.CARD -> {
                val headerBottom = bounds(anchors.headerContent).maxOfOrNull { it.bottom } ?: return null
                val lowerTop = bounds(anchors.lowerContent).minOfOrNull { it.top } ?: return null
                HomeMusicBackdropRenderingPolicy.cardGeometry(
                    width = width,
                    height = height,
                    headerBottom = headerBottom,
                    earliestLowerContentTop = lowerTop,
                    headerFadePx = px(8f),
                    lowerFadePx = px(24f),
                    safetyMarginPx = safetyMargin
                )
            }
            HomeMusicBackdropProfile.PERFORMANCE -> {
                val contentLeft = bounds(anchors.horizontalContent).minOfOrNull { it.left } ?: return null
                HomeMusicBackdropRenderingPolicy.performanceGeometry(
                    width = width,
                    height = height,
                    earliestTextOrControlLeft = contentLeft,
                    horizontalFadePx = px(24f),
                    safetyMarginPx = safetyMargin
                )
            }
        }
    }

    private fun isDescendant(view: View, ancestor: ViewGroup): Boolean {
        var current: View? = view
        while (current != null && current !== ancestor) {
            current = current.parent as? View
        }
        return current === ancestor
    }
}
