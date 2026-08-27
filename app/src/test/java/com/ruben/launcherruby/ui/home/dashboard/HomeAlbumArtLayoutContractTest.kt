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

    private fun openingTag(layout: String, id: String): String {
        val marker = "android:id=\"@+id/$id\""
        val markerIndex = layout.indexOf(marker)
        require(markerIndex >= 0) { "Missing view $id" }
        val start = layout.lastIndexOf('<', markerIndex)
        val end = layout.indexOf('>', markerIndex)
        return layout.substring(start, end + 1)
    }
}
