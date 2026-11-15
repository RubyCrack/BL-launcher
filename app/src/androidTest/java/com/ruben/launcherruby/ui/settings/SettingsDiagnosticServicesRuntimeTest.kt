package com.ruben.launcherruby.ui.settings

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class SettingsDiagnosticServicesRuntimeTest {
    @Test fun gpsAndBluetoothSamplingRunsOutsideMain() = checkServices(permissionGranted = true)

    @Test fun bluetoothSamplingRunsOutsideMainEvenWithoutLocationPermission() = checkServices(permissionGranted = false)

    private fun checkServices(permissionGranted: Boolean) {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var activity: MapSettingsTestActivity
            lateinit var originalBase: Context
            lateinit var controller: SettingsHealthStatusController
            lateinit var actions: SettingsHealthActionsController
            lateinit var binding: TabAdvancedDiagnosticsBinding
            val services = CopyOnWriteArrayList<String>()
            val baseField = ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }
            scenario.onActivity { current ->
                activity = current
                originalBase = current.baseContext
                val profiles = ProfilePrefsManager(originalBase)
                val prefs = originalBase.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                binding = TabAdvancedDiagnosticsBinding.inflate(current.layoutInflater)
                actions = SettingsHealthActionsController(current, profiles)
                controller = SettingsHealthStatusController(current, prefs, profiles, actions,
                    collectDiagnostics = { health -> LauncherDiagnostics.collect(originalBase, prefs, profiles, health) })
                baseField.set(current, object : ContextWrapper(originalBase) {
                    override fun getApplicationContext(): Context = this

                    override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                        if (permission == Manifest.permission.ACCESS_FINE_LOCATION) {
                            if (permissionGranted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
                        } else super.checkPermission(permission, pid, uid)

                    override fun getSystemService(name: String): Any? {
                        if (name == LOCATION_SERVICE || name == BLUETOOTH_SERVICE) {
                            assertNotEquals("Diagnostic service sampling must not block Main: $name",
                                Looper.getMainLooper(), Looper.myLooper())
                            services += name
                        }
                        // No Bluetooth hardware is needed to exercise the disconnected state.
                        return if (name == BLUETOOTH_SERVICE) null else super.getSystemService(name)
                    }
                })
            }
            try {
                runBlocking {
                    withContext(Dispatchers.Main) {
                        controller.renderDiagnostics(binding, LauncherEventBus.HealthState(lastGpsFixAtMs = 0L))
                        assertEquals(
                            activity.getString(com.ruben.launcherruby.R.string.settings_bluetooth_unknown),
                            binding.rowBluetoothValue.text.toString()
                        )
                        if (!permissionGranted) assertEquals("SIN PERMISO", binding.rowGpsValue.text.toString())
                    }
                }
                assertTrue(services.contains(Context.BLUETOOTH_SERVICE))
                assertEquals(permissionGranted, services.contains(Context.LOCATION_SERVICE))
            } finally {
                scenario.onActivity { baseField.set(activity, originalBase); actions.dismissDialogs() }
            }
        }
    }
}
