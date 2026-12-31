package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.*
import org.junit.Test

class DiagnosticGraphicsContextTest {
    @Test fun lateOldActivityCannotReplaceDashboardOrForeground() {
        val registry = DiagnosticHomeContextRegistry()
        val classic = registry.register("classic")
        registry.setVinylSpinning(classic, true)
        assertTrue(graphicsSnapshot(emptyMap(), registry.current, "NORMAL", "33", false).runtime.contains("vinylSpinning=true"))
        registry.apply(classic, mapOf("dashboard" to "classic", "quality" to "standard"))
        val card = registry.register("card")
        registry.setVinylSpinning(classic, true)
        assertFalse(registry.current.vinylSpinning)
        registry.setForeground(card, true)
        registry.apply(card, mapOf("dashboard" to "card", "quality" to "enhanced"))
        registry.setForeground(classic, false)
        registry.apply(classic, mapOf("dashboard" to "classic"))
        assertEquals("card", registry.current.dashboard)
        assertTrue(registry.current.foreground)
        assertEquals("enhanced", registry.current.applied["quality"])
    }

    @Test fun capturedContextKeepsHistoricalValuesAndDistinguishesPendingDashboard() {
        val registry = DiagnosticHomeContextRegistry()
        val token = registry.register("classic")
        registry.apply(token, mapOf("dashboard" to "classic", "quality" to "standard"))
        val configured = mutableMapOf("dashboard" to "card", "quality" to "enhanced", "vinyl" to "true")
        val snapshot = graphicsSnapshot(configured, registry.current, "NORMAL", "33", false)
        configured["quality"] = "standard"
        registry.apply(token, configured)
        assertTrue(snapshot.configured.contains("quality=enhanced"))
        assertTrue(snapshot.applied.contains("dashboard=classic"))
        assertTrue(snapshot.runtime.contains("configurationPending=true"))
        assertTrue(snapshot.configured.contains("vinyl=true"))
    }

    @Test fun motionPublishesOnlyChangesForTheCurrentActivity() {
        val registry = DiagnosticHomeContextRegistry()
        val classic = registry.register("classic")
        val initial = registry.current
        val canvas = initial.copy(canvas = true)
        val playing = canvas.copy(playing = true)
        val startup = playing.copy(startup = true)
        val restricted = startup.copy(speedSuppressed = true)

        for (expected in listOf(initial, canvas, playing, startup, restricted)) {
            registry.motion(classic, expected.canvas, expected.playing, expected.startup, expected.speedSuppressed)
            val published = registry.current
            assertEquals(expected, published)
            registry.motion(classic, expected.canvas, expected.playing, expected.startup, expected.speedSuppressed)
            assertSame(published, registry.current)
        }

        registry.register("card")
        val replacement = registry.current
        registry.motion(classic, canvas = true, playing = true, startup = true, speedSuppressed = true)
        assertSame(replacement, registry.current)
    }

    @Test fun backgroundAndReverseAreExplicitAndTokensStaySingleLine() {
        val registry = DiagnosticHomeContextRegistry()
        val token = registry.register("card")
        registry.motion(token, canvas = true, playing = true, startup = true, speedSuppressed = false)
        val snapshot = graphicsSnapshot(mapOf("theme" to "unsafe\nvalue=1"), registry.current, "HOT", "off", true)
        assertFalse(snapshot.configured.contains('\n'))
        assertTrue(snapshot.runtime.contains("homeResumed=false"))
        assertTrue(snapshot.runtime.contains("canvasVisible=false"))
        assertTrue(snapshot.runtime.contains("reverseActive=true"))
        assertTrue(snapshot.runtime.contains("thermalLevel=HOT"))
        assertTrue(snapshot.runtime.contains("decorativeIntervalMs=off"))
    }
}
