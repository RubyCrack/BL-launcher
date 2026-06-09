package com.ruben.launcherruby.hardware.apps

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

object JancarAppCatalog {

    data class Entry(
        val label: String,
        val packageName: String,
        val activityNames: List<String>
    )

    val radioSettings = listOf(
        Entry("Ecualizador", "com.jancar.audiosettings", listOf("com.jancar.audiosettings.ui.activity.MainActivity")),
        Entry("Información del vehículo", "com.can.activity", listOf("com.can.ui.CanActivity")),
        Entry("Navegación predeterminada", "com.jancar.settings", listOf("com.jancar.settings.ui.activity.NaviSettingsActivity")),
        Entry("Ajustes de cámara trasera", "com.jancar.settings", listOf("com.jancar.settings.ui.activity.BackCarSettingActivity")),
        Entry("Botones del volante", "com.jancar.steeringwheelkeys", listOf("com.jancar.steeringwheelkeys.MainActivity")),
        Entry("Información del sistema", "com.android.settings", listOf("com.android.settings.Settings\$DeviceInfoSettingsActivity"))
    )

    private val frequentApps = listOf(
        Entry("Radio", "com.jancar.radio", listOf("com.jancar.radio.activity.RadioMainActivity")),
        Entry("Radio v2", "com.jancar.radio_v2", listOf("com.jancar.radio.activity.RadioMainActivity")),
        Entry(
            "Bluetooth",
            "com.jancar.bluetooth",
            listOf("com.jancar.bt.ui.MainActivity", "com.jancar.bluetooth.ui.MainActivity", "com.jancar.bluetooth.ui.activity.BtMainActivity")
        ),
        Entry("Música Bluetooth", "com.jancar.music", listOf("com.jancar.music.activity.BTMusicActivity", "com.jancar.music.activity.MainActivity")),
        Entry("AV-IN", "com.jancar.avin", listOf("com.jancar.avin.MainActivity", "com.jancar.avin.ui.activity.AVInputActivity")),
        Entry("CarPlay", "com.autochips.carplayapp", listOf("com.autochips.carplayapp.CarPlayActivity")),
        Entry("Android Auto", "com.google.android.projection.sink", listOf("com.google.android.projection.sink.ui.AndroidAutoActivity")),
        Entry("Video", "com.jancar.video", listOf("com.jancar.video.ui.activity.VideoListActivity"))
    )

    private val nativeRadioPackages = listOf(
        "com.jancar.radio",
        "com.jancar.radio_v2",
        "com.android.car.radio",
        "com.xyauto.radio",
        "com.radio.fmradio",
        "com.android.fmradio"
    )

    private val nativeBluetoothSourcePackages = setOf(
        "com.jancar.bluetooth",
        "com.jancar.music"
    )

    fun availableRadioSettings(context: Context): List<Entry> =
        radioSettings.filter { resolveComponent(context, it) != null }

    fun isLaunchable(context: Context, packageName: String): Boolean =
        createLaunchIntent(context, packageName) != null

    fun createLaunchIntent(context: Context, packageName: String): Intent? {
        val knownEntry = frequentApps.firstOrNull { it.packageName == packageName }
        val component = knownEntry?.let { resolveComponent(context, it) }
        return if (component != null) {
            explicitLaunchIntent(component)
        } else {
            context.packageManager.getLaunchIntentForPackage(packageName)
        }
    }

    fun isNativeRadioPackage(packageName: String?): Boolean =
        packageName in nativeRadioPackages

    fun isNativeBluetoothSourcePackage(packageName: String?): Boolean =
        packageName in nativeBluetoothSourcePackages

    fun preferredNativeRadioPackage(context: Context): String? =
        nativeRadioPackages.firstOrNull { isLaunchable(context, it) }

    fun createLaunchIntent(context: Context, entry: Entry): Intent? =
        resolveComponent(context, entry)?.let(::explicitLaunchIntent)

    fun launch(context: Context, packageName: String, extraFlags: Int = 0): Boolean {
        val intent = createLaunchIntent(context, packageName) ?: return false
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (extraFlags != 0) intent.addFlags(extraFlags)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launch(context: Context, entry: Entry): Boolean {
        val intent = createLaunchIntent(context, entry) ?: return false
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun explicitLaunchIntent(component: ComponentName): Intent =
        Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            this.component = component
        }

    private fun resolveComponent(context: Context, entry: Entry): ComponentName? {
        val pm = context.packageManager
        return entry.activityNames.asSequence()
            .map { ComponentName(entry.packageName, it) }
            .firstOrNull { component -> isExportedActivity(pm, component) }
    }

    private fun isExportedActivity(pm: PackageManager, component: ComponentName): Boolean =
        runCatching {
            pm.getActivityInfo(component, 0).exported
        }.getOrDefault(false)

    fun getHiddenJancarApps(context: Context): List<com.ruben.launcherruby.models.AppInfo> {
        val allHidden = frequentApps + radioSettings
        return allHidden.mapNotNull { entry ->
            resolveComponent(context, entry)?.let { component ->
                com.ruben.launcherruby.models.AppInfo(
                    label = entry.label,
                    packageName = component.packageName,
                    activityName = component.className
                )
            }
        }
    }
}
