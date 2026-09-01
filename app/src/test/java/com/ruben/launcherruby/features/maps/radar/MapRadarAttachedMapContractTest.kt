package com.ruben.launcherruby.features.maps.radar

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRadarAttachedMapContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt"
    ).readText()

    @Test
    fun queryAndAnimationUseAttachedMap() {
        assertTrue(source.contains("fun queryIfNeeded(\n        location: Location,"))
        assertTrue(source.contains("fun animateNearby(location: Location)"))
        assertFalse(source.contains("fun queryIfNeeded(\n        map: GoogleMap?"))
        assertFalse(source.contains("fun animateNearby(map: GoogleMap"))
    }
}
