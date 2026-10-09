package com.ruben.launcherruby.features.music.packageinfo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPackageMetadataResolverTest {
    private val backend = FakeBackend()
    private val runner = ManualRunner()
    private var generation = 1L
    private val resolver = MusicPackageMetadataResolver(
        backend = backend,
        taskRunner = runner,
        isCurrentGeneration = { it == generation }
    )

    @Test
    fun `preload deduplicates concurrent package lookups`() {
        backend.labels["player"] = "Player"
        var updates = 0

        resolver.preload("player", generation) { updates++ }
        resolver.preload("player", generation) { updates++ }

        assertEquals(1, runner.backgroundCount)
        runner.runAll()
        assertEquals(1, backend.requests.count { it == "player" })
        assertEquals("Player", resolver.labelFor("player"))
        assertEquals(1, updates)
    }

    @Test
    fun `label cache evicts least recently used entry after twenty packages`() {
        repeat(21) { index ->
            val packageName = "player.$index"
            backend.labels[packageName] = "Player $index"
            resolver.preload(packageName, generation) {}
            runner.runAll()
        }

        assertEquals("player.0", resolver.labelFor("player.0"))
        assertEquals("Player 20", resolver.labelFor("player.20"))
    }

    @Test
    fun `only latest fallback request is delivered`() {
        backend.labels["first"] = "First"
        backend.labels["second"] = "Second"
        val delivered = mutableListOf<MusicPackagePresentation>()

        resolver.resolveFallback("first", generation, delivered::add)
        resolver.resolveFallback("second", generation, delivered::add)
        runner.runBackground(0)
        runner.runBackground(0)
        runner.runForeground(0)
        runner.runForeground(0)

        assertEquals(listOf(MusicPackagePresentation("second", "Second")), delivered)
    }

    @Test
    fun `clear invalidates fallback already waiting for foreground delivery`() {
        backend.labels["player"] = "Player"
        val delivered = mutableListOf<MusicPackagePresentation>()

        resolver.resolveFallback("player", generation, delivered::add)
        runner.runBackground(0)
        resolver.clear()
        runner.runForeground(0)

        assertTrue(delivered.isEmpty())
    }

    @Test
    fun `clear prevents old fallback from publishing after a new package is requested`() {
        backend.labels["player.a"] = "Player A"
        backend.labels["player.b"] = "Player B"
        val delivered = mutableListOf<MusicPackagePresentation>()

        resolver.resolveFallback("player.a", generation, delivered::add)
        runner.runBackground(0)
        resolver.clear()
        resolver.resolveFallback("player.b", generation, delivered::add)
        runner.runBackground(0)

        runner.runForeground(0)
        runner.runForeground(0)

        assertEquals(listOf(MusicPackagePresentation("player.b", "Player B")), delivered)
    }

    @Test
    fun `missing package resolves to empty presentation`() {
        val delivered = mutableListOf<MusicPackagePresentation>()

        resolver.resolveFallback("missing", generation, delivered::add)
        runner.runAll()

        assertEquals(listOf(MusicPackagePresentation()), delivered)
    }

    @Test
    fun `repeated fallbacks reuse loaded label`() {
        backend.labels["player"] = "Player"
        val delivered = mutableListOf<MusicPackagePresentation>()
        repeat(2) {
            resolver.resolveFallback("player", generation, delivered::add)
            runner.runAll()
        }
        assertEquals(listOf("player"), backend.requests)
        assertEquals(List(2) { MusicPackagePresentation("player", "Player") }, delivered)
    }

    @Test
    fun `fallback reuses preloaded label`() {
        backend.labels["player"] = "Player"
        resolver.preload("player", generation) {}
        runner.runAll()
        val delivered = mutableListOf<MusicPackagePresentation>()
        resolver.resolveFallback("player", generation, delivered::add)
        runner.runAll()
        assertEquals(listOf("player"), backend.requests)
        assertEquals(listOf(MusicPackagePresentation("player", "Player")), delivered)
    }

    @Test
    fun `clear forces fallback to reload changed label`() {
        backend.labels["player"] = "Old name"
        resolver.resolveFallback("player", generation) {}
        runner.runAll()
        backend.labels["player"] = "New name"
        resolver.clear()
        val delivered = mutableListOf<MusicPackagePresentation>()
        resolver.resolveFallback("player", generation, delivered::add)
        runner.runAll()
        assertEquals(listOf("player", "player"), backend.requests)
        assertEquals(listOf(MusicPackagePresentation("player", "New name")), delivered)
    }

    @Test
    fun `failed preload does not make missing package appear installed`() {
        resolver.preload("missing", generation) {}
        runner.runAll()
        val delivered = mutableListOf<MusicPackagePresentation>()
        resolver.resolveFallback("missing", generation, delivered::add)
        runner.runAll()
        assertEquals(listOf(MusicPackagePresentation()), delivered)
    }

    private class FakeBackend : MusicPackageBackend {
        val labels = mutableMapOf<String, String>()
        val requests = mutableListOf<String>()

        override fun loadLabel(packageName: String): String? {
            requests += packageName
            return labels[packageName]
        }
    }

    private class ManualRunner : MusicPackageTaskRunner {
        private val background = mutableListOf<() -> Unit>()
        private val foreground = mutableListOf<() -> Unit>()

        val backgroundCount: Int get() = background.size

        override fun background(task: () -> Unit) {
            background += task
        }

        override fun foreground(task: () -> Unit) {
            foreground += task
        }

        fun runBackground(index: Int) = background.removeAt(index).invoke()

        fun runForeground(index: Int) = foreground.removeAt(index).invoke()

        fun runAll() {
            while (background.isNotEmpty()) runBackground(0)
            while (foreground.isNotEmpty()) runForeground(0)
        }
    }
}
