package com.ruben.launcherruby.features.maps

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.internal.IGoogleMapDelegate
import com.google.android.gms.maps.internal.IUiSettingsDelegate
import com.google.android.gms.maps.internal.zzap
import com.google.android.gms.maps.internal.zzv
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.MapStyleOptions
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import java.lang.reflect.Proxy
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MapSurfaceRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun autoNightFollowsLauncherThemeAndDayRemainsLight() = Fixture().use { f ->
        f.main { f.surface.onMapReady(f.map.map) }
        f.drain()
        f.main { f.theme("Rose Dusk"); f.surface.notifyLauncherThemeChanged() }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark), f.style(R.raw.map_style_rose_dusk)), f.map.styles) }
        f.main { f.surface.setNightMode(false) }
        f.drain()
        f.main { f.theme("Emerald Night"); f.surface.notifyLauncherThemeChanged() }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark), f.style(R.raw.map_style_rose_dusk),
            f.style(R.raw.map_style_light)), f.map.styles) }
    }

    @Test fun notificationsAndPreferenceAliasesDoNotReapplyTheSameEffectiveStyle() = Fixture().use { f ->
        f.main { f.surface.setStylePreference("theme"); f.surface.onMapReady(f.map.map) }
        f.drain()
        f.main {
            repeat(4) { f.surface.notifyLauncherThemeChanged() }
            f.surface.setStylePreference("dark")
            f.surface.setNightMode(false)
            f.theme("Rose Dusk")
            f.surface.notifyLauncherThemeChanged()
        }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark)), f.map.styles) }
    }

    @Test fun rejectedOrThrowingSdkApplicationsCanRetryAndOnlySuccessIsDeduplicated() {
        for (throws in listOf(false, true)) Fixture().use { f ->
            f.main {
                f.map.accept = false
                f.map.throwNext = throws
                f.surface.setStylePreference("theme")
                f.surface.onMapReady(f.map.map)
            }
            f.drain()
            f.main {
                assertEquals(1, f.map.styles.size)
                f.map.accept = true
                f.surface.notifyLauncherThemeChanged()
            }
            f.drain()
            f.main {
                assertEquals(2, f.map.styles.size)
                f.surface.notifyLauncherThemeChanged()
                assertEquals(2, f.map.styles.size)
            }
        }
    }

    @Test fun returningToThePreviousStyleAfterAnSdkFailureReappliesItOnce() {
        for (throws in listOf(false, true)) Fixture().use { f ->
            f.main { f.surface.setStylePreference("theme"); f.surface.onMapReady(f.map.map) }
            f.drain()
            f.main {
                f.map.accept = false
                f.map.throwNext = throws
                f.theme("Rose Dusk")
                f.surface.notifyLauncherThemeChanged()
            }
            f.drain()
            f.main {
                f.map.accept = true
                f.theme("Dark")
                f.surface.notifyLauncherThemeChanged()
            }
            f.drain()
            f.main {
                assertEquals(listOf(f.style(R.raw.map_style_dark), f.style(R.raw.map_style_rose_dusk),
                    f.style(R.raw.map_style_dark)), f.map.styles)
                f.surface.notifyLauncherThemeChanged()
                assertEquals(3, f.map.styles.size)
            }
        }
    }

    @Test fun replacementMapReceivesTheStyleEvenWhenItsResourceIsUnchanged() = Fixture().use { f ->
        f.main { f.surface.onMapReady(f.map.map) }
        f.drain()
        val replacement = FakeMap()
        f.main { f.surface.onMapReady(replacement.map) }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark)), replacement.styles) }
    }

    @Test fun failedAttachmentCannotSuppressTheStyleOnTheNextMap() = Fixture().use { f ->
        f.main { f.surface.onMapReady(f.map.map) }
        f.drain()
        val failed = FakeMap()
        val replacement = FakeMap()
        f.main {
            f.failAttachment = true
            f.surface.onMapReady(failed.map)
            assertEquals(1, failed.styles.size)
            f.failAttachment = false
            f.surface.onMapReady(replacement.map)
        }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark)), replacement.styles) }
    }

    @Test fun returningToTheAppliedStyleRejectsAnOlderPendingStyleWithoutAnotherSdkWrite() = Fixture().use { f ->
        f.main { f.surface.setStylePreference("theme"); f.surface.onMapReady(f.map.map) }
        f.drain()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        f.ioExecutor().execute { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            f.main { f.theme("Rose Dusk"); f.surface.notifyLauncherThemeChanged() }
            f.main { f.theme("Dark"); f.surface.notifyLauncherThemeChanged() }
        } finally { release.countDown() }
        f.drain()
        f.main { assertEquals(listOf(f.style(R.raw.map_style_dark)), f.map.styles) }
    }

    @Test fun mapViewReceivesInitializationAndSavedStateAndIsDestroyedOnce() = Fixture().use { f ->
        val saved = Bundle().apply { putString("map", "saved") }
        val output = Bundle()
        f.main {
            f.surface.initialize(saved)
            assertSame(saved, f.createdState)
            assertSame(f.surface, f.readyCallback)
            f.surface.saveState(output)
            assertEquals("saved by MapView", output.getString("map"))
            f.surface.onLowMemory()
            repeat(2) { f.surface.release() }
            f.surface.saveState(Bundle())
            f.surface.onMapReady(f.map.map)
            assertEquals(1, f.events.count { it == "view.destroy" })
            assertEquals(1, f.events.count { it == "view.save" })
            assertEquals(1, f.events.count { it == "view.lowMemory" })
            assertFalse(f.events.contains("attach"))
        }
    }

    @Test fun synchronousLoadedCallbackSeesConfiguredMapAndPublishedCarIcon() = Fixture().use { f ->
        f.main {
            f.map.loadImmediately = true
            f.onAttach = {
                for (setting in listOf("ui.setCompassEnabled", "ui.setMapToolbarEnabled", "ui.setZoomControlsEnabled",
                    "setTrafficEnabled", "setBuildingsEnabled", "setIndoorEnabled", "setMyLocationEnabled")) {
                    assertEquals(setting, listOf(false), f.map.settings[setting])
                }
            }
            f.onLoaded = { assertNotNull(MapDiagnostics.snapshot(null).lastMapReadyAgeMs) }
            f.surface.onMapReady(f.map.map)
            val publication = f.events.filter { it in listOf("attach", "icon", "loaded", "phase.MAP_READY_CONFIGURED") }
            assertEquals(listOf("attach", "icon", "loaded", "phase.MAP_READY_CONFIGURED"), publication)
        }
        f.drain()
    }

    @Test fun retainedCallbacksFromReplacedOrReleasedMapsCannotPublish() = Fixture().use { f ->
        val replacement = FakeMap(f.events, "replacement")
        f.main {
            f.surface.onMapReady(f.map.map)
            val oldGesture = requireNotNull(f.map.gesture)
            val oldLoaded = requireNotNull(f.map.loaded)
            f.onDetach = { oldGesture.zzb(1); oldLoaded.zzb(); f.surface.detachCurrentMap() }
            f.surface.onMapReady(replacement.map)
            assertNull(f.map.gesture)
            assertNull(f.map.loaded)
            oldGesture.zzb(1)
            oldLoaded.zzb()
            assertFalse(f.events.contains("gesture"))
            assertFalse(f.events.contains("loaded"))
            val gesture = requireNotNull(replacement.gesture)
            val loaded = requireNotNull(replacement.loaded)
            gesture.zzb(GoogleMap.OnCameraMoveStartedListener.REASON_API_ANIMATION)
            assertFalse(f.events.contains("gesture"))
            gesture.zzb(GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE)
            loaded.zzb()
            assertEquals(1, f.events.count { it == "gesture" })
            assertEquals(1, f.events.count { it == "loaded" })
            f.surface.release()
            gesture.zzb(1)
            loaded.zzb()
            assertEquals(1, f.events.count { it == "gesture" })
            assertEquals(1, f.events.count { it == "loaded" })
            assertTrue(f.events.indexOf("detach") < f.events.indexOf("replacement.setTrafficEnabled"))
            assertTrue(f.events.lastIndexOf("detach") < f.events.indexOf("view.destroy"))
        }
    }

    @Test fun failureBeforePublicationClearsListenersAndAllowsTheNextMap() = Fixture().use { f ->
        f.main {
            f.map.failOn = "setMyLocationEnabled"
            f.surface.onMapReady(f.map.map)
            assertNull(f.map.gesture)
            assertNull(f.map.loaded)
            assertFalse(f.events.contains("attach"))
            assertFalse(f.events.contains("detach"))
            assertTrue(f.events.contains("map.setOnMapLoadedCallback"))
            assertTrue(f.events.contains("phase.FAILED"))
            assertTrue(MapDiagnostics.snapshot(null).lastErrorFatal)
            f.surface.onMapReady(FakeMap().map)
            assertEquals(1, f.events.count { it == "attach" })
        }
        f.drain()
    }

    @Test fun attachmentFailureClearsIdentityBeforeCallingDetach() = Fixture().use { f ->
        f.main {
            f.failAttachment = true
            f.onDetach = { f.surface.detachCurrentMap() }
            f.surface.onMapReady(f.map.map)
            assertEquals(1, f.events.count { it == "detach" })
            assertNull(f.map.gesture)
            assertNull(f.map.loaded)
            f.surface.detachCurrentMap()
            assertEquals(1, f.events.count { it == "detach" })
        }
        f.drain()
    }

    @Test fun releaseAttemptsEveryCleanupEvenWhenListenerAndDetachCallbacksFail() = Fixture().use { f ->
        f.main {
            f.surface.onMapReady(f.map.map)
            val gesture = requireNotNull(f.map.gesture)
            val loaded = requireNotNull(f.map.loaded)
            f.map.failClearGesture = true
            f.onDetach = { error("Consumer cleanup failed") }
            repeat(2) { f.surface.release() }
            assertNull(f.map.loaded)
            assertTrue(requireNotNull(f.cachedIconBitmap).isRecycled)
            assertEquals(1, f.events.count { it == "detach" })
            assertEquals(1, f.events.count { it == "view.destroy" })
            gesture.zzb(1)
            loaded.zzb()
            assertFalse(f.events.contains("gesture"))
            assertFalse(f.events.contains("loaded"))
        }
    }

    @Test fun iconDecodedForADetachedMapIsOnlyPublishedToItsReplacement() = Fixture(cacheIcon = false).use { f ->
        f.main {
            f.surface.onMapReady(f.map.map)
            // Finish IO while Main is held: both callbacks are still queued for the first map.
            f.drainIo()
            f.surface.detachCurrentMap()
        }
        instrumentation.waitForIdleSync()
        f.main {
            assertFalse(f.events.contains("icon"))
            assertTrue(f.map.styles.isEmpty())
            f.surface.onMapReady(FakeMap().map)
            assertEquals(1, f.events.count { it == "icon" })
        }
        f.drain()
    }

    @Test fun mapsReplacedBeforeIconDeliveryShareOneDecodeAndOnlyPublishToTheCurrentMap() = Fixture(cacheIcon = false).use { f ->
        val replacement = FakeMap()
        f.main {
            f.surface.onMapReady(f.map.map)
            f.surface.onMapReady(replacement.map)
            f.drainIo()
        }
        instrumentation.waitForIdleSync()
        f.main {
            assertEquals(1, f.iconDecodes.get())
            assertEquals(1, f.events.count { it == "icon" })
            assertTrue(f.map.styles.isEmpty())
            assertEquals(1, replacement.styles.size)
        }
    }

    private inner class Fixture(cacheIcon: Boolean = true) : AutoCloseable {
        private val base = instrumentation.targetContext.applicationContext
        private val prefix = "map-style-${UUID.randomUUID()}-"
        private val preferenceFiles = linkedSetOf<String>()
        private val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences((prefix + name).also(preferenceFiles::add), mode)
        }
        private lateinit var prefs: ProfilePrefsManager
        lateinit var surface: MapSurfaceController
        private lateinit var loader: MapAssetLoader
        val events = mutableListOf<String>()
        val map = FakeMap(events, "map")
        var failAttachment = false
        var onAttach: () -> Unit = {}
        var onDetach: () -> Unit = {}
        var onLoaded: () -> Unit = {}
        var createdState: Bundle? = null
        var readyCallback: OnMapReadyCallback? = null
        var cachedIconBitmap: Bitmap? = null
        val iconDecodes = AtomicInteger()

        init { main {
            context.getSharedPreferences(Prefs.FILE, 0).edit().putString(Prefs.Key.PERFIL_ACTIVO, "PAPA").apply()
            prefs = ProfilePrefsManager(context)
            theme("Dark")
            prefs.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
            MapDiagnostics.beginMapAttempt()
            surface = MapSurfaceController(context, object : MapView(context) {
                override fun onCreate(state: Bundle?) { createdState = state }
                override fun getMapAsync(callback: OnMapReadyCallback) { readyCallback = callback }
                override fun onSaveInstanceState(state: Bundle) {
                    events += "view.save"
                    state.putString("map", "saved by MapView")
                }
                override fun onLowMemory() { events += "view.lowMemory" }
                override fun onDestroy() { events += "view.destroy" }
            },
                onMapAttached = { events += "attach"; onAttach(); if (failAttachment) error("Simulated attachment failure") },
                onMapDetached = { events += "detach"; onDetach() },
                onGesture = { events += "gesture" }, onCarIconLoaded = { events += "icon" },
                onMapLoaded = { events += "loaded"; onLoaded() },
                onStartupPhase = { phase, _ -> events += "phase.$phase" })
            loader = field(surface, "assetLoader") as MapAssetLoader
            if (cacheIcon) {
                // Style tests do not need native decoding or SDK renderer initialization.
                val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                cachedIconBitmap = bitmap
                setField(loader, "cachedBitmap", bitmap)
                setField(loader, "cachedIcon", BitmapDescriptor(ObjectWrapper.wrap(bitmap)))
            } else {
                loader.release()
                loader = MapAssetLoader { iconDecodes.incrementAndGet(); BitmapDescriptor(ObjectWrapper.wrap(it)) }
                setField(surface, "assetLoader", loader)
            }
        } }

        fun theme(name: String) = prefs.putString(Prefs.Key.UI_THEME, name)
        fun style(resource: Int) = fingerprint(MapStyleOptions.loadRawResourceStyle(context, resource))
        fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
        fun ioExecutor(): ExecutorService = field(loader, "ioExecutor") as ExecutorService
        fun drainIo() {
            val drained = CountDownLatch(1)
            ioExecutor().execute { drained.countDown() }
            assertTrue("Asset IO did not finish", drained.await(3, TimeUnit.SECONDS))
        }
        fun drain() {
            main { drainIo() }
            instrumentation.waitForIdleSync()
        }
        override fun close() {
            main { surface.release() }
            assertTrue("Asset worker must terminate", ioExecutor().awaitTermination(3, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            preferenceFiles.forEach { base.deleteSharedPreferences(it) }
        }
    }

    private class FakeMap(private val events: MutableList<String> = mutableListOf(), private val name: String = "map") {
        val styles = mutableListOf<String>()
        val settings = mutableMapOf<String, List<Any?>>()
        var accept = true
        var throwNext = false
        var loadImmediately = false
        var failOn: String? = null
        var failClearGesture = false
        var gesture: zzv? = null
        var loaded: zzap? = null
        private val ui = Proxy.newProxyInstance(IUiSettingsDelegate::class.java.classLoader,
            arrayOf(IUiSettingsDelegate::class.java)) { _, method, args ->
            if (method.name.startsWith("set")) settings["ui.${method.name}"] = args?.toList().orEmpty()
            primitiveDefault(method.returnType)
        }
        val map = GoogleMap(Proxy.newProxyInstance(IGoogleMapDelegate::class.java.classLoader,
            arrayOf(IGoogleMapDelegate::class.java)) { _, method, args ->
            events += "$name.${method.name}"
            if (method.name == failOn) error("Simulated setup failure: $failOn")
            if (method.name.startsWith("set")) settings[method.name] = args?.toList().orEmpty()
            when (method.name) {
                "getUiSettings" -> ui
                "setOnCameraMoveStartedListener" -> {
                    if (args!![0] == null && failClearGesture) error("Listener cleanup failed")
                    gesture = args[0] as zzv?
                    null
                }
                "setOnMapLoadedCallback" -> {
                    loaded = args!![0] as zzap?
                    if (loadImmediately) loaded?.zzb()
                    null
                }
                "setMapStyle" -> {
                    styles += fingerprint(args!![0] as MapStyleOptions)
                    if (throwNext) { throwNext = false; error("Simulated style application failure") }
                    accept
                }
                else -> primitiveDefault(method.returnType)
            }
        } as IGoogleMapDelegate)
    }

    private companion object {
        fun primitiveDefault(type: Class<*>): Any? = when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            else -> null
        }
        fun fingerprint(options: MapStyleOptions): String {
            val parcel = Parcel.obtain()
            return try {
                options.writeToParcel(parcel, 0)
                MessageDigest.getInstance("SHA-256").digest(parcel.marshall())
                    .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            }
            finally { parcel.recycle() }
        }
        fun field(target: Any, name: String): Any? = target.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(target)
        fun setField(target: Any, name: String, value: Any) = target.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.set(target, value)
    }
}
