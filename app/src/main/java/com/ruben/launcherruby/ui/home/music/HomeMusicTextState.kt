package com.ruben.launcherruby.ui.home.music

internal enum class MusicTextUpdateMode {
    UNCHANGED,
    IMMEDIATE,
    ANIMATED
}

internal data class MusicTextFieldUpdate(
    val mode: MusicTextUpdateMode,
    val text: String,
    val generation: Long
)

internal data class HomeMusicTextTransition(
    val title: MusicTextFieldUpdate,
    val subtitle: MusicTextFieldUpdate
)

internal class HomeMusicTextState {
    var currentTitle: String? = null
        private set
    var currentSubtitle: String? = null
        private set

    private var titleGeneration = 0L
    private var subtitleGeneration = 0L

    fun update(
        title: String,
        subtitle: String,
        motionAllowed: Boolean,
        isPlaying: Boolean
    ): HomeMusicTextTransition {
        val titleUpdate = nextUpdate(
            previousText = currentTitle,
            nextText = title,
            generation = titleGeneration,
            motionAllowed = motionAllowed,
            isPlaying = isPlaying
        )
        val subtitleUpdate = nextUpdate(
            previousText = currentSubtitle,
            nextText = subtitle,
            generation = subtitleGeneration,
            motionAllowed = motionAllowed,
            isPlaying = isPlaying
        )

        titleGeneration = titleUpdate.generation
        subtitleGeneration = subtitleUpdate.generation
        currentTitle = title
        currentSubtitle = subtitle
        return HomeMusicTextTransition(titleUpdate, subtitleUpdate)
    }

    fun invalidateAnimations() {
        titleGeneration += 1L
        subtitleGeneration += 1L
    }

    fun isTitleGenerationCurrent(generation: Long): Boolean =
        generation == titleGeneration

    fun isSubtitleGenerationCurrent(generation: Long): Boolean =
        generation == subtitleGeneration

    private fun nextUpdate(
        previousText: String?,
        nextText: String,
        generation: Long,
        motionAllowed: Boolean,
        isPlaying: Boolean
    ): MusicTextFieldUpdate {
        if (previousText == nextText) {
            return MusicTextFieldUpdate(
                mode = MusicTextUpdateMode.UNCHANGED,
                text = nextText,
                generation = generation
            )
        }

        val nextGeneration = generation + 1L
        val mode = if (
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = previousText,
                nextText = nextText,
                motionAllowed = motionAllowed,
                isPlaying = isPlaying
            )
        ) {
            MusicTextUpdateMode.ANIMATED
        } else {
            MusicTextUpdateMode.IMMEDIATE
        }
        return MusicTextFieldUpdate(
            mode = mode,
            text = nextText,
            generation = nextGeneration
        )
    }
}
