package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = SettingsBluetoothStatusTest.App::class)
class SettingsBluetoothStatusTest {
    class App : Application() {
        var rejectBluetooth = false
        override fun getSystemService(name: String): Any? {
            if (name == Context.BLUETOOTH_SERVICE && rejectBluetooth) throw SecurityException("Unavailable adapter")
            return super.getSystemService(name)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun withStatus(test: (AppCompatActivity, () -> String, MutableStateFlow<JancarBluetoothClient.BtSnapshot>) -> Unit) {
        Robolectric.buildActivity(PermissionSettingsRouteRegressionTest.Host::class.java).setup().use { fixture ->
            val activity = fixture.get()
            val profiles = ProfilePrefsManager(activity)
            val actions = SettingsHealthActionsController(activity, profiles)
            val controller = SettingsHealthStatusController(activity,
                activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles, actions)
            val method = controller.javaClass.getDeclaredMethod("resolveBluetoothState").apply { isAccessible = true }
            val flow = JancarBluetoothClient::class.java.getDeclaredField("_snapshot")
                .apply { isAccessible = true }.get(JancarBluetoothClient) as MutableStateFlow<JancarBluetoothClient.BtSnapshot>
            val original = flow.value
            try { test(activity, { method.invoke(controller) as String }, flow) }
            finally { flow.value = original; actions.dismissDialogs() }
        }
    }

    @Test fun oemConnectionWinsAndAndroidFailureIsExplicitlyUnknown() = withStatus { activity, status, flow ->
        val app = RuntimeEnvironment.getApplication() as App
        app.rejectBluetooth = true
        try {
            flow.value = flow.value.copy(a2dpConnected = true)
            assertEquals(activity.getString(R.string.settings_bluetooth_connected), status())
            flow.value = flow.value.copy(a2dpConnected = false)
            assertEquals(activity.getString(R.string.settings_bluetooth_unknown), status())
        } finally { app.rejectBluetooth = false }
    }

    @Suppress("DEPRECATION")
    @Test fun androidOffAndAvailableRemainDifferentFromConnected() = withStatus { activity, status, flow ->
        flow.value = flow.value.copy(a2dpConnected = false)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val originallyEnabled = adapter.isEnabled
        try {
            adapter.disable()
            assertEquals(activity.getString(R.string.settings_bluetooth_off), status())
            adapter.enable()
            assertEquals(activity.getString(R.string.settings_bluetooth_available), status())
        } finally { if (originallyEnabled) adapter.enable() else adapter.disable() }
    }
}
