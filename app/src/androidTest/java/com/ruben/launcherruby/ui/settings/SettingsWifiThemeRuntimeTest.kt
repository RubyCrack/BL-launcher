package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.animation.Animator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.wifi.ScanResult
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.adapters.WifiAdapter
import java.io.File
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsWifiThemeRuntimeTest {
    @Test fun automaticThemeUpdatesExistingWifiRowsAndSurvivesRebindingWithoutNewScan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val keys = listOf(Prefs.Key.UI_THEME, Prefs.Key.MODO_OSCURO, Prefs.Key.NOCHE_HORA_INI, Prefs.Key.NOCHE_HORA_FIN)
        val backups = listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")
            .associate { name -> context.getSharedPreferences(name, Context.MODE_PRIVATE).let { prefs ->
                prefs to keys.associateWith { prefs.all[it] }
            } }
        val profiles = ProfilePrefsManager(context)
        fun daylight() {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            profiles.putInt(Prefs.Key.NOCHE_HORA_INI, (hour + 1) % 24)
            profiles.putInt(Prefs.Key.NOCHE_HORA_FIN, (hour + 2) % 24)
        }
        try {
            profiles.putString(Prefs.Key.MODO_OSCURO, "auto")
            profiles.putString(Prefs.Key.UI_THEME, "Light")
            daylight()
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                lateinit var page: TabConnectionsWifiBinding
                lateinit var adapter: WifiAdapter
                lateinit var themes: SettingsThemeController
                var changes = 0
                val networks = listOf(wifiTestNetwork())
                scenario.onActivity { activity ->
                    page = TabConnectionsWifiBinding.inflate(activity.layoutInflater)
                    val host = activity.findViewById<FrameLayout>(R.id.contenidoSettings)
                    host.removeAllViews()
                    host.addView(page.root)
                    SettingsUiStyler(activity, profiles).applyLightThemeContrast(page.root)
                    page.listaRedes.layoutManager = LinearLayoutManager(activity)
                    val field = SettingsActivity::class.java.getDeclaredField("settingsWifiControllerDelegate").apply { isAccessible = true }
                    val controller = (field.get(activity) as Lazy<*>).value as SettingsWifiController
                    page.txtSinRedes.visibility = View.GONE
                    controller.javaClass.getDeclaredMethod("updateAdapter", List::class.java, String::class.java,
                        String::class.java, RecyclerView::class.java).apply { isAccessible = true }
                        .invoke(controller, networks, "Red de prueba", null, page.listaRedes)
                    adapter = page.listaRedes.adapter as WifiAdapter
                    adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) { changes++ }
                    })
                    themes = SettingsActivity::class.java.getDeclaredMethod("getSettingsThemeController")
                        .apply { isAccessible = true }.invoke(activity) as SettingsThemeController
                }
                instrumentation.waitForIdleSync()
                fun assertRow(theme: String, rebind: Boolean = false) {
                    val settled = CountDownLatch(1)
                    scenario.onActivity {
                        val animation = themes.javaClass.getDeclaredField("themeFade")
                            .apply { isAccessible = true }.get(themes) as? Animator
                        if (animation?.isRunning == true) animation.doOnEnd { settled.countDown() }
                        else settled.countDown()
                    }
                    assertTrue("Theme transition must finish", settled.await(3, TimeUnit.SECONDS))
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        val holder = page.listaRedes.findViewHolderForAdapterPosition(0) as WifiAdapter.VH
                        if (rebind) adapter.onBindViewHolder(holder, 0)
                        val palette = SettingsPalettePolicy.forTheme(theme)
                        assertEquals(palette?.textPrimary ?: Color.WHITE, holder.n.currentTextColor)
                        assertEquals("Wi-Fi signal must follow $theme", palette?.textSecondary ?: 0xAAFFFFFF.toInt(),
                            holder.i.imageTintList!!.defaultColor)
                        assertEquals(palette?.textPrimary ?: 0xFF4CAF50.toInt(), holder.e.currentTextColor)
                        if (palette != null) {
                            assertTrue("Connected status must remain readable across the Light gradient",
                                ColorUtils.calculateContrast(holder.e.currentTextColor, palette.backgroundSecondary) >= 4.5)
                        }
                        assertEquals(View.VISIBLE, holder.e.visibility)
                        assertEquals("Red de prueba", holder.n.text.toString())
                        assertSame(adapter, page.listaRedes.adapter)
                        val root = it.window.decorView
                        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                        try {
                            root.draw(Canvas(bitmap))
                            File(context.getExternalFilesDir(null), "wifi-theme-$theme.png").outputStream().use { out ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                assertRow("Light")
                scenario.onActivity {
                    profiles.putInt(Prefs.Key.NOCHE_HORA_INI, 0)
                    profiles.putInt(Prefs.Key.NOCHE_HORA_FIN, 0)
                    themes.refreshAutomaticTheme()
                }
                instrumentation.waitForIdleSync()
                assertRow("Dark")
                scenario.onActivity {
                    assertTrue("The existing row must be invalidated without a scan", changes > 0)
                    val before = changes
                    adapter.refreshTheme("Dark")
                    adapter.refreshTheme("Emerald Night")
                    assertEquals("Equivalent palettes must not invalidate rows", before, changes)
                    adapter.actualizar(networks, "Red de prueba")
                }
                assertRow("Dark", rebind = true)
                scenario.onActivity { daylight(); themes.refreshAutomaticTheme() }
                instrumentation.waitForIdleSync()
                assertRow("Light", rebind = true)
                scenario.onActivity {
                    val before = changes
                    themes.refreshAutomaticTheme()
                    adapter.refreshTheme("Light")
                    assertEquals("Same theme must not invalidate the rows", before, changes)
                }
            }
        } finally {
            backups.forEach { (prefs, values) -> prefs.edit().apply {
                values.forEach { (key, value) -> when (value) {
                    null -> remove(key)
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    else -> error("Unexpected preference type")
                } }
            }.commit() }
        }
    }

    @Test fun aSharedSsidAloneCannotIdentifyTheConnectedAccessPoint() {
        val networks = listOf(wifiTestNetwork(), wifiTestNetwork().apply { BSSID = "aa:00:00:00:00:02" })
        val adapter = WifiAdapter(networks, "Red de prueba") {}
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val parent = FrameLayout(android.view.ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby))
            val holder = adapter.onCreateViewHolder(parent, 0)
            fun assertConnected(index: Int?) {
                networks.indices.forEach { position ->
                    adapter.onBindViewHolder(holder, position)
                    assertEquals("Visible label at $position", index == position, holder.e.visibility == View.VISIBLE)
                    assertEquals("TalkBack at $position", index == position,
                        holder.itemView.contentDescription.contains(", conectada"))
                }
            }
            assertConnected(null)
            val changed = mutableListOf<Int>()
            adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
                    changed.addAll(positionStart until positionStart + itemCount)
                }
            })
            adapter.actualizar(networks, "Red de prueba", networks.first().BSSID)
            assertConnected(0)
            changed.clear()
            adapter.actualizar(networks, "Red de prueba", networks.last().BSSID.uppercase())
            assertEquals(listOf(0, 1), changed.sorted())
            assertConnected(1)
            adapter.actualizar(networks, "Red de prueba", "02:00:00:00:00:00")
            assertConnected(null)
            adapter.actualizar(networks, null)
            assertConnected(null)
            val quoted = wifiTestNetwork().apply { SSID = "Mi \"C4\"" }
            adapter.actualizar(listOf(quoted, wifiTestNetwork()), "\"Mi \"C4\"\"", "02:00:00:00:00:00")
            assertConnected(0)
        }
    }
}

internal fun wifiTestNetwork(): ScanResult {
    // Android 9 hides ScanResult constructors; allocate only a synthetic test record.
    val type = Class.forName("sun.misc.Unsafe")
    val unsafe = type.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    return (type.getMethod("allocateInstance", Class::class.java).invoke(unsafe, ScanResult::class.java) as ScanResult).apply {
        SSID = "Red de prueba"
        BSSID = "02:00:00:00:00:01"
        level = -55
    }
}
