package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicControlsVisibilityPolicyTest {

    @Test fun musicaNormal_muestraControles() {
        assertTrue(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = false,
                isNativeRadioWithoutArtwork = false,
                usesSkip = false
            )
        )
    }

    @Test fun radioNativaConSalto_muestraControles() {
        assertTrue(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = true,
                isNativeRadioWithoutArtwork = true,
                usesSkip = true
            )
        )
    }

    @Test fun radioSinSaltoNiCaratulaNativa_ocultaControles() {
        assertFalse(
            MusicControlsVisibilityPolicy.shouldShow(
                isRadio = true,
                isNativeRadioWithoutArtwork = false,
                usesSkip = false
            )
        )
    }
}
