package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicTextStateTest {

    @Test fun firstRender_updatesBothFieldsImmediately() {
        val state = HomeMusicTextState()

        val transition = state.update(
            title = "Midnight City",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = true
        )

        assertEquals(MusicTextUpdateMode.IMMEDIATE, transition.title.mode)
        assertEquals(MusicTextUpdateMode.IMMEDIATE, transition.subtitle.mode)
        assertEquals("Midnight City", transition.title.text)
        assertEquals("M83", transition.subtitle.text)
    }

    @Test fun titleChange_animatesOnlyTitle() {
        val state = initializedState()

        val transition = state.update(
            title = "Intro",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = true
        )

        assertEquals(MusicTextUpdateMode.ANIMATED, transition.title.mode)
        assertEquals(MusicTextUpdateMode.UNCHANGED, transition.subtitle.mode)
    }

    @Test fun subtitleChange_animatesOnlySubtitle() {
        val state = initializedState()

        val transition = state.update(
            title = "Midnight City",
            subtitle = "Hurry Up, We're Dreaming",
            motionAllowed = true,
            isPlaying = true
        )

        assertEquals(MusicTextUpdateMode.UNCHANGED, transition.title.mode)
        assertEquals(MusicTextUpdateMode.ANIMATED, transition.subtitle.mode)
    }

    @Test fun repeatedMetadata_changesNothing() {
        val state = initializedState()

        val transition = state.update(
            title = "Midnight City",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = true
        )

        assertEquals(MusicTextUpdateMode.UNCHANGED, transition.title.mode)
        assertEquals(MusicTextUpdateMode.UNCHANGED, transition.subtitle.mode)
    }

    @Test fun pausedOrMotionDisabled_changesImmediately() {
        val pausedState = initializedState()
        val paused = pausedState.update(
            title = "Intro",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = false
        )
        val staticState = initializedState()
        val static = staticState.update(
            title = "Intro",
            subtitle = "M83",
            motionAllowed = false,
            isPlaying = true
        )

        assertEquals(MusicTextUpdateMode.IMMEDIATE, paused.title.mode)
        assertEquals(MusicTextUpdateMode.IMMEDIATE, static.title.mode)
    }

    @Test fun rapidReplacement_invalidatesEarlierGeneration() {
        val state = initializedState()
        val first = state.update(
            title = "Intro",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = true
        )
        val second = state.update(
            title = "Wait",
            subtitle = "M83",
            motionAllowed = true,
            isPlaying = true
        )

        assertFalse(state.isTitleGenerationCurrent(first.title.generation))
        assertTrue(state.isTitleGenerationCurrent(second.title.generation))
        assertEquals("Wait", state.currentTitle)
    }

    @Test fun lifecycleInvalidation_makesBothCallbacksStale() {
        val state = initializedState()
        val transition = state.update(
            title = "Intro",
            subtitle = "Hurry Up, We're Dreaming",
            motionAllowed = true,
            isPlaying = true
        )

        state.invalidateAnimations()

        assertFalse(state.isTitleGenerationCurrent(transition.title.generation))
        assertFalse(state.isSubtitleGenerationCurrent(transition.subtitle.generation))
        assertEquals("Intro", state.currentTitle)
        assertEquals("Hurry Up, We're Dreaming", state.currentSubtitle)
    }

    private fun initializedState(): HomeMusicTextState =
        HomeMusicTextState().also { state ->
            state.update(
                title = "Midnight City",
                subtitle = "M83",
                motionAllowed = true,
                isPlaying = true
            )
        }
}
