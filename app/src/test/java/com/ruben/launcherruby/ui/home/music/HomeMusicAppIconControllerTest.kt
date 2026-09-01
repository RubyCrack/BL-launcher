package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicAppIconControllerTest {

    @Test
    fun blankPackageCancelsPendingLoadAndRestoresDefaultIcon() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")
        controller.render("")

        assertEquals(2, port.cancelCount)
        assertEquals(1, port.defaultIconCount)
        assertEquals(1, port.defaultThemeCount)
    }

    @Test
    fun cachedPackageRendersImmediatelyWithoutStartingLoad() {
        val port = FakePort(cachedPackages = mutableSetOf("com.example.music"))
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")

        assertEquals(listOf("com.example.music"), port.renderAttempts)
        assertTrue(port.loadRequests.isEmpty())
    }

    @Test
    fun staleLoadCannotReplaceNewerPackage() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.first")
        controller.render("com.example.second")
        port.cachedPackages += "com.example.first"
        port.complete("com.example.first", loaded = true)

        assertEquals(
            listOf("com.example.first", "com.example.second"),
            port.renderAttempts
        )
        assertFalse(port.renderAttempts.drop(2).contains("com.example.first"))
    }

    @Test
    fun failedLoadAllowsSamePackageToRetry() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.missing")
        port.complete("com.example.missing", loaded = false)
        controller.render("com.example.missing")

        assertEquals(2, port.loadRequests.count { it == "com.example.missing" })
        assertEquals(1, port.defaultIconCount)
        assertEquals(1, port.defaultThemeCount)
    }

    @Test
    fun destroyCancelsPendingLoadAndRejectsItsCallback() {
        val port = FakePort()
        val controller = HomeMusicAppIconController(port, port::recordDefaultTheme)

        controller.render("com.example.music")
        controller.onDestroy()
        port.cachedPackages += "com.example.music"
        port.complete("com.example.music", loaded = true)

        assertEquals(2, port.cancelCount)
        assertEquals(listOf("com.example.music"), port.renderAttempts)
    }

    private class FakePort(
        val cachedPackages: MutableSet<String> = mutableSetOf()
    ) : HomeMusicAppIconPort {
        val renderAttempts = mutableListOf<String>()
        val loadRequests = mutableListOf<String>()
        private val callbacks = mutableMapOf<String, (Boolean) -> Unit>()
        var cancelCount = 0
        var defaultIconCount = 0
        var defaultThemeCount = 0

        override fun renderCached(packageName: String): Boolean {
            renderAttempts += packageName
            return packageName in cachedPackages
        }

        override fun load(packageName: String, onLoaded: (Boolean) -> Unit) {
            loadRequests += packageName
            callbacks[packageName] = onLoaded
        }

        override fun cancelPending() {
            cancelCount++
        }

        override fun renderDefault() {
            defaultIconCount++
        }

        fun recordDefaultTheme() {
            defaultThemeCount++
        }

        fun complete(packageName: String, loaded: Boolean) {
            callbacks.getValue(packageName)(loaded)
        }
    }
}
