package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.graphics.drawable.BitmapDrawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.hardware.obd.ObdConnectionKind
import com.ruben.launcherruby.hardware.obd.C4EolysReport
import com.ruben.launcherruby.hardware.obd.C4FapAdditive
import com.ruben.launcherruby.hardware.obd.C4FapFormat
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.C4FapResult
import com.ruben.launcherruby.hardware.obd.ObdDashboardReading
import com.ruben.launcherruby.hardware.obd.ObdLiveStage
import com.ruben.launcherruby.hardware.obd.ObdLiveState
import com.ruben.launcherruby.hardware.obd.ObdDashboardSession
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.ObdDevice
import com.ruben.launcherruby.hardware.obd.ObdDtcCode
import com.ruben.launcherruby.hardware.obd.ObdDtcReport
import com.ruben.launcherruby.hardware.obd.ObdDtcStatus
import com.ruben.launcherruby.hardware.obd.ObdTrace
import com.ruben.launcherruby.hardware.obd.ObdProbe
import com.ruben.launcherruby.hardware.obd.ObdProbeResult
import com.ruben.launcherruby.hardware.obd.ObdPidReading
import com.ruben.launcherruby.hardware.obd.ObdPidStatus
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdLayoutContractTest {
    private fun runAll(vararg steps: () -> Unit) {
        var firstFailure: Throwable? = null
        for (step in steps) {
            runCatching(step).onFailure { if (firstFailure == null) firstFailure = it }
        }
        firstFailure?.let { throw it }
    }

    @Test fun scaleLimitsAreNotMarkedStaleButLiveReadingsAre() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        val state = ObdLiveState(ObdLiveStage.LIVE, pids = mapOf(
            "014F" to ObdPidReading(400, "kPa", 0, 10, null, ObdPidStatus.OK),
            "0150" to ObdPidReading(0, "g/s", 0, 10, null, ObdPidStatus.OK),
            "010C" to ObdPidReading(1000, "rpm", 0, 10, null, ObdPidStatus.OK)
        ))
        try {
            val method = controller.javaClass.getDeclaredMethod("compilePidDetails", ObdLiveState::class.java, Long::class.javaPrimitiveType)
            method.isAccessible = true
            val lines = (method.invoke(controller, state, 6_000L) as String).lines()
            val stale = activity.getString(R.string.settings_obd_pid_stale)
            assertTrue(lines.single { "010C" in it }.contains(stale))
            assertFalse(lines.single { "014F" in it }.contains(stale))
            val defaultScale = lines.single { "0150" in it }
            assertFalse(defaultScale.contains(stale))
            assertTrue(defaultScale.contains(activity.getString(R.string.settings_obd_pid_default_scale)))
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test fun c4FapActionRequiresRememberedAdapter() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).remove(Prefs.Key.OBD_DASHBOARD_ADAPTER).commit()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
        try {
            controller.bind(view)
            assertFalse(view.btnObdC4Fap.isEnabled)
            assertEquals(View.VISIBLE, view.obdC4FapReading.visibility)
        } finally {
            controller.pause()
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).commit()
            owner.pause().stop().destroy()
        }
    }

    @Test fun probeSuccessDoesNotLeaveAStaleStatusButFailureRemainsVisible() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
        try {
            controller.showProbeResult(view, "OBD", ObdProbeResult("ELM327", ecuConnected = false))
            assertEquals(View.VISIBLE, view.obdStatus.visibility)
            assertEquals(View.VISIBLE, view.obdProbeDetail.visibility)
            assertTrue(view.obdProbeDetail.text.toString().contains("ELM327"))
            controller.showProbeResult(view, "OBD", ObdProbeResult("ELM327", ecuConnected = true))
            assertEquals(View.VISIBLE, view.obdStatus.visibility)
            assertEquals(activity.getString(R.string.settings_obd_ecu_responded), view.obdStatus.text.toString())
            assertEquals(View.GONE, view.obdProbeDetail.visibility)
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test fun scanFailureDoesNotAlterTheLastProbeTrace() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        var owner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        var prefs: android.content.SharedPreferences? = null
        val vehicleField = com.ruben.launcherruby.core.safety.DrivingActionSignals::class.java
            .getDeclaredField("vehicle").apply { isAccessible = true }
        val originalVehicle = vehicleField.get(com.ruben.launcherruby.core.safety.DrivingActionSignals)
        try {
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { owner = it }
            val activity = fixture.get()
            prefs = activity.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
            var exported = ""
            val obdController = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, { exported = it }, testDispatcher)
                .also { controller = it }
            val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
            org.robolectric.Shadows.shadowOf(activity.application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            org.robolectric.Shadows.shadowOf(adapter).setEnabled(true)
            val scanner = org.robolectric.Shadows.shadowOf(adapter.bluetoothLeScanner)
            org.robolectric.Shadows.shadowOf(activity.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager).setLocationEnabled(true)
            obdController.bind(view)
            view.switchObdEnabled.isChecked = true
            val previous = ObdTrace().apply { event("SESSION transport=CLASSIC"); event("TRANSPORT_CLOSED") }
            obdController.javaClass.getDeclaredField("trace").apply { isAccessible = true }.set(obdController, previous)
            val priorSnapshot = previous.snapshot()
            com.ruben.launcherruby.core.safety.DrivingActionSignals.updateVehicle(0, android.os.SystemClock.elapsedRealtime())
            view.btnObdSearch.performClick()
            runCurrent()
            assertEquals(View.VISIBLE, view.obdProgress.visibility)
            scanner.scanCallbacks.single().onScanFailed(2)
            runCurrent()
            assertEquals(View.GONE, view.obdProgress.visibility)
            assertEquals(activity.getString(R.string.settings_obd_scan_failed), view.obdStatus.text.toString())
            assertTrue(scanner.scanCallbacks.isEmpty())
            com.ruben.launcherruby.core.safety.DrivingActionSignals.updateVehicle(0, android.os.SystemClock.elapsedRealtime())
            view.btnObdExport.performClick()
            assertEquals(priorSnapshot, exported)
            assertFalse(exported.contains("BLE scan error"))

            mockkObject(ObdProbe)
            try {
                coEvery { ObdProbe.awaitSessionIdle(any()) } coAnswers {
                    com.ruben.launcherruby.core.safety.DrivingActionSignals.updateVehicle(40, android.os.SystemClock.elapsedRealtime())
                }
                view.btnObdSearch.performClick()
                runCurrent()
                assertTrue(scanner.scanCallbacks.isEmpty())
                assertEquals(View.GONE, view.obdProgress.visibility)
                assertTrue(view.obdStatus.text.contains("vehículo detenido"))
            } finally {
                unmockkObject(ObdProbe)
            }
        } finally {
            runAll(
                { controller?.pause() },
                { owner?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { prefs?.edit()?.remove(Prefs.Key.OBD_ENABLED)?.commit() },
                { vehicleField.set(com.ruben.launcherruby.core.safety.DrivingActionSignals, originalVehicle) },
                { Dispatchers.resetMain() }
            )
        }
    }

    @Test fun failedProbeStillRecordsErrorAfterTransportCloses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var owner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        try {
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { owner = it }
            val activity = fixture.get()
            val obdController = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
                .also { controller = it }
            val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
            val trace = ObdTrace()
            var closed = false
            obdController.bind(view)
            obdController.javaClass.getDeclaredField("trace").apply { isAccessible = true }.set(obdController, trace)
            val probe: suspend (Long) -> Unit = {
                com.ruben.launcherruby.hardware.obd.ObdProbe.run(object : com.ruben.launcherruby.hardware.obd.ObdTransport {
                    override suspend fun connect() { throw java.io.IOException("probe failure") }
                    override suspend fun write(bytes: ByteArray) = Unit
                    override suspend fun read(): ByteArray = byteArrayOf()
                    override fun close() { closed = true }
                }, trace)
            }
            obdController.javaClass.getDeclaredMethod(
                "startOperation",
                TabConnectionsObdBinding::class.java,
                Boolean::class.javaPrimitiveType,
                Function2::class.java
            ).apply { isAccessible = true }.invoke(obdController, view, true, probe)
            runCurrent()
            assertTrue(closed)
            assertTrue(trace.snapshot().contains("TRANSPORT_CLOSED"))
            assertTrue(trace.snapshot().contains("ERROR IOException: probe failure"))
            assertEquals(activity.getString(R.string.settings_obd_failed), view.obdStatus.text.toString())
        } finally {
            runAll(
                { controller?.pause() },
                { owner?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { Dispatchers.resetMain() }
            )
        }
    }

    @Test fun unnamedAdvertisementKeepsPreviouslyDiscoveredObdName() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup()
        val activity = owner.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
        val add = controller.javaClass.getDeclaredMethod("addDevice", TabConnectionsObdBinding::class.java, ObdDevice::class.java)
            .apply { isAccessible = true }
        try {
            val device = ObdDevice("00:11:22:33:44:55", "IOS-Vlink", -70, false)
            add.invoke(controller, view, device)
            add.invoke(controller, view, device.copy(name = null, rssi = -60))
            val row = view.obdDevices.getChildAt(0) as TextView
            assertEquals(1, view.obdDevices.childCount)
            assertTrue(row.text.contains("IOS-Vlink"))
            assertTrue(row.text.contains("-60"))
            assertNotNull(row.compoundDrawablesRelative[0])
        } finally {
            owner.pause().stop().destroy()
        }
    }

    @Test fun rejectedConnectionDoesNotDisplayConnecting() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var owner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        var profiles: ProfilePrefsManager? = null
        var power: MutableStateFlow<McuState>? = null
        var original: McuState? = null
        try {
            @Suppress("UNCHECKED_CAST")
            val stateFlow = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
                isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
            }
            power = stateFlow
            original = stateFlow.value
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { owner = it }
            val activity = fixture.get()
            val mgr = ProfilePrefsManager(activity).also { profiles = it }
            val obdController = SettingsObdController(activity, SettingsUiStyler(activity, mgr), {}, {}).also { controller = it }
            val binding = TabConnectionsObdBinding.inflate(activity.layoutInflater)
            mgr.putBoolean(Prefs.Key.OBD_ENABLED, true)
            obdController.bind(binding)
            val previousTrace = ObdTrace().apply { event("previous session") }
            val traceField = obdController.javaClass.getDeclaredField("trace").apply { isAccessible = true }
            traceField.set(obdController, previousTrace)
            stateFlow.value = McuState(powerAwake = false)
            val before = binding.obdStatus.text.toString()
            val connect = obdController.javaClass.getDeclaredMethod("connect", ObdDevice::class.java, ObdConnectionKind::class.java)
                .apply { isAccessible = true }
            val device = ObdDevice("00:11:22:33:44:55", "OBD", null, false)
            connect.invoke(obdController, device, ObdConnectionKind.BLE)
            runCurrent()
            assertEquals(before, binding.obdStatus.text.toString())
            assertSame(previousTrace, traceField.get(obdController))
            stateFlow.value = McuState(powerAwake = true)
            obdController.javaClass.getDeclaredField("scope").apply { isAccessible = true }.set(obdController, null)
            connect.invoke(obdController, device, ObdConnectionKind.BLE)
            runCurrent()
            assertEquals(before, binding.obdStatus.text.toString())
            assertSame(previousTrace, traceField.get(obdController))
        } finally {
            runAll(
                { if (power != null && original != null) power!!.value = original!! },
                { controller?.pause() },
                { profiles?.remove(Prefs.Key.OBD_ENABLED) },
                { owner?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { Dispatchers.resetMain() }
            )
        }
    }

    @Test fun obdActivationPersistsAndDisablesActionsWithoutStartingAnySearch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var activityOwner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        var profiles: ProfilePrefsManager? = null
        try {
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { activityOwner = it }
            val activity = fixture.get()
            val mgr = ProfilePrefsManager(activity).also { profiles = it }
            val obdController = SettingsObdController(activity, SettingsUiStyler(activity, mgr), {}, {}).also { controller = it }
            val binding = TabConnectionsObdBinding.inflate(activity.layoutInflater)
            mgr.remove(Prefs.Key.OBD_ENABLED)
            obdController.bind(binding)
            assertFalse(binding.switchObdEnabled.isChecked)
            assertFalse(binding.btnObdSearch.isEnabled)
            assertEquals(activity.getString(R.string.settings_obd_disabled), binding.obdStatus.text.toString())
            binding.switchObdEnabled.isChecked = true
            assertTrue(mgr.getBoolean(Prefs.Key.OBD_ENABLED, false))
            assertTrue(binding.btnObdSearch.isEnabled)
            assertFalse(binding.btnObdDisconnect.isEnabled)
            obdController.pause()
            obdController.bind(binding)
            assertTrue(binding.switchObdEnabled.isChecked)
            binding.switchObdEnabled.isChecked = false
            assertFalse(mgr.getBoolean(Prefs.Key.OBD_ENABLED, true))
            assertFalse(binding.btnObdSearch.isEnabled)
            assertFalse(binding.btnObdClassic.isEnabled)
            assertFalse(binding.btnObdBle.isEnabled)
            assertFalse(binding.btnObdDisconnect.isEnabled)
            assertEquals(0, binding.obdDevices.childCount)
        } finally {
            runAll(
                { controller?.pause() },
                { profiles?.remove(Prefs.Key.OBD_ENABLED) },
                { activityOwner?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { Dispatchers.resetMain() }
            )
        }
    }

    @Test fun obdRowsUseOriginalBlackAssetOnlyInLightAndRemoveItForOtherDevices() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val row = LayoutInflater.from(context).inflate(R.layout.item_obd_device, FrameLayout(context), false) as TextView
        for ((light, expected) in listOf(true to R.drawable.obd_b, false to R.drawable.obd_w)) {
            SettingsObdController.applyObdIcon(row, true, light)
            val actual = row.compoundDrawablesRelative[0] as BitmapDrawable
            val asset = ContextCompat.getDrawable(context, expected) as BitmapDrawable
            assertTrue(actual.bitmap.sameAs(asset.bitmap))
            assertTrue(actual.bounds.width() >= (48 * context.resources.displayMetrics.density).toInt())
            assertEquals(actual.bounds.width(), actual.bounds.height())
        }
        SettingsObdController.applyObdIcon(row, false, false)
        assertNull(row.compoundDrawablesRelative[0])
        assertEquals(0, row.compoundDrawablePadding)
    }

    @Test fun controlsRemainLargeAndReadableInLightAndDarkWithLargeFonts() {
        val app = RuntimeEnvironment.getApplication()
        val config = Configuration(app.resources.configuration).apply { fontScale = 1.3f }
        val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_LauncherRuby)
        val profiles = ProfilePrefsManager(context)
        val previous = profiles.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
        var currentHost: SettingsTabHostController? = null
        try {
            for (theme in ThemeManager.themeNames) {
                profiles.putString(Prefs.Key.UI_THEME, theme)
                val styler = SettingsUiStyler(context, profiles)
                val host = SettingsTabHostController(context, profiles, styler).also { currentHost = it }
                val parent = FrameLayout(context)
                lateinit var binding: TabConnectionsObdBinding
                host.show(parent, "obd", R.layout.tab_connections_obd, onShow = {
                    binding = TabConnectionsObdBinding.bind(it)
                    styler.applySegmentOptionState(binding.btnObdBle, true)
                    null
                }, init = {})
                val row = LayoutInflater.from(context).inflate(R.layout.item_obd_device, binding.obdDevices, false) as TextView
                row.text = context.getString(R.string.settings_obd_device_row, "IOS-Vlink", "BLE", "AB:CD",
                    context.getString(R.string.settings_obd_device_candidate, "−65 dBm"))
                row.contentDescription = row.text
                SettingsObdController.applyObdIcon(row, true, theme == "Light")
                binding.obdDevices.addView(row)
                styler.applyCommonTabStyle(row)
                styler.applyLightThemeContrast(row)
                val density = context.resources.displayMetrics.density
                parent.measure(View.MeasureSpec.makeMeasureSpec((540 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.EXACTLY))
                parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
                for (button in listOf(binding.switchObdEnabled, binding.btnObdClassic, binding.btnObdBle, binding.btnObdSearch,
                    binding.btnObdDisconnect, binding.btnObdC4Fap, binding.btnObdBluetoothSettings, binding.btnObdExport, row)) {
                    assertTrue(button.height >= (64 * density).toInt())
                    assertTrue(button.width >= (64 * density).toInt())
                    assertFalse(button.includeFontPadding)
                    assertTrue(button.text.isNotBlank() && button.isFocusable && button.isClickable)
                    assertTrue("Clipped label $theme: ${button.text}",
                        button.layout.getLineBottom(button.lineCount - 1) <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
                }
                val card = binding.btnObdC4Fap.parent as View
                assertEquals(
                    "btnObdC4Fap must span card width in $theme",
                    card.width - card.paddingLeft - card.paddingRight,
                    binding.btnObdC4Fap.width
                )
                assertTrue(binding.btnObdBle.isSelected)
                val controls = SettingsControlStyler(context, profiles)
                val surface = controls.backgroundColor(binding.btnObdSearch)!!
                val background = ColorUtils.compositeColors(surface, SettingsPalettePolicy.forTheme(theme)?.backgroundPrimary ?: android.graphics.Color.BLACK)
                assertTrue("Action contrast $theme", ColorUtils.calculateContrast(binding.btnObdSearch.currentTextColor, background) >= 4.5)
                host.clear()
                currentHost = null
            }
        } finally {
            runAll(
                { currentHost?.clear() },
                { profiles.putString(Prefs.Key.UI_THEME, previous) }
            )
        }
    }

    @Test fun rememberedAdapterShowsFreshValuesOnReturnAndClearsThemOnLoss() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var owner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        var prefs: android.content.SharedPreferences? = null
        var mocked = false
        try {
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { owner = it }
            val activity = fixture.get()
            val sp = activity.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE).also { prefs = it }
            val view = TabConnectionsObdBinding.inflate(activity.layoutInflater)
            var exported = ""
            val obdController = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, { exported = it },
                StandardTestDispatcher(testScheduler)).also { controller = it }
            val samples = MutableStateFlow(ObdLiveState.unavailable)
            var collectors = 0
            val power = MutableStateFlow(McuState(powerAwake = true))
            val session = ObdDashboardSession(backgroundScope, ObdDashboardTelemetry.selectedAdapter(sp), power) { _, _ ->
                flow {
                    collectors++
                    try { emitAll(samples) } finally { collectors-- }
                }
            }
            mockkObject(ObdDashboardTelemetry, JancarMcuEventMonitor, ObdProbe)
            mocked = true
            every { JancarMcuEventMonitor.state } returns power
            every { ObdDashboardTelemetry.live(any()) } returns session
            org.robolectric.Shadows.shadowOf(activity.application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
            val bluetooth = activity.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
            org.robolectric.Shadows.shadowOf(bluetooth).setEnabled(true)
            org.robolectric.Shadows.shadowOf(bluetooth.getRemoteDevice("00:11:22:33:44:55")).setName("VLink test")
            val location = activity.getSystemService(android.location.LocationManager::class.java)
            org.robolectric.Shadows.shadowOf(location).setLocationEnabled(true)
            sp.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).apply()
            ObdDashboardTelemetry.remember(sp, ObdConnectionKind.BLE, "00:11:22:33:44:55")
            runCurrent()
            assertTrue(session.fap.publish(
                "BLE|00:11:22:33:44:55",
                power.value.powerRevision,
                C4FapResult.Success(C4FapReading(true, 226, 224, 4.045, 5, 12, 12000,
                    format = C4FapFormat.BR2_C0_FF_PROVISIONAL, additive = C4FapAdditive(914, 1020, false))),
                trace = ObdTrace().apply {
                    setEolys(C4EolysReport("9685749780", 0, ObdDtcStatus.OK,
                        ObdDtcReport("17", "601", listOf(ObdDtcCode("B1811", 0x27)), ObdDtcStatus.OK)))
                    addDtcs(listOf(
                        ObdDtcReport("17", "688", listOf(ObdDtcCode("P1435", 0x21)), ObdDtcStatus.OK),
                        ObdDtcReport("03", "7E8", emptyList(), ObdDtcStatus.OK),
                        ObdDtcReport("07", "7E8", listOf(ObdDtcCode("P0401")), ObdDtcStatus.OK),
                        ObdDtcReport("0A", null, emptyList(), ObdDtcStatus.NO_DATA)
                    ))
                }
            ))
            obdController.bind(view)
            runCurrent()
            assertTrue(view.obdC4FapReading.text.contains("226"))
            assertTrue(view.obdC4FapReading.text.contains("provisional"))
            assertTrue(view.obdC4FapReading.text.contains("914 de 1020 mL"))
            val summary = view.obdC4FapReading.text.toString()
            assertTrue(summary.contains("sin aviso de mínimo"))
            assertTrue(summary.contains("Eolys · módulo CAN 601 · 9685749780 · 0 %"))
            assertTrue(summary.contains("CAN 601 · Memoria de la bomba (17) · B1811 [0x27]"))
            assertTrue(summary.contains("CAN 688 · Memoria del motor PSA (17) · P1435 [0x21]"))
            assertTrue(summary.contains("CAN 7E8 · Confirmados (03) · sin códigos"))
            assertTrue(summary.contains("CAN 7E8 · Pendientes (07) · P0401"))
            assertTrue(summary.contains("Permanentes (0A) · sin datos"))
            view.btnObdExport.performClick()
            assertTrue(exported.contains(summary))
            assertEquals(1, collectors)
            assertTrue(view.obdStatus.text.contains("VLink test"))
            assertTrue(view.obdStatus.text.contains(activity.getString(R.string.settings_obd_transport_ble)))
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_live_unavailable)))
            assertEquals(View.GONE, view.obdLiveReading.visibility)
            power.value = power.value.copy(powerAwake = false)
            runCurrent()
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_suspended)))
            power.value = power.value.copy(powerAwake = true)
            runCurrent()
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_live_unavailable)))

            var exclusiveReads = 0
            coEvery { ObdProbe.run(any(), any(), any(), any(), false, true, any()) } coAnswers {
                assertEquals(0, collectors)
                exclusiveReads++
                lastArg<(ObdProbeResult) -> Unit>()(ObdProbeResult("ELM327", true, c4FapResult = C4FapResult.Unavailable))
            }
            for (stage in listOf(ObdLiveStage.UNAVAILABLE, ObdLiveStage.CONNECTING, ObdLiveStage.CHECKING_ECU)) {
                samples.value = ObdLiveState(stage)
                runCurrent()
                view.btnObdC4Fap.performClick()
                runCurrent()
                assertTrue(view.btnObdC4Fap.isEnabled)
                assertEquals(1, collectors)
            }
            assertEquals(3, exclusiveReads)

            samples.value = ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 0, adapterVoltage = 12.2f))
            runCurrent()
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_ecu_live)))
            assertEquals(View.VISIBLE, view.obdLiveReading.visibility)
            assertTrue(view.obdLiveReading.text.contains("0 RPM"))
            assertEquals(View.GONE, view.obdEmpty.visibility)
            assertTrue(view.obdLiveReading.text.contains(activity.getString(R.string.settings_obd_live_voltage, 12.2f)))

            view.btnObdC4Fap.performClick()
            runCurrent()
            assertEquals(1, collectors)
            val request = requireNotNull(session.fap.takeRequest("BLE|00:11:22:33:44:55", power.value.powerRevision))
            request.trace.putFapValue("22D57F", "01 20")
            request.trace.addDtcs(listOf(ObdDtcReport("03", "7E8", emptyList(), ObdDtcStatus.REJECTED)))
            assertTrue(session.fap.publish(request.adapter, request.revision, C4FapResult.Unavailable, trace = request.trace))
            request.done.complete(Result.success(Unit))
            runCurrent()
            assertTrue(view.btnObdC4Fap.isEnabled)
            assertEquals(View.VISIBLE, view.obdFapExtra.visibility)
            assertTrue(view.obdFapExtra.text.contains("Eolys (22D57F) · 01 20"))
            assertTrue(view.obdC4FapReading.text.contains("226"))
            view.btnObdExport.performClick()
            assertTrue(exported.contains("Eolys · módulo CAN 601 · sin consultar"))
            assertTrue(exported.contains("Confirmados (03) · solicitud rechazada"))
            assertTrue(exported.contains("Consulta de fallos incompleta"))
            assertFalse(exported.contains("B1811"))

            view.btnObdC4Fap.performClick()
            runCurrent()
            val failedRequest = requireNotNull(session.fap.takeRequest("BLE|00:11:22:33:44:55", power.value.powerRevision))
            failedRequest.done.complete(Result.failure(java.io.IOException("Bluetooth dropped")))
            runCurrent()
            assertEquals(activity.getString(R.string.settings_obd_failed), view.obdStatus.text.toString())
            assertEquals(3, exclusiveReads)

            samples.value = ObdLiveState(ObdLiveStage.READING_FAP)
            runCurrent()
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_c4_fap_checking)))
            assertEquals(View.GONE, view.obdLiveReading.visibility)
            assertTrue(session.fap.publish("BLE|00:11:22:33:44:55", power.value.powerRevision, C4FapResult.Unavailable))
            runCurrent()
            assertTrue(view.obdC4FapReading.text.contains(activity.getString(R.string.settings_obd_c4_fap_unavailable)))
            assertTrue(view.obdC4FapReading.text.contains("226"))

            obdController.pause()
            runCurrent()
            assertEquals(1, collectors)
            assertEquals(View.GONE, view.obdLiveReading.visibility)
            samples.value = ObdLiveState(ObdLiveStage.LIVE, ObdDashboardReading(rpm = 830))
            obdController.bind(view)
            runCurrent()
            assertEquals(1, collectors)
            assertTrue(view.obdLiveReading.text.contains("830 RPM"))

            samples.value = ObdLiveState.unavailable
            runCurrent()
            assertTrue(view.obdStatus.text.endsWith(activity.getString(R.string.settings_obd_live_unavailable)))
            assertEquals(View.GONE, view.obdLiveReading.visibility)

            view.btnObdSearch.performClick()
            runCurrent()
            assertEquals(View.VISIBLE, view.obdProgress.visibility)
            assertEquals(0, collectors)
            view.btnObdDisconnect.performClick()
            runCurrent()
            assertTrue(sp.contains(Prefs.Key.OBD_DASHBOARD_ADAPTER))
            assertEquals(1, collectors)

            view.btnObdDisconnect.performClick()
            runCurrent()
            assertEquals(0, collectors)
            assertFalse(sp.contains(Prefs.Key.OBD_DASHBOARD_ADAPTER))
            assertEquals(View.GONE, view.obdFapExtra.visibility)
            assertEquals(activity.getString(R.string.settings_obd_c4_fap_ready), view.obdC4FapReading.text.toString())
            assertEquals(View.GONE, view.obdLiveReading.visibility)
        } finally {
            runAll(
                { controller?.pause() },
                { owner?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { if (mocked) unmockkObject(ObdDashboardTelemetry, JancarMcuEventMonitor, ObdProbe) },
                {
                    prefs?.let {
                        ObdDashboardTelemetry.forget(it)
                        it.edit().remove(Prefs.Key.OBD_ENABLED).apply()
                    }
                },
                { Dispatchers.resetMain() }
            )
        }
    }

    @Test fun tabChangeCancelsOwnerAndOldCleanupCannotReleaseAReboundView() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var activityOwner: org.robolectric.android.controller.ActivityController<MapSettingsTestActivity>? = null
        var controller: SettingsObdController? = null
        var host: SettingsTabHostController? = null
        try {
            val fixture = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().also { activityOwner = it }
            val activity = fixture.get()
            val profiles = ProfilePrefsManager(activity)
            val styler = SettingsUiStyler(activity, profiles)
            val obdController = SettingsObdController(activity, styler, {}, {}).also { controller = it }
            val tabHost = SettingsTabHostController(activity, profiles, styler).also { host = it }
            val parent = FrameLayout(activity)
            lateinit var binding: TabConnectionsObdBinding
            lateinit var owner: Job
            tabHost.show(parent, "obd", R.layout.tab_connections_obd, onShow = {
                binding = TabConnectionsObdBinding.bind(it)
                obdController.bind(binding).also { owner = it }
            }, init = {})
            assertTrue(owner.isActive)
            tabHost.show(parent, "radio", R.layout.tab_general_radio, init = {})
            assertTrue(owner.isCancelled)
            runCurrent()
            assertFalse(binding.btnObdSearch.hasOnClickListeners())
            obdController.bind(binding)
            obdController.pause()
            val fresh = obdController.bind(binding)
            runCurrent()
            assertTrue(fresh.isActive)
            assertTrue(binding.btnObdSearch.hasOnClickListeners())
            assertTrue(binding.btnObdBle.isSelected)
            fixture.pause().stop().destroy()
            runCurrent()
            assertTrue(fresh.isCancelled)
            assertFalse(binding.btnObdSearch.hasOnClickListeners())
        } finally {
            runAll(
                { controller?.pause() },
                { host?.clear() },
                { activityOwner?.takeIf { !it.get().isDestroyed }?.pause()?.stop()?.destroy() },
                { runCurrent() },
                { Dispatchers.resetMain() }
            )
        }
    }
    @Test fun formatProbeResultRendersLiveMetricsAndOfflineDetailAccurately() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val online = ObdProbeResult(
            identity = "vGate iCar Pro",
            ecuConnected = true,
            metrics = com.ruben.launcherruby.hardware.obd.ObdLiveMetrics(
                voltage = 12.4f,
                rpm = 850,
                speedKmh = 0,
                coolantTempC = 82,
                engineLoadPercent = 25.0f
            )
        )
        val textOnline = controller.formatProbeResult("Adaptador OBD", online)
        assertTrue(textOnline.contains("Adaptador OBD"))
        assertTrue(textOnline.contains("vGate iCar Pro"))
        assertTrue("Must indicate ECU responded with a finite sample", textOnline.contains("ECU respondió · lectura puntual"))
        assertFalse("Must not claim ongoing active connection", textOnline.contains("ECU conectada"))
        assertTrue(textOnline.contains("12.4V"))
        assertTrue(textOnline.contains("850 RPM"))
        assertTrue(textOnline.contains("82°C"))
        assertTrue(textOnline.contains("0 km/h"))

        val offline = ObdProbeResult(
            identity = "ELM327 v1.5",
            ecuConnected = false,
            metrics = com.ruben.launcherruby.hardware.obd.ObdLiveMetrics(voltage = 12.1f),
            failureReason = com.ruben.launcherruby.hardware.obd.EcuFailureReason.NO_DATA
        )
        val textOffline = controller.formatProbeResult("Adaptador OBD", offline)
        assertTrue(textOffline.contains("ECU sin respuesta"))
        assertTrue(textOffline.contains("contacto apagado / sin datos"))
        assertTrue(textOffline.contains("12.1V"))
        }
    }

    @Test fun formatProbeResultDisplaysIncompleteQueryWhenTimeoutOccursWithPartialMetrics() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val partial = ObdProbeResult(
            identity = "vGate iCar Pro",
            ecuConnected = true,
            metrics = com.ruben.launcherruby.hardware.obd.ObdLiveMetrics(
                voltage = 12.4f,
                rpm = 850
            ),
            failureReason = com.ruben.launcherruby.hardware.obd.EcuFailureReason.TIMEOUT
        )
        val text = controller.formatProbeResult("Adaptador OBD", partial)
        assertTrue("Must indicate ECU responded with discrete sample", text.contains("ECU respondió · lectura puntual"))
        assertFalse("Must not claim ongoing active connection", text.contains("ECU conectada"))
        assertTrue("Must communicate query was incomplete / timed out", text.contains("incompleta") || text.contains("tiempo de espera"))
        assertTrue("Must display partial voltage", text.contains("12.4V"))
        assertTrue("Must display partial RPM", text.contains("850 RPM"))
        assertFalse("Must not claim unconditional success", text.endsWith("ECU respondió · lectura puntual (12.4V · 850 RPM)"))
        }
    }

    @Test fun formatProbeResultDisplaysNegativeResponseWhenEcuRejectsQuery() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val result = ObdProbeResult(
            identity = "ELM327 v1.5",
            ecuConnected = false,
            metrics = com.ruben.launcherruby.hardware.obd.ObdLiveMetrics(voltage = 12.4f),
            failureReason = com.ruben.launcherruby.hardware.obd.EcuFailureReason.NEGATIVE_RESPONSE
        )
        val text = controller.formatProbeResult("Adaptador OBD", result)
        assertTrue("Must indicate query was rejected by ECU", text.contains("consulta rechazada por la ECU"))
        assertFalse("Must not contradict by saying ECU had no response", text.contains("ECU sin respuesta"))
        assertFalse("Must not falsely claim CAN error", text.contains("error de bus CAN"))
        assertTrue(text.contains("12.4V"))
        }
    }

    @Test fun adapterPromptAfterPendingReplyReportsAnIncompleteQuery() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        for (reply in listOf("7F 01 78", "03 7F 01 78")) {
            val reason = com.ruben.launcherruby.hardware.obd.ObdHexDecoder.detectEcuFailureReason(reply)
            val result = ObdProbeResult("ELM327", ecuConnected = false, failureReason = reason)
            assertTrue(controller.formatProbeResult("OBD", result).contains("respuesta pendiente"))
        }
        }
    }

    @Test fun formatProbeResultPresentsNegativeResponse7F0112Accurately() = kotlinx.coroutines.test.runTest {
        val port = object : com.ruben.launcherruby.hardware.obd.ObdTransport {
            private val replies = ArrayDeque(listOf(
                "ATZ\rELM327 v1.5\r>",
                "OK>", "OK>", "OK>", "OK>",
                "7F 01 12>",
                "12.4V>"
            ))
            var closed = false
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) = Unit
            override suspend fun read(): ByteArray = replies.removeFirstOrNull()?.toByteArray() ?: kotlinx.coroutines.awaitCancellation()
            override fun close() { closed = true }
        }

        var result: ObdProbeResult? = null
        com.ruben.launcherruby.hardware.obd.ObdProbe.run(port, com.ruben.launcherruby.hardware.obd.ObdTrace(), queryEcu = true, onResult = { result = it })

        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals(com.ruben.launcherruby.hardware.obd.EcuFailureReason.NEGATIVE_RESPONSE, result!!.failureReason)
        assertTrue(port.closed)

        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val text = controller.formatProbeResult("Adaptador OBD", result!!)
        assertTrue("Must indicate query was rejected by ECU", text.contains("consulta rechazada por la ECU"))
        assertFalse("Must not contradict itself by saying ECU had no response", text.contains("ECU sin respuesta"))
        assertFalse("Must not claim bus CAN error", text.contains("error de bus CAN"))
        assertTrue(text.contains("12.4V"))
        }
    }

    @Test fun formatProbeResultDisplaysIncompleteQueryWhenPidQueryFailsWithCanError() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val partial = ObdProbeResult(
            identity = "ELM327 v1.5",
            ecuConnected = true,
            metrics = com.ruben.launcherruby.hardware.obd.ObdLiveMetrics(voltage = 12.5f),
            failureReason = com.ruben.launcherruby.hardware.obd.EcuFailureReason.CAN_ERROR
        )
        val text = controller.formatProbeResult("Adaptador OBD", partial)
        assertTrue("Must indicate ECU responded with discrete sample", text.contains("ECU respondió · lectura puntual"))
        assertFalse("Must not claim ongoing active connection", text.contains("ECU conectada"))
        assertTrue("Must indicate incomplete query", text.contains("consulta incompleta"))
        assertTrue("Must display failure cause", text.contains("error de bus CAN"))
        assertTrue("Must display partial voltage", text.contains("12.5V"))
        assertFalse("Must not claim unconditional success", text.endsWith("ECU respondió · lectura puntual (12.5V)"))
        }
    }

    @Test fun formatProbeResultReflectsFiniteSampleAfterTransportClosure() = kotlinx.coroutines.test.runTest {
        val port = object : com.ruben.launcherruby.hardware.obd.ObdTransport {
            private val replies = ArrayDeque(listOf(
                "ATZ\rELM327 v1.5\r>",
                "OK>", "OK>", "OK>", "OK>",
                "41 00 BE 3E B8 11>",
                "41 0C 0F A0>",
                "41 05 78>",
                "41 0D 00>",
                "41 04 80>",
                "12.5V>"
            ))
            var closed = false
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) = Unit
            override suspend fun read(): ByteArray = replies.removeFirstOrNull()?.toByteArray() ?: kotlinx.coroutines.awaitCancellation()
            override fun close() { closed = true }
        }

        var result: ObdProbeResult? = null
        com.ruben.launcherruby.hardware.obd.ObdProbe.run(port, com.ruben.launcherruby.hardware.obd.ObdTrace(), queryEcu = true, onResult = { result = it })

        assertTrue("Transport must be closed after probe finishes", port.closed)
        assertNotNull(result)
        assertTrue(result!!.ecuConnected)

        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val text = controller.formatProbeResult("Adaptador OBD", result!!)
        assertTrue("Must communicate that ECU responded with a finite sample", text.contains("ECU respondió · lectura puntual"))
        assertFalse("Must not claim ongoing active connection", text.contains("ECU conectada"))
        assertTrue(text.contains("12.5V"))
        assertTrue(text.contains("1000 RPM"))
        }
    }

    @Test fun formatProbeResultDisplaysCapabilityTimeoutWithoutClaimingAdapterFailure() = kotlinx.coroutines.test.runTest {
        val port = object : com.ruben.launcherruby.hardware.obd.ObdTransport {
            private val replies = ArrayDeque(listOf(
                "ATZ\rELM327 v1.5\r>",
                "OK>", "OK>", "OK>", "OK>"
            ))
            var closed = false
            val sent = mutableListOf<String>()
            override suspend fun connect() = Unit
            override suspend fun write(bytes: ByteArray) { sent += bytes.toString(Charsets.US_ASCII) }
            override suspend fun read(): ByteArray = replies.removeFirstOrNull()?.toByteArray() ?: kotlinx.coroutines.awaitCancellation()
            override fun close() { closed = true }
        }

        var result: ObdProbeResult? = null
        com.ruben.launcherruby.hardware.obd.ObdProbe.run(port, com.ruben.launcherruby.hardware.obd.ObdTrace(), queryEcu = true, onResult = { result = it })

        assertNotNull(result)
        assertFalse(result!!.ecuConnected)
        assertEquals(com.ruben.launcherruby.hardware.obd.EcuFailureReason.TIMEOUT, result!!.failureReason)
        assertTrue(port.closed)
        assertEquals("0100\r", port.sent.last())

        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})

        val text = controller.formatProbeResult("Adaptador OBD", result!!)
        assertFalse(text.contains("adaptador sin respuesta"))
        assertTrue("Must display timeout cause", text.contains("tiempo de espera agotado"))
        assertFalse(text.contains("ECU respondió"))
        }
    }

    @Test fun formatProbeResultDisplaysAdapterTimeoutWithoutAttributingFaultToEcu() {
        Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().use { fixture ->
        val activity = fixture.get()
        val controller = SettingsObdController(activity, SettingsUiStyler(activity, ProfilePrefsManager(activity)), {}, {})
        val result = com.ruben.launcherruby.hardware.obd.ObdProbeResult(
            identity = "ELM327 v1.5",
            ecuConnected = false,
            failureReason = com.ruben.launcherruby.hardware.obd.EcuFailureReason.ADAPTER_TIMEOUT
        )

        val text = controller.formatProbeResult("Adaptador OBD", result)
        assertTrue("Must identify adapter timeout", text.contains("adaptador sin respuesta"))
        assertFalse("Must not falsely attribute fault to ECU", text.contains("ECU sin respuesta"))
        }
    }
}
