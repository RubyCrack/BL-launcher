package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeAlbumArtLayoutContractTest {
    @Test
    fun primaryAlbumArtViewsDoNotDeclareTheMusicNotePlaceholder() {
        listOf(
            "src/main/res/layout/activity_home.xml",
            "src/main/res/layout/activity_home_card.xml"
        ).forEach { path ->
            assertFalse(
                "$path imgAlbum declares the music-note placeholder",
                openingTag(File(path).readText(), "imgAlbum")
                    .contains("android:src=\"@drawable/ic_music_note\"")
            )
        }
    }

    @Test
    fun albumArtCollectorDoesNotWriteThroughCruisePanel() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()

        assertFalse(
            "Home artwork collector delegates to a second writer",
            homeActivity.contains("cruisePanel?.onAlbumArt(bitmap)")
        )
    }

    @Test
    fun homeConsumesTheImmutableArtworkPublicationInsteadOfTheBitmapFlow() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()

        assertTrue(homeActivity.contains("musicManager.artworkPublicationFlow.collectLatest"))
        assertFalse(homeActivity.contains("musicManager.caratulaFlow.collectLatest"))
    }

    @Test
    fun albumArtControllerOwnsRadioIconRendering() {
        val homeActivity = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
        ).readText()
        val controller = controllerSource()
        val coordinator = coordinatorSource()

        assertFalse(homeActivity.contains("mostrarIconoRadioEnCaratula"))
        assertFalse(controller.contains("onShowRadioIcon"))
        assertTrue(controller.contains("private fun renderRadioIcon("))
        assertFalse(controller.contains("AppIconCache.load(appContext"))
        assertTrue(coordinator.contains("AppIconCache.load(appContext"))
    }

    @Test
    fun albumArtControllerDelegatesAsyncOwnership() {
        val controller = controllerSource()
        val coordinator = coordinatorSource()

        assertTrue(controller.contains("HomeAlbumArtAsyncCoordinator.create("))
        assertTrue(controller.contains("asyncCoordinator.onTrimMemory()"))
        assertTrue(controller.contains("asyncCoordinator.onDestroy()"))
        assertFalse(controller.contains("albumSnapshotReadJob"))
        assertFalse(controller.contains("radioIconJob"))
        assertTrue(coordinator.contains("AppIconCache.load(appContext"))
    }

    @Test
    fun albumArtControllerDelegatesVisualEffectsOwnership() {
        val controller = controllerSource()

        assertTrue(controller.contains("HomeAlbumArtVisualEffectsController("))
        listOf(
            "blurJob",
            "paletteJob",
            "cachePaletteKey",
            "cachePaletteResult",
            "paletteSolicitadaKey"
        ).forEach { removed -> assertFalse(controller.contains(removed)) }
        assertTrue(controller.contains("visualEffectsController.requestAura("))
        assertTrue(controller.contains("visualEffectsController.requestPalette("))
        assertTrue(controller.contains("private fun aplicarPaletteResult("))
    }

    @Test
    fun albumArtControllerPreservesAuraDelegationGatesAndCallbacks() {
        val aura = kotlinBlock(controllerSource(), "private fun aplicarEfectoAura(")

        assertKotlinContains(
            aura,
            """
                if (
                    presentationLifecycle.allowsDecorativeWork &&
                    decorativeEffectsAllowed() &&
                    prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC &&
                    prefsCache.motion.glow
                ) {
                    visualEffectsController.requestAura(
                        identity = artworkIdentity(bitmap),
                        produce = { BlurUtils.createGlassmorphismAura(appContext, bitmap) },
                        canDeliver = { presentationLifecycle.allowsDecorativeWork },
                        onReady = { blurred ->
                            views.albumGlowView?.setImageBitmap(blurred)
                            BlurUtils.markGlassmorphismAuraPresented(blurred)
                        }
                    )
                } else {
                    visualEffectsController.cancelAura()
                    views.albumGlowView?.setImageDrawable(null)
                }
            """.trimIndent()
        )
    }

    @Test
    fun albumArtControllerPreservesPaletteDelegationGatesAndCallbacks() {
        val controller = controllerSource()
        val processArtwork = kotlinBlock(controller, "private fun processArtwork(")
        val dynamicBackground = kotlinBlock(controller, "private fun aplicarFondoDinamico(")

        assertKotlinContains(
            processArtwork,
            """
                if (state.esCaratulaParaPalette && prefsCache.animatedBgMode == Prefs.BG_MODE_MUSIC) {
                    aplicarFondoDinamico(bitmap)
                } else {
                    visualEffectsController.cancelPalette()
            """.trimIndent()
        )
        assertKotlinContains(
            dynamicBackground,
            """
                if (!presentationLifecycle.allowsDecorativeWork) return
                visualEffectsController.requestPalette(
                    identity = artworkIdentity(bitmap),
                    produce = { HomePaletteExtractor.extract(bitmap) },
                    canDeliver = {
                        !isActivityDestroyed() &&
                            latestPublication.state.esCaratulaParaPalette &&
                            presentationLifecycle.allowsDecorativeWork
                    },
                    onReady = ::aplicarPaletteResult
                )
            """.trimIndent()
        )
        assertKotlinContains(
            controller,
            """
                private fun artworkIdentity(bitmap: Bitmap) = ArtworkIdentity(
                    bitmapIdentity = System.identityHashCode(bitmap),
                    generationId = bitmap.generationId
                )
            """.trimIndent()
        )
    }

    @Test
    fun trimMemoryDoesNotRecycleVisibleViewBitmaps() {
        val trimMemory = controllerSource()
            .substringAfter("fun onTrimMemory()")
            .substringBefore("fun onLowMemory()")

        assertTrue(trimMemory.contains("asyncCoordinator.onTrimMemory()"))
        assertFalse(trimMemory.contains(".recycle()"))
    }

    @Test
    fun blankRadioPackageCancelsPendingLoadBeforeRenderingFallback() {
        val blankPackageBranch = controllerSource()
            .substringAfter("if (packageName.isBlank())")
            .substringBefore("asyncCoordinator.requestRadioIcon(")

        assertTrue(blankPackageBranch.contains("asyncCoordinator.cancelRadioIcon()"))
        assertTrue(
            blankPackageBranch.indexOf("asyncCoordinator.cancelRadioIcon()") <
                blankPackageBranch.indexOf("renderRadioIcon(null, key)")
        )
    }

    private fun controllerSource(): String = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtController.kt"
    ).readText()

    private fun coordinatorSource(): String = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumArtAsyncCoordinator.kt"
    ).readText()

    private fun assertKotlinContains(source: String, expected: String) {
        assertTrue(
            "Missing Kotlin contract: $expected",
            source.withoutWhitespace().contains(expected.withoutWhitespace())
        )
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

    private fun String.withoutWhitespace(): String = filterNot(Char::isWhitespace)

    private fun openingTag(layout: String, id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }
}
