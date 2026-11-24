package com.ruben.launcherruby.ui.home.music

internal data class HomeMusicTimelinePresentation(
    val showLine: Boolean,
    val showBlock: Boolean,
    val showRing: Boolean,
    val showTimes: Boolean
)

internal object HomeMusicPresentationPolicy {
    fun timeline(
        isRadio: Boolean,
        durationMs: Long,
        style: String
    ): HomeMusicTimelinePresentation {
        val hasTimeline = !isRadio && durationMs > 0L
        return HomeMusicTimelinePresentation(
            showLine = hasTimeline && style == STYLE_LINE,
            showBlock = hasTimeline && style == STYLE_BLOCK,
            showRing = hasTimeline && style == STYLE_RING,
            showTimes = hasTimeline
        )
    }

    fun shouldToggleSurface(isRadio: Boolean, isPlaying: Boolean): Boolean =
        !isRadio || !isPlaying

    fun shouldShowControls(
        isRadio: Boolean,
        isNativeRadioWithoutArtwork: Boolean,
        usesSkip: Boolean
    ): Boolean = !isRadio || usesSkip || isNativeRadioWithoutArtwork

    fun canSeek(
        isRadio: Boolean,
        supportsSeek: Boolean,
        durationMs: Long,
        style: String
    ): Boolean = !isRadio &&
        supportsSeek &&
        durationMs > 0L &&
        (style == STYLE_LINE || style == STYLE_BLOCK || style == STYLE_RING)

    private const val STYLE_LINE = "line"
    private const val STYLE_BLOCK = "block"
    private const val STYLE_RING = "ring"
}
