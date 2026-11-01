package com.ruben.launcherruby.ui.home.map

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.location.LocationManager
import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeGpsUnavailableReasonTest {
    @Test fun startupPreservesOffPermissionAndServiceFailureCauses() {
        val app = RuntimeEnvironment.getApplication()
        var permission = true
        var serviceAvailable = false
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? =
                if (name == Context.LOCATION_SERVICE && !serviceAvailable) null else super.getSystemService(name)
            override fun checkPermission(name: String, pid: Int, uid: Int): Int =
                if (name == Manifest.permission.ACCESS_FINE_LOCATION) {
                    if (permission) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
                } else super.checkPermission(name, pid, uid)
        }
        val prefs = context.getSharedPreferences("gps-reasons", Context.MODE_PRIVATE)
        val statuses = mutableListOf<HomeGpsStatus>()
        val controller = HomeLocationStatusController(context, prefs, { false }, {}, {}, {}, {}, {},
            updateHomeGpsStatus = { statuses += it })
        try {
            prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, false).commit()
            controller.startGps()
            assertEquals(HomeGpsStatus.DISABLED, statuses.last())
            prefs.edit().putBoolean(Prefs.Key.GPS_ACTIVADO, true).commit()
            permission = false
            controller.startGps()
            assertEquals(HomeGpsStatus.PERMISSION_REQUIRED, statuses.last())
            permission = true
            controller.startGps()
            assertEquals(HomeGpsStatus.UNAVAILABLE, statuses.last())
            serviceAvailable = true
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
            shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
            controller.startGps()
            assertEquals(HomeGpsStatus.PROVIDERS_DISABLED, statuses.last())
        } finally { controller.stopGpsForScreenStop() }
    }
}
