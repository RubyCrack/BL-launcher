package com.ruben.launcherruby.ui.home.music

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropIntegrationContractTest {
    private val albumController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
    ).readText()
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()
    private val blurResourceOwner = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt"
    ).readText()

    @Test
    fun albumControllerOwnsBackdropWithTaskInterfaces() {
        assertTrue(albumController.contains("private val backdropController = HomeMusicBackdropController("))
        assertTrue(albumController.contains("lifecycleScope = lifecycleScope"))
        assertTrue(albumController.contains("views = views"))
        assertTrue(albumController.contains("animatedBackgroundMode = { prefsCache.animatedBgMode }"))
        assertTrue(albumController.contains("backgroundStyle = { prefsCache.musicBackgroundStyle }"))
        assertTrue(albumController.contains("isActivityDestroyed = isActivityDestroyed"))
        assertTrue(albumController.contains("transitionAllowed = backdropTransitionAllowed"))
    }

    @Test
    fun onlyAcceptedRealArtworkStartsBackdropProcessing() {
        val replay = kotlinBlock(albumController, "if (transition.isReplay)")
        val realArtwork = kotlinBlock(albumController, "if (isRealArtwork)")
        val snapshotLoad = kotlinBlock(albumController, "private fun loadSnapshot(")

        assertFalse(replay.contains("backdropController.onArtwork"))
        assertTrue(realArtwork.contains("backdropController.onArtwork(bitmap)"))
        assertFalse(snapshotLoad.contains("backdropController.onArtwork"))
        assertTrue(albumController.countMatches("backdropController.onArtwork(bitmap)") == 1)
    }

    @Test
    fun pendingReplacementWithoutArtworkKeepsCurrentBackdropUntilExplicitFallback() {
        val publication = kotlinBlock(albumController, "fun onMusicPublication(")
        val resume = kotlinBlock(albumController, "fun onResume()")
        val reapply = kotlinBlock(albumController, "fun reaplicarFondoMusicalActual()")

        assertTrue(publication.contains("publication.artwork != null || usesRadioIcon"))
        assertTrue(publication.indexOf("publication.artwork?.let") < publication.indexOf("programarFallbackCaratula"))
        assertTrue(resume.contains("refreshBackdropPresentation()"))
        assertFalse(reapply.contains("onStyleOrProfileChanged"))
    }

    @Test
    fun radioPlaceholderAndVisibleClearUseBackdropFallback() {
        assertTrue(kotlinBlock(albumController, "private fun renderRadioIcon(")
            .contains("backdropController.onFallback()"))
        assertTrue(kotlinBlock(albumController, "private fun aplicarPlaceholderMusica()")
            .contains("backdropController.onFallback()"))
        val clear = kotlinBlock(albumController, "private fun clearVisibleArtwork(")
        assertTrue(clear.contains("if (clearBackdrop)"))
        assertTrue(clear.contains("backdropController.onFallback()"))
        assertTrue(clear.contains("backdropController.reapplyPresentation()"))
    }

    @Test
    fun profileAndLifecycleCallbacksDelegateToBackdrop() {
        assertTrue(kotlinBlock(albumController, "fun onActiveProfileChanged()")
            .contains("refreshBackdropPresentation()"))
        assertTrue(kotlinBlock(albumController, "fun onResume()")
            .contains("backdropController.onResume()"))
        assertTrue(kotlinBlock(albumController, "fun onPause()")
            .contains("backdropController.onPause()"))
        assertTrue(kotlinBlock(albumController, "fun onDestroy()")
            .contains("backdropController.onDestroy()"))
        assertTrue(kotlinBlock(albumController, "fun onTrimMemory()")
            .contains("blurResourceOwner.onUiHidden()"))
        assertTrue(kotlinBlock(albumController, "fun onLowMemory()")
            .contains("blurResourceOwner.onLowMemory()"))
    }

    @Test
    fun centralMotionReevaluationCollapsesBackdropCrossfadesWhenAnyGateCloses() {
        val motion = kotlinBlock(homeActivity, "private fun aplicarPreferenciaMovimiento()")
        val thermalBudget = kotlinBlock(homeActivity, "private val thermalBudgetController by lazy")
        val calmDecorations = kotlinBlock(thermalBudget, "calmarDecoraciones =")
        val reverse = kotlinBlock(homeActivity, "private fun aplicarEstadoMarchaAtras(")

        assertTrue(albumController.contains("fun reevaluateBackdropTransition()"))
        assertTrue(albumController.contains("backdropController.onTransitionPolicyChanged()"))
        assertTrue(motion.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(calmDecorations.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(reverse.contains("albumArtController.reevaluateBackdropTransition()"))
        assertTrue(homeActivity.contains("HomeMusicBackdropTransitionPolicy.allowsCrossfade("))
    }

    @Test
    fun canvasRequiresNormalizedGradientStyle() {
        val canvas = kotlinExpression(albumController, "fun isMusicCanvasActivo(): Boolean =")

        assertTrue(canvas.contains("MusicBackgroundStylePolicy.areCanvasControlsEnabled("))
        assertTrue(canvas.contains("style = prefsCache.musicBackgroundStyle"))
        assertTrue(canvas.contains("canvasEnabled = prefsCache.musicCanvasBackground"))
    }

    @Test
    fun paletteAndThemeWritesReapplyBackdropPresentationLast() {
        val palette = kotlinBlock(albumController, "private fun aplicarPaletteResult(")
        val resumePresentation = kotlinBlock(albumController, "fun reaplicarFondoMusicalActual()")
        val themeCompletion = kotlinBlock(albumController, "fun clearDynamicPalette()")

        assertInOrder(
            palette,
            "views.animatedBackground?.visibility",
            "views.animatedBackground?.setColores",
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            resumePresentation,
            "val currentArtwork = currentRealArtwork()",
            "backdropController.reapplyPresentation()"
        )
        assertInOrder(
            themeCompletion,
            "dynamicMusicPaletteApplied = false",
            "backdropController.reapplyPresentation()"
        )
    }

    @Test
    fun pendingProfileRefreshRunsOnlyFromResumeAfterPreferencesAndTheme() {
        val warmResume = kotlinBlock(homeActivity, "private fun applyWarmResumeState()")
        val onResume = kotlinBlock(homeActivity, "override fun onResume()")
        val route = kotlinBlock(homeActivity, "private fun routeSystemEntry(")

        assertInOrder(
            warmResume,
            "restoreStartupEssentialsState()",
            "aplicarTemaSeleccionado()"
        )
        assertInOrder(
            onResume,
            "val resumeMode = HomeStartupResumePolicy.resolve(",
            "when (resumeMode)",
            "consumePendingProfileRefresh(resumeMode)",
            "albumArtController.onResume()",
            "albumArtController.reaplicarFondoMusicalActual()"
        )
        assertTrue(route.contains("pendingProfileRefresh.markPending()"))
        assertFalse(route.contains("refreshFunctionalHomeState()"))
        assertFalse(route.contains("aplicarTemaSeleccionado()"))
        assertFalse(route.contains("albumArtController.onActiveProfileChanged()"))
    }

    @Test
    fun pausedPublicationsCannotStartDecorativeJobs() {
        val process = kotlinBlock(albumController, "private fun processArtwork(")
        val pause = kotlinBlock(albumController, "fun onPause()")
        val resume = kotlinBlock(albumController, "fun onResume()")
        val fallback = kotlinBlock(albumController, "private fun programarFallbackCaratula(")

        assertTrue(process.contains("presentationLifecycle.allowsDecorativeWork"))
        assertInOrder(
            pause,
            "presentationLifecycle.pause()",
            "fallbackLifecycle.pause()",
            "visualEffectsController.onPause()",
            "backdropController.onPause()"
        )
        assertInOrder(
            resume,
            "visualEffectsController.onResume()",
            "onMusicPublication(musicManager.artworkPublicationFlow.value)"
        )
        assertTrue(resume.contains("fallbackLifecycle.resume()"))
        assertTrue(resume.contains("fallbackLifecycle.shouldRearmOnResume("))
        assertTrue(resume.contains("programarFallbackCaratula(restartDeadline = false)"))
        assertTrue(fallback.contains("fallbackLifecycle.nextDelay("))
        assertTrue(fallback.contains("fallbackLifecycle.canDeliver"))
    }

    @Test
    fun blurReleaseIsWiredOnceAndCoordinatedOnlyByResourceOwner() {
        val trim = kotlinBlock(albumController, "fun onTrimMemory()")
        val lowMemory = kotlinBlock(albumController, "fun onLowMemory()")
        val productionSources = productionKotlinSources()
        val blurReleaseReferences = blurReleaseOwnershipSites(productionSources)
            .map(BlurReleaseSite::path)
        val releaseInvocations = releaseCallbackInvocationPaths(productionSources)

        assertTrue(albumController.contains("private val blurResourceOwner = HomeMusicBlurResourceOwner("))
        assertTrue(trim.contains("blurResourceOwner.onUiHidden()"))
        assertTrue(lowMemory.contains("blurResourceOwner.onLowMemory()"))
        assertTrue(albumController.contains(
            "onVisualEffectsUiHidden = visualEffectsController::onMemoryPressure"
        ))
        assertTrue(albumController.contains(
            "onVisualEffectsLowMemory = visualEffectsController::onMemoryPressure"
        ))
        assertTrue(albumController.contains(
            "onVisualEffectsDestroy = visualEffectsController::onDestroy"
        ))
        assertEquals(
            "Unauthorized production BlurUtils.releaseAsync reference",
            listOf(HOME_ALBUM_ART_CONTROLLER_PATH),
            blurReleaseReferences
        )
        assertEquals(
            "Blur release must only be coordinated by HomeMusicBlurResourceOwner",
            List(3) { HOME_MUSIC_BLUR_RESOURCE_OWNER_PATH },
            releaseInvocations
        )
        assertTrue(albumController.contains("requestBlurRelease = BlurUtils::releaseAsync"))
        assertFalse(albumController.contains("cancelAuraWork ="))
        assertFalse(albumController.contains("cancelPaletteWork ="))
        assertFalse(blurResourceOwner.contains("\n    constructor("))
        assertFalse(blurResourceOwner.contains("cancelAuraWork"))
        assertFalse(blurResourceOwner.contains("cancelPaletteWork"))
        assertFalse(albumController.contains("HomeMusicBackdropResourceRelease"))
        assertFalse(homeActivity.contains("BlurUtils.release"))
    }

    @Test
    fun productionSourceDiscoveryCatchesBuildTypeAndFlavorMutationsOnly() {
        val sourceRoot = Files.createTempDirectory("blur-release-source-sets").toFile()
        val productionSourceSets = listOf("main", "debug", "release", "demo")
        val nonProductionSourceSets = listOf(
            "test",
            "androidTest",
            "androidTestRelease",
            "testFixtures",
            "testFixturesDemo",
            "testDebug",
            "benchmark",
            "benchmarkRelease",
            "baselineProfile",
            "baselineProfileRelease"
        )

        try {
            (productionSourceSets + nonProductionSourceSets).forEach { sourceSet ->
                val source = sourceRoot.resolve("$sourceSet/java/sample/Mutation.kt")
                requireNotNull(source.parentFile).mkdirs()
                source.writeText("object Mutation { fun release() = BlurUtils.releaseAsync() }")
            }

            val productionSources = productionKotlinSources(sourceRoot)
            val expectedPaths = productionSourceSets
                .map { "$it/java/sample/Mutation.kt" }
                .sorted()

            assertEquals(expectedPaths, productionSources.map(ProductionSource::path))
            assertEquals(
                expectedPaths,
                blurReleaseOwnershipSites(productionSources).map(BlurReleaseSite::path)
            )
        } finally {
            sourceRoot.deleteRecursively()
        }
    }

    @Test
    fun blurReleaseScannerCatchesQualifiedImportedAndAliasedBypasses() {
        val bypasses = linkedMapOf(
            "qualified call" to "fun release() = BlurUtils.releaseAsync()",
            "method reference" to "val release = BlurUtils::releaseAsync",
            "imported unqualified call" to """
                import com.ruben.launcherruby.ui.views.BlurUtils.releaseAsync
                fun release() = releaseAsync()
            """.trimIndent(),
            "aliased member call" to """
                import com.ruben.launcherruby.ui.views.BlurUtils.releaseAsync as releaseBlur
                fun release() = releaseBlur()
            """.trimIndent(),
            "aliased member reference" to """
                import com.ruben.launcherruby.ui.views.BlurUtils.releaseAsync as releaseBlur
                val release = ::releaseBlur
            """.trimIndent(),
            "wildcard imported call" to """
                import com.ruben.launcherruby.ui.views.BlurUtils.*
                fun release() = releaseAsync()
            """.trimIndent(),
            "aliased owner call" to """
                import com.ruben.launcherruby.ui.views.BlurUtils as BlurOwner
                fun release() = BlurOwner.releaseAsync()
            """.trimIndent()
        )

        bypasses.forEach { (label, contents) ->
            val sites = blurReleaseOwnershipSites(
                listOf(ProductionSource("debug/java/sample/Mutation.kt", contents))
            )

            assertEquals("Bypass not detected: $label", 1, sites.size)
        }
    }

    @Test
    fun blurReleaseScannerIgnoresCommentsAndStringLiterals() {
        val tripleQuote = "\"\"\""
        val contents = """
            import com.ruben.launcherruby.ui.views.BlurUtils.releaseAsync as releaseBlur

            // BlurUtils.releaseAsync()
            /* BlurUtils::releaseAsync
               /* releaseBlur() */
            */
            val regular = "BlurUtils.releaseAsync() and releaseBlur()"
            val escaped = "quoted \"BlurUtils::releaseAsync\""
            val raw = ${tripleQuote}releaseBlur()${tripleQuote}
            val character = '/'
        """.trimIndent()

        val sites = blurReleaseOwnershipSites(
            listOf(ProductionSource("release/java/sample/Harmless.kt", contents))
        )

        assertTrue(sites.isEmpty())
    }

    @Test
    fun activityKeepsBackdropStateInsideAlbumControllerAndPerformanceNullable() {
        val initViews = kotlinBlock(homeActivity, "private fun initViews()")

        assertFalse(Regex("private var .*Backdrop.*Bitmap").containsMatchIn(homeActivity))
        assertFalse(Regex("private var .*backdrop.*Job", RegexOption.IGNORE_CASE).containsMatchIn(homeActivity))
        assertTrue(kotlinBlock(initViews, "is Binding.Performance ->")
            .contains("views.musicAlbumBackdrop = null"))
    }

    private fun assertInOrder(source: String, vararg markers: String) {
        var previous = -1
        markers.forEach { marker ->
            val index = source.indexOf(marker)
            assertTrue("Missing or out-of-order marker: $marker", index > previous)
            previous = index
        }
    }

    private fun kotlinExpression(source: String, marker: String): String {
        val start = source.indexOf(marker)
        require(start >= 0) { "Missing Kotlin expression $marker" }
        val end = source.indexOf("\n\n", start).takeIf { it >= 0 } ?: source.length
        return source.substring(start, end)
    }

    private fun kotlinBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        require(markerIndex >= 0) { "Missing Kotlin block $marker" }
        val openingBrace = source.indexOf('{', markerIndex)
        require(openingBrace >= 0) { "Missing opening brace for $marker" }
        var depth = 0
        var index = openingBrace
        while (index < source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openingBrace + 1, index)
                }
            }
            index++
        }
        error("Unclosed Kotlin block $marker")
    }

    private fun String.countMatches(value: String): Int =
        windowed(value.length).count { it == value }

    private fun productionKotlinSources(sourceRoot: File = File("src")): List<ProductionSource> =
        sourceRoot.listFiles().orEmpty()
            .asSequence()
            .filter(File::isDirectory)
            .filter { classifySourceSet(it.name) == SourceSetClassification.PRODUCTION }
            .map { sourceSet -> sourceSet.resolve("java") }
            .filter(File::isDirectory)
            .flatMap { javaRoot ->
                javaRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }
            }
            .map { file ->
                ProductionSource(
                    path = file.relativeTo(sourceRoot).invariantSeparatorsPath,
                    contents = file.readText()
                )
            }
            .sortedBy(ProductionSource::path)
            .toList()

    private fun classifySourceSet(name: String): SourceSetClassification =
        if (NON_PRODUCTION_SOURCE_SET_PREFIXES.any { prefix ->
                name == prefix ||
                    name.startsWith(prefix) && name.getOrNull(prefix.length)?.isUpperCase() == true
            }
        ) {
            SourceSetClassification.NON_PRODUCTION
        } else {
            SourceSetClassification.PRODUCTION
        }

    private fun blurReleaseOwnershipSites(
        sources: List<ProductionSource>
    ): List<BlurReleaseSite> = sources.flatMap { source ->
        val sanitized = sanitizeKotlin(source.contents)
        val imports = KOTLIN_IMPORT.findAll(sanitized).toList()
        val importedFunctions = mutableSetOf<String>()
        val ownerNames = mutableSetOf("BlurUtils")

        imports.forEach { import ->
            val target = import.groupValues[1]
            val alias = import.groupValues[2].ifBlank { null }
            when {
                target.endsWith(".BlurUtils.releaseAsync") ->
                    importedFunctions += alias ?: "releaseAsync"
                target.endsWith(".BlurUtils.*") ->
                    importedFunctions += "releaseAsync"
                target.endsWith(".BlurUtils") -> ownerNames += alias ?: "BlurUtils"
            }
        }

        val codeBody = sanitized.maskRanges(imports.map(MatchResult::range))
        val offsets = mutableSetOf<Int>()
        ownerNames.forEach { owner ->
            Regex("""\b${Regex.escape(owner)}\s*(?:\.|::)\s*releaseAsync\b""")
                .findAll(codeBody)
                .mapTo(offsets) { it.range.first }
        }
        importedFunctions.forEach { function ->
            val escaped = Regex.escape(function)
            Regex("""(?<![\w.])$escaped\s*\(""")
                .findAll(codeBody)
                .mapTo(offsets) { it.range.first }
            Regex("""::\s*$escaped\b""")
                .findAll(codeBody)
                .mapTo(offsets) { it.range.first }
        }

        offsets.sorted().map { offset -> BlurReleaseSite(source.path, offset) }
    }

    private fun releaseCallbackInvocationPaths(sources: List<ProductionSource>): List<String> =
        sources.flatMap { source ->
            RELEASE_CALLBACK_INVOCATION.findAll(sanitizeKotlin(source.contents))
                .map { source.path }
                .toList()
        }

    private fun sanitizeKotlin(source: String): String {
        val sanitized = source.toCharArray()
        var index = 0

        fun mask(position: Int) {
            if (sanitized[position] != '\n' && sanitized[position] != '\r') {
                sanitized[position] = ' '
            }
        }

        fun maskPair(position: Int) {
            mask(position)
            mask(position + 1)
        }

        while (index < source.length) {
            when {
                source.startsWith("//", index) -> {
                    while (index < source.length && source[index] != '\n') {
                        mask(index++)
                    }
                }
                source.startsWith("/*", index) -> {
                    var depth = 1
                    maskPair(index)
                    index += 2
                    while (index < source.length && depth > 0) {
                        when {
                            source.startsWith("/*", index) -> {
                                depth++
                                maskPair(index)
                                index += 2
                            }
                            source.startsWith("*/", index) -> {
                                depth--
                                maskPair(index)
                                index += 2
                            }
                            else -> mask(index++)
                        }
                    }
                }
                source.startsWith("\"\"\"", index) -> {
                    repeat(3) { mask(index++) }
                    while (index < source.length && !source.startsWith("\"\"\"", index)) {
                        mask(index++)
                    }
                    if (index < source.length) repeat(3) { mask(index++) }
                }
                source[index] == '"' || source[index] == '\'' -> {
                    val delimiter = source[index]
                    mask(index++)
                    var escaped = false
                    while (index < source.length) {
                        val character = source[index]
                        mask(index++)
                        when {
                            escaped -> escaped = false
                            character == '\\' -> escaped = true
                            character == delimiter -> break
                        }
                    }
                }
                else -> index++
            }
        }
        return String(sanitized)
    }

    private fun String.maskRanges(ranges: List<IntRange>): String {
        val masked = toCharArray()
        ranges.forEach { range ->
            range.forEach { index ->
                if (masked[index] != '\n' && masked[index] != '\r') masked[index] = ' '
            }
        }
        return String(masked)
    }

    private data class ProductionSource(
        val path: String,
        val contents: String
    )

    private data class BlurReleaseSite(
        val path: String,
        val offset: Int
    )

    private enum class SourceSetClassification { PRODUCTION, NON_PRODUCTION }

    private companion object {
        const val HOME_ALBUM_ART_CONTROLLER_PATH =
            "main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
        const val HOME_MUSIC_BLUR_RESOURCE_OWNER_PATH =
            "main/java/com/ruben/launcherruby/ui/home/music/HomeMusicBlurResourceOwner.kt"
        val NON_PRODUCTION_SOURCE_SET_PREFIXES = setOf(
            "test",
            "androidTest",
            "testFixtures",
            "benchmark",
            "baselineProfile"
        )
        val KOTLIN_IMPORT = Regex(
            """(?m)^[\t ]*import[\t ]+""" +
                """([A-Za-z_][A-Za-z0-9_.]*(?:\*)?)""" +
                """(?:[\t ]+as[\t ]+([A-Za-z_][A-Za-z0-9_]*))?[\t ;]*$"""
        )
        val RELEASE_CALLBACK_INVOCATION = Regex("""requestBlurRelease\s*\(\s*\)""")
    }
}
