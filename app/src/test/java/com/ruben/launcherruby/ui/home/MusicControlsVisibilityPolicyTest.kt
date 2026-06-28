package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicControlsVisibilityPolicyTest {

    @Test fun musicaNormal_muestraControles() {
        assertTrue(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = false,
                isNativeRadioWithoutArtwork = false,
                usesSkip = false,
                suppressedBySpeed = false
            )
        )
    }

    @Test fun radioNativaConSalto_muestraControles() {
        assertTrue(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = true,
                isNativeRadioWithoutArtwork = true,
                usesSkip = true,
                suppressedBySpeed = false
            )
        )
    }

    @Test fun hmiReducido_ocultaSiempreLosControles() {
        assertFalse(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = true,
                isNativeRadioWithoutArtwork = true,
                usesSkip = true,
                suppressedBySpeed = true
            )
        )
    }
}
