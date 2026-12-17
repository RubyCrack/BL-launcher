package com.ruben.launcherruby.ui.home.map

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkDiagnostics
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.maps.MapManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeMapStartupFailureTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun failedStartReleasesPartialMapAndPublishesFallback() = exercise("start")
    @Test fun failedResumeReleasesPartialMapAndPublishesFallback() = exercise("resume")
    @Test fun successfulStartupKeepsOwnershipUntilDetach() = exercise(null)

    @Test fun onlyLatestFreshPositionReachesTheNewSurface() = exercise(null, expectedInputs = 1L) { owner ->
        val fix = Location("gps").apply { elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() }
        owner.updateRealPosition(Location("gps"))
        owner.updateRealPosition(fix)
        fix.elapsedRealtimeNanos = 0L
    }

    @Test fun expiryWhileLoadingDiscardsTheEarlyPosition() = exercise(null, expectedInputs = 0L) { owner ->
        owner.updateRealPosition(Location("gps").apply { elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        owner.expirePosition()
    }

    @Test fun stalePositionCannotSeedTheNewSurface() = exercise(null, expectedInputs = 0L) { owner ->
        owner.updateRealPosition(Location("gps"))
    }

    @Test fun freshPositionWhileWaitingForReverseToEndReachesTheMap() = exercise(null, expectedInputs = 1L) { owner ->
        setField(owner, "mapStartupJob", Job().apply { complete() })
        setField(owner, "initializationPending", true)
        owner.updateRealPosition(Location("gps").apply { elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    }

    private fun exercise(
        failureAt: String?,
        expectedInputs: Long = 0L,
        beforeCreate: ((HomeMapPresentationController) -> Unit)? = null
    ) {
        val global = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profile = context.getSharedPreferences("${Prefs.FILE}_profile_papa", Context.MODE_PRIVATE)
        val globalBefore = global.all
        val profileBefore = profile.all
        var scenario: ActivityScenario<HomeActivity>? = null
        try {
            check(global.edit().clear()
                .putString(Prefs.Key.PERFIL_ACTIVO, "PAPA")
                .putString(Prefs.Key.PERFIL_POR_DEFECTO, "PAPA")
                .putBoolean(Prefs.Key.LEGAL_NOTICE_ACKNOWLEDGED_V1, true)
                .putBoolean(Prefs.Key.NOTIF_LISTENER_PROMPTED, true)
                .putBoolean("startup_permissions_prompted_v1", true)
                .putBoolean("startup_follow_up_allowed_v1", false)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false).commit())
            check(profile.edit().clear().putString(Prefs.Key.DASHBOARD_TIPO, "performance")
                .putBoolean(Prefs.Key.CARD_MAP_ENABLED, false)
                .putBoolean(Prefs.Key.AUTO_LAUNCH_APPS, false).commit())
            val launched = ActivityScenario.launch<HomeActivity>(Intent(context, HomeActivity::class.java)
                .setAction("com.ruben.launcherruby.test.MAP_STARTUP_FAILURE"))
            scenario = launched
            launched.onActivity { home ->
                val owner = HomeMapPresentationController()
                var destroyed = 0
                var started = 0
                var resumed = 0
                var completed = 0
                val phases = mutableListOf<Pair<StartupMapPhase, String?>>()
                val map = object : MapView(home) {
                    override fun onCreate(saved: Bundle?) {}
                    override fun getMapAsync(callback: OnMapReadyCallback) {}
                    override fun onStart() {
                        started++
                        if (failureAt == "start") error("Simulated SDK start failure")
                    }
                    override fun onResume() {
                        resumed++
                        if (failureAt == "resume") error("Simulated SDK resume failure")
                    }
                    override fun onDestroy() { destroyed++ }
                }.apply { id = R.id.mapView }
                val shield = View(home).apply { id = R.id.mapFlashbangShield }
                val banner = TextView(home).apply { id = R.id.mapNetworkBanner }
                val root = FrameLayout(home).apply {
                    addView(map); addView(shield); addView(banner)
                    addView(View(home).apply { id = R.id.mapFallbackContainer })
                    addView(TextView(home).apply { id = R.id.mapFallbackReason })
                    addView(TextView(home).apply { id = R.id.mapAutoCenterPausedBanner })
                }
                owner.attach(home, root, "card", true,
                    inflateCardMap = { true }, onPanelBound = {}, onMapSubmitted = {},
                    onPhase = { phase, reason -> phases += phase to reason },
                    onInitialized = { completed++ }, motionAllowed = { false },
                    thermalLevel = { ThermalLevel.NORMAL }, radarRecords = { emptyList() }, applyMotion = {})
                setField(owner, "firstFrameReached", true)
                setField(owner, "pendingSavedState", Bundle())
                try {
                    if (beforeCreate != null) {
                        setField(owner, "mapStartupJob", Job())
                        beforeCreate(owner)
                    }
                    setField(owner, "initializationPending", true)
                    assertTrue(owner.initializeIfSafe())
                    assertNull(field(owner, "lastRealPosition"))
                    val work = MapWorkDiagnostics.snapshot(SystemClock.elapsedRealtime())
                    assertEquals(expectedInputs, work.counts[MapWorkEvent.LOCATION_INPUT.ordinal])
                    assertEquals(1, started)
                    assertEquals(if (failureAt == "start") 0 else 1, resumed)
                    assertEquals(1, completed)
                    assertNull(field(owner, "pendingSavedState"))
                    assertFalse(owner.initializeIfSafe())
                    assertEquals(1, started)
                    if (failureAt != null) {
                        assertNull(owner.manager)
                        assertEquals(1, destroyed)
                        assertEquals(listOf(StartupMapPhase.FAILED to "IllegalStateException"),
                            phases.filter { it.first == StartupMapPhase.FAILED })
                        assertFalse(field(owner, "mapInitializationActive") as Boolean)
                        assertNull(field(owner, "mapLoadTimeoutRunnable"))
                        assertEquals(View.GONE, shield.visibility)
                        assertEquals(View.VISIBLE, banner.visibility)
                        assertTrue(banner.text.isNotBlank())
                        assertTrue(MapDiagnostics.inspect(home).lastErrorFatal)
                    } else {
                        assertNotNull(owner.manager)
                        assertEquals(0, destroyed)
                        assertTrue(phases.none { it.first == StartupMapPhase.FAILED })
                    }
                    owner.detach()
                    assertEquals(1, destroyed)
                    owner.detach()
                    assertEquals(1, destroyed)
                } finally {
                    owner.detach()
                    // Also clean up the lost instance when this test runs against the broken implementation.
                    MapManager.getInstancia()?.liberar()
                }
            }
        } finally {
            try { scenario?.close() } finally {
                try { restore(profile, profileBefore) } finally { restore(global, globalBefore) }
            }
        }
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)

    private fun setField(owner: Any, name: String, value: Any) = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(owner, value)

    private fun restore(prefs: SharedPreferences, snapshot: Map<String, *>) {
        val editor = prefs.edit().clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
                else -> error("Unsupported preference type for $key")
            }
        }
        assertTrue("Preference restore failed", editor.commit())
    }
}
