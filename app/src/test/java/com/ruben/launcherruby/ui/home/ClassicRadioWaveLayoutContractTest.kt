package com.ruben.launcherruby.ui.home

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicRadioWaveLayoutContractTest {
    private val classicLayout = File("src/main/res/layout/activity_home.xml").readText()
    private val cardLayout = File("src/main/res/layout/activity_home_card.xml").readText()

    @Test
    fun classicRadioWaveHasARealReservedViewport() {
        val wave = classicLayout
            .substringAfter("android:id=\"@+id/radioWaveView\"")
            .substringBefore("/>")

        assertTrue(wave.contains("android:layout_width=\"0dp\""))
        assertTrue(wave.contains("android:layout_height=\"0dp\""))
        assertTrue(wave.contains("app:layout_constraintStart_toStartOf=\"parent\""))
        assertTrue(wave.contains("app:layout_constraintEnd_toEndOf=\"parent\""))
    }

    @Test
    fun cardRadioWaveUsesTheSpaceBetweenMetadataAndControls() {
        val wave = cardLayout
            .substringAfter("android:id=\"@+id/radioWaveView\"")
            .substringBefore("/>")

        assertTrue(wave.contains("android:layout_height=\"0dp\""))
    }
}
