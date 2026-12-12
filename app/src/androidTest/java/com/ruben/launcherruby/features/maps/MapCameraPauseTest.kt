package com.ruben.launcherruby.features.maps

import android.location.Location
import android.os.SystemClock
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.dynamic.IObjectWrapper
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.internal.ICameraUpdateFactoryDelegate
import com.google.android.gms.maps.internal.IGoogleMapDelegate
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Proxy

/** Android handler/animator integration, with SDK delegates replaced only in the test. */
@RunWith(AndroidJUnit4::class)
class MapCameraPauseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val positions = mutableListOf<CameraPosition>()
    private var markerCreations = 0
    private var factoryCalls = 0
    private val factoryField = CameraUpdateFactory::class.java.getDeclaredField("zza").apply { isAccessible = true }
    private var originalFactory: Any? = null
    private lateinit var controller: MapCameraController
    private lateinit var map: GoogleMap
    private lateinit var workRegistry: MapWorkRegistry

    @Before fun setUp() = onMain {
        originalFactory = factoryField.get(null)
        factoryField.set(null, delegate<ICameraUpdateFactoryDelegate> { method, args ->
            factoryCalls++
            if (method == "newCameraPosition") ObjectWrapper.wrap(args!![0] as CameraPosition)
            else ObjectWrapper.wrap(method)
        })
        map = GoogleMap(delegate<IGoogleMapDelegate> { method, args ->
            when (method) {
                "moveCamera", "animateCameraWithDurationAndCallback" -> positions.add(ObjectWrapper.unwrap<CameraPosition>(args!![0] as IObjectWrapper)).let { null }
                // Marker interpolation has its own port tests; this isolates every camera path.
                "addMarker" -> { markerCreations++; null }
                else -> null
            }
        })
        workRegistry = MapWorkRegistry()
        controller = MapCameraController(onAutoCenterPausedChanged = {}, work = workRegistry.register())
    }

    @After fun tearDown() = onMain {
        try { if (::controller.isInitialized) controller.release() }
        finally { factoryField.set(null, originalFactory) }
    }

    @Test fun fixedModeSelectedWhilePausedAppliesOnResumeAndIgnoresSpeedZoom() {
        onMain {
            controller.setDynamicZoomEnabled(false)
            controller.attachMap(map, FALLBACK)
            controller.updateLocation(fix(LATEST, 0f))
        }
        onMain {
            assertTrue(positions.isEmpty())
            controller.resume()
            assertEquals(17f, positions.last().zoom, 0f)
            assertEquals(0f, positions.last().tilt, 0f)
            controller.updateLocation(fix(LATEST, 30f))
        }
        onMain {
            assertTrue(positions.all { it.zoom == 17f && it.tilt == 0f })
            controller.pauseAutoCenter(SystemClock.elapsedRealtime())
            val moves = positions.size
            controller.setDynamicZoomEnabled(true)
            assertEquals(moves, positions.size)
            controller.centerOnCurrentLocation()
        }
        onMain {
            assertEquals(0f, positions.last().tilt, 0f)
            assertTrue(controller.dynamicZoomEnabled)
        }
    }

    @Test fun pausedGpsAndQueuedCommandsDoNoSdkWorkThenResumeUsesLatestFixOnce() {
        onMain {
            controller.resume()
            controller.attachMap(map, FALLBACK)
            controller.pause()
            controller.updateLocation(fix(FALLBACK, 5f))
            controller.updateLocation(fix(LATEST, 25f))
        }
        onMain {
            assertEquals(1, positions.size)
            assertEquals(0, markerCreations)
            val calls = factoryCalls
            controller.centerOnCurrentLocation()
            controller.zoomIn()
            controller.zoomOut()
            assertEquals(calls, factoryCalls)
        }
        onMain { assertEquals(1, positions.size) }
        onMain {
            controller.resume()
            assertEquals(2, positions.size)
            assertEquals(LATEST.latitude, positions.last().target.latitude, 0.005)
            assertEquals(LATEST.longitude, positions.last().target.longitude, 0.005)
            controller.resume()
            assertEquals(2, positions.size)
        }
    }

    @Test fun resumePreservesGesturePauseUntilUserRecenters() {
        onMain {
            controller.resume()
            controller.attachMap(map, FALLBACK)
            controller.pauseAutoCenter(SystemClock.elapsedRealtime())
            controller.pause()
            controller.updateLocation(fix(LATEST, 0f))
        }
        onMain {
            controller.resume()
            controller.resume()
            assertEquals(1, positions.size)
            controller.centerOnCurrentLocation()
        }
        onMain {
            assertEquals(2, positions.size)
            assertEquals(LATEST, positions.last().target)
        }
    }

    @Test fun attachmentWhilePausedDefersFallbackCenterUntilResume() {
        onMain {
            controller.pause()
            controller.attachMap(map, FALLBACK)
            assertTrue(positions.isEmpty())
            controller.resume()
            assertEquals(listOf(FALLBACK), positions.map { it.target })
            controller.resume()
            assertEquals(1, positions.size)
        }
    }

    @Test fun cameraCountersTrackSdkMovesAndDoNotCountSuppressedPausedCommands() {
        onMain {
            controller.resume()
            controller.attachMap(map, FALLBACK)
            controller.setCalmMode(true)
            controller.pause()
            controller.updateLocation(fix(LATEST, 25f))
            controller.centerOnCurrentLocation()
            controller.zoomIn()
            controller.zoomOut()
        }
        onMain {
            val paused = workRegistry.snapshot(1_000)
            assertEquals(1L, paused.counts[MapWorkEvent.CAMERA_CENTER.ordinal])
            assertEquals(0L, paused.counts[MapWorkEvent.CAMERA_MANUAL.ordinal])
            assertTrue(paused.calm)
            controller.resume()
            val resumed = workRegistry.snapshot(2_000)
            assertEquals(positions.size.toLong(), resumed.counts[MapWorkEvent.CAMERA_CENTER.ordinal])
            assertEquals(1L, resumed.counts[MapWorkEvent.LOCATION_INPUT.ordinal])
        }
    }

    @Test fun newControllerCreatedWhileHostIsHiddenWaitsForExplicitResume() {
        onMain {
            controller.attachMap(map, FALLBACK)
            assertTrue(positions.isEmpty())
            controller.updateLocation(fix(LATEST, 0f))
        }
        onMain {
            assertTrue(positions.isEmpty())
            assertEquals(0, markerCreations)
            controller.resume()
            assertEquals(listOf(LATEST), positions.map { it.target })
        }
    }

    @Test fun gestureDeadlineThatExpiresDuringPauseAllowsLatestPositionOnResume() {
        onMain {
            controller.resume()
            controller.attachMap(map, FALLBACK)
            controller.pauseAutoCenter(SystemClock.elapsedRealtime() - 15_001L)
            controller.pause()
            controller.updateLocation(fix(LATEST, 0f))
        }
        onMain {
            assertEquals(1, positions.size)
            controller.resume()
            assertEquals(2, positions.size)
            assertEquals(LATEST, positions.last().target)
            controller.resume()
            assertEquals(2, positions.size)
        }
    }

    @Test fun newestAcceptedFixFollowsCameraEvenWhenNoMarkerCanBeCreated() {
        onMain {
            controller.setDynamicZoomEnabled(false)
            controller.resume()
            controller.attachMap(map, FALLBACK)
            controller.updateLocation(fix(FALLBACK, 10f))
        }
        var before = 0
        onMain {
            before = positions.size
            val policy = controller.javaClass.getDeclaredField("positionController")
                .apply { isAccessible = true }.get(controller) as MapPositionController
            policy.recordCameraFollowFrame(SystemClock.elapsedRealtime() - 500L)
            controller.updateLocation(fix(LATEST, 10f))
        }
        onMain {
            val policy = MapCameraPolicy()
            val expectedTarget = policy.project(
                GeoCoordinate(LATEST.latitude, LATEST.longitude),
                90f,
                policy.fixedProfile().forwardDistanceM
            )
            assertEquals(before + 1, positions.size)
            assertEquals(expectedTarget.latitude, positions.last().target.latitude, 1e-6)
            assertEquals(expectedTarget.longitude, positions.last().target.longitude, 1e-6)
            assertEquals(90f, positions.last().bearing, 0f)
            controller.pauseAutoCenter(SystemClock.elapsedRealtime())
            before = positions.size
            controller.updateLocation(fix(FALLBACK, 10f))
        }
        onMain { assertEquals(before, positions.size) }
    }

    @Test fun frequentFollowRequestsAndTurnsWaitForCameraBudget() = onMain {
        controller.setDynamicZoomEnabled(false)
        controller.resume()
        controller.attachMap(map, FALLBACK)
        fun setField(name: String, value: Any) = controller.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.set(controller, value)
        setField("ultimaVelocidadMps", 10f)
        setField("ultimaCamaraPosicion", FALLBACK)
        setField("ultimoCamaraBearing", 0f)
        val policy = controller.javaClass.getDeclaredField("positionController").apply { isAccessible = true }
            .get(controller) as MapPositionController
        val follow = controller.javaClass.getDeclaredMethod(
            "moverCamaraSiNecesario",
            LatLng::class.java,
            Float::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        policy.recordCameraFollowFrame(SystemClock.elapsedRealtime())
        val before = positions.size
        follow.invoke(controller, LATEST, 0f, false)
        follow.invoke(controller, LATEST, 4.9f, false)
        assertEquals(before, positions.size)
        follow.invoke(controller, LATEST, 5f, false)
        assertEquals(before, positions.size)
        policy.recordCameraFollowFrame(SystemClock.elapsedRealtime() - 500L)
        follow.invoke(controller, LATEST, 5f, false)
        assertEquals(before + 1, positions.size)
        assertEquals(5f, positions.last().bearing, 0f)
        controller.pauseAutoCenter(SystemClock.elapsedRealtime())
        follow.invoke(controller, LATEST, 20f, false)
        assertEquals(before + 1, positions.size)
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun fix(position: LatLng, speedMps: Float) = Location("motion-test").apply {
        latitude = position.latitude
        longitude = position.longitude
        accuracy = 5f
        speed = speedMps
        bearing = 90f
    }

    private inline fun <reified T> delegate(noinline call: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            call(method.name, args)
        } as T

    private companion object {
        val FALLBACK = LatLng(40.0, -3.0)
        val LATEST = LatLng(40.1, -3.2)
    }
}
