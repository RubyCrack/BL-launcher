package com.ruben.launcherruby.hardware.apps

import com.ruben.launcherruby.models.AppInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

object JancarAppCatalog {

    private const val PKG_SERVICES = "com.jancar.services"
    private const val PKG_BLUETOOTH = "com.jancar.bluetooth"
    private const val PKG_MUSIC = "com.jancar.music"
    private const val PKG_SETTINGS = "com.jancar.settings"

    data class Entry(
        val label: String,
        val packageName: String,
        val activityNames: List<String>,
        // Deep-link opcional al activity destino. Cuando != null se lanza con
        // ACTION_VIEW + este Uri (componente explícito) en vez del ACTION_MAIN/
        // CATEGORY_LAUNCHER genérico. Lo usa la app OEM del CAN (com.can.activity)
        // para abrir pantallas concretas que exponen datos que su binder sella.
        val dataUri: String? = null
    )

    val radioSettings = listOf(
        Entry("Ecualizador", "com.jancar.audiosettings", listOf("com.jancar.audiosettings.ui.activity.MainActivity")),
        Entry("Información del vehículo", "com.can.activity", listOf("com.can.ui.CanActivity")),
        Entry("Navegación predeterminada", PKG_SETTINGS, listOf("com.jancar.settings.ui.activity.NaviSettingsActivity")),
        Entry("Ajustes de cámara trasera", PKG_SETTINGS, listOf("com.jancar.settings.ui.activity.BackCarSettingActivity")),
        Entry("Botones del volante", "com.jancar.steeringwheelkeys", listOf("com.jancar.steeringwheelkeys.MainActivity")),
        // Autoarranque / whitelist del task-killer OEM (com.jancar.settings). Deep-link para que
        // el usuario añada BlackBird y sobreviva a que la unidad lo mate. Verificado en exports.
        Entry("Apps de autoarranque", PKG_SETTINGS, listOf(
            "com.jancar.settings.ui.activity.SelfStartSelectorActivity",
            "com.jancar.settings.ui.activity.WhitelistSettingsActivity"
        )),
        // Calidad de imagen (MediaTek MiraVision): brillo/contraste/saturación/nitidez del panel.
        Entry("Calidad de imagen", "com.mediatek.miravision.ui", listOf("com.mediatek.miravision.ui.MiraVisionActivity")),
        Entry("Información del sistema", "com.android.settings", listOf("com.android.settings.Settings\$DeviceInfoSettingsActivity"))
    )

    // Deep-links a pantallas concretas del CAN app OEM (com.can.activity / CanActivity).
    // CanActivity enruta por el query param `type` del Uri (verificado en los exports:
    // getQueryParameter("type") -> "MileageInfo"/"AutoSetting"). Estas pantallas muestran
    // valores que el binder ICanBus NO expone (velocidad instantánea, viaje A/B, consumo,
    // ajustes de coche PSA), así que el usuario los ve aunque el launcher no pueda leerlos.
    // No se añaden a `getHiddenJancarApps` a propósito: el drawer perdería el Uri y
    // duplicaría el mismo paquete. Sólo viven como accesos directos en Ajustes.
    private const val PKG_CAN = "com.can.activity"
    private val CAN_ACTIVITIES = listOf("com.can.ui.CanActivity")

    private val vehicleInfoShortcuts = listOf(
        Entry("Ordenador de viaje", PKG_CAN, CAN_ACTIVITIES, "VehicleState://autoAI?type=MileageInfo"),
        Entry("Ajustes del vehículo (CAN)", PKG_CAN, CAN_ACTIVITIES, "VehicleState://autoAI?type=AutoSetting")
    )

    private val frequentApps = listOf(
        Entry("Radio", "com.jancar.radio", listOf("com.jancar.radio.activity.RadioMainActivity")),
        Entry("Radio v2", "com.jancar.radio_v2", listOf("com.jancar.radio.activity.RadioMainActivity")),
        Entry(
            "Bluetooth",
            PKG_BLUETOOTH,
            listOf("com.jancar.bt.ui.MainActivity", "com.jancar.bluetooth.ui.MainActivity", "com.jancar.bluetooth.ui.activity.BtMainActivity")
        ),
        Entry("Música Bluetooth", PKG_MUSIC, listOf("com.jancar.music.activity.BTMusicActivity", "com.jancar.music.activity.MainActivity")),
        // Tile "Música" (reproductor local) del HOME OEM: misma app que BT música pero otra
        // activity. Candidatos sin verificar en exports; resolveComponent solo inyecta la que
        // exista y esté exportada (riesgo cero). Si ambas entradas resuelven a la misma activity,
        // el drawer las colapsa por (paquete, activity).
        Entry("Música", PKG_MUSIC, listOf(
            "com.jancar.music.activity.MainActivity",
            "com.jancar.music.activity.LocalMusicActivity",
            "com.jancar.music.ui.activity.MusicMainActivity"
        )),
        // Tile "Configuraciones" (ajustes Jancar del vehículo/radio, distinto de com.android.settings).
        Entry("Configuraciones", PKG_SETTINGS, listOf(
            "com.jancar.settings.ui.activity.MainActivity",
            "com.jancar.settings.ui.activity.SettingsMainActivity",
            "com.jancar.settings.MainActivity"
        )),
        Entry("AV-IN", "com.jancar.avin", listOf("com.jancar.avin.MainActivity", "com.jancar.avin.ui.activity.AVInputActivity")),
        Entry("CarPlay", "com.autochips.carplayapp", listOf("com.autochips.carplayapp.CarPlayActivity")),
        Entry("Android Auto", "com.google.android.projection.sink", listOf("com.google.android.projection.sink.ui.AndroidAutoActivity")),
        Entry("Video", "com.jancar.video", listOf("com.jancar.video.ui.activity.VideoListActivity")),
        // Apps ocultas adicionales confirmadas en los exports del HOME OEM (com.android.launcher3):
        // el launcher chino las lanzaba por ComponentName explícito y NO declaran CATEGORY_LAUNCHER,
        // así que no salían en queryIntentActivities. Cada activity está verificada contra los exports.
        Entry("Galería", "com.jancar.gallery", listOf("com.jancar.gallery.ui.activity.GalleryListActivity")),
        Entry("Archivos", "com.mediatek.filemanager", listOf("com.mediatek.filemanager.FileManagerOperationActivity")),
        Entry("Grabadora", "com.android.soundrecorder", listOf("com.android.soundrecorder.SoundRecorder")),
        Entry("Navegador", "com.android.browser", listOf("com.android.browser.BrowserActivity")),
        // Zlink (CarPlay/Android Auto inalámbrico): los exports sólo exponen sus broadcasts de power
        // (com.zjinnova.zlink.action.POWER_ON/OFF), NO su activity de entrada. Estos nombres son
        // candidatos SIN verificar; resolveComponent sólo inyecta el que exista y esté exportado, así
        // que un nombre erróneo simplemente no aparece (riesgo cero). Confirmar en la unidad con
        // `adb shell dumpsys package com.zjinnova.zlink` y dejar el activity real.
        Entry("Zlink", "com.zjinnova.zlink", listOf(
            "com.zjinnova.zlink.MainActivity",
            "com.zjinnova.zlink.ZlinkActivity",
            "com.zjinnova.zlink.activity.MainActivity"
        )),
        // Tiles de las páginas 2-3 del HOME OEM (fotos 2026-07-05). Verificadas en el export
        // del launcher chino: com.jancar.manual_com.jancar.manual.MainActivity (componente
        // explícito) y com.jancar.dabpro.MainActivity. FMTxEMActivity existe en el export de
        // MediaTek; si no está exportada, resolveComponent la descarta sola.
        Entry("Manual", "com.jancar.manual", listOf("com.jancar.manual.MainActivity")),
        Entry("DAB+", "com.jancar.dabpro", listOf("com.jancar.dabpro.MainActivity")),
        Entry("DAB+ Player", "com.ex.dabplayer.pad", listOf(
            "com.ex.dabplayer.pad.MainActivity",
            "com.ex.dabplayer.pad.activity.MainActivity"
        )),
        Entry("FM Transmitter", "com.mediatek.FMTransmitter", listOf(
            "com.mediatek.FMTransmitter.FMTxEMActivity"
        )),
        // FM transmitter real de esta unidad (verificado en exports): com.jancar.fmtransmit,
        // MainActivity con CATEGORY_LAUNCHER. El entry MediaTek de arriba queda como fallback
        // para otras unidades; resolveComponent sólo inyecta el paquete que exista.
        Entry("Transmisor FM", "com.jancar.fmtransmit", listOf("com.jancar.fmtransmit.MainActivity")),
        // Cámara DVR/dashcam (com.jancar.hd2cam) y phone-link inalámbrico CarbitLink
        // (net.easyconn). Sólo aparecen si están instalados; resolveComponent los filtra.
        Entry("DVR", "com.jancar.hd2cam", listOf("com.jancar.hd2cam.MainActivity")),
        Entry("CarbitLink", "net.easyconn", listOf("net.easyconn.ui.Jac04MainActivity"))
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
        PKG_BLUETOOTH,
        PKG_MUSIC
    )

    // Paquetes que publican la MediaSession "proxy" del head unit cuando suena una fuente
    // de audio nativa (radio/BT/AVIN). La radio FM (com.jancar.radio) NO publica sesión propia:
    // el audio se surfacea por el IVI MediaService (com.jancar.services, tag
    // "SecondaryJanCarMediaSession") o por com.jancar.bluetooth / com.jancar.music. Por eso el
    // widget mostraba "JANCAR IVI Services" o "Bluetooth" en vez de "Radio". El discriminador
    // determinista de qué suena realmente es IMedia.getActiveMedia() (JancarMediaSourceClient).
    private val oemProxySourcePackages = setOf(
        PKG_SERVICES,
        PKG_BLUETOOTH,
        PKG_MUSIC
    )

    val memoryProtectedPackages: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildSet {
            addAll(nativeRadioPackages)
            addAll(nativeBluetoothSourcePackages)
            addAll(oemProxySourcePackages)
            add(PKG_CAN)
            add("com.autochips.carplayapp")
            add("com.google.android.projection.sink")
            add("com.zjinnova.zlink")
            add("net.easyconn")
        }
    }

    fun availableRadioSettings(context: Context): List<Entry> {
        val fallbacks = mutableMapOf<String, ComponentName?>()
        return (radioSettings + vehicleInfoShortcuts).filter { resolveComponent(context, it, fallbacks) != null }
    }

    fun isLaunchable(context: Context, packageName: String): Boolean =
        createLaunchIntent(context, packageName) != null

    fun createLaunchIntent(context: Context, packageName: String): Intent? {
        val component = frequentApps.asSequence()
            .filter { it.packageName == packageName }
            .mapNotNull { resolveExplicitComponent(context, it) }
            .firstOrNull()
        return if (component != null) {
            explicitLaunchIntent(component)
        } else {
            packageLaunchIntent(context, packageName)
        }
    }

    private fun packageLaunchIntent(context: Context, packageName: String): Intent? {
        if (packageName.isBlank()) return null
        return try {
            context.packageManager.getLaunchIntentForPackage(packageName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
    }

    fun isNativeRadioPackage(packageName: String?): Boolean =
        packageName in nativeRadioPackages

    fun isNativeBluetoothSourcePackage(packageName: String?): Boolean =
        packageName in nativeBluetoothSourcePackages

    fun isOemProxySourcePackage(packageName: String?): Boolean =
        packageName in oemProxySourcePackages

    fun preferredNativeRadioPackage(context: Context): String? =
        nativeRadioPackages.firstOrNull { isLaunchable(context, it) }

    fun createLaunchIntent(context: Context, entry: Entry): Intent? =
        resolveComponent(context, entry)?.let { component -> buildEntryLaunchIntent(component, entry) }

    private fun buildEntryLaunchIntent(component: ComponentName, entry: Entry): Intent =
        if (entry.dataUri != null) {
            // Componente explícito + Uri: CanActivity lee getIntent().getData() y enruta
            // por ?type=. Al ser explícito, la action no participa en la resolución.
            Intent(Intent.ACTION_VIEW).apply {
                this.component = component
                data = Uri.parse(entry.dataUri)
            }
        } else {
            explicitLaunchIntent(component)
        }

    fun launch(context: Context, packageName: String, extraFlags: Int = 0): Boolean =
        startResolvedIntent(context, createLaunchIntent(context, packageName), extraFlags)

    fun launch(context: Context, entry: Entry): Boolean =
        startResolvedIntent(context, createLaunchIntent(context, entry))

    private fun startResolvedIntent(context: Context, intent: Intent?, extraFlags: Int = 0): Boolean {
        if (intent == null) return false
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (extraFlags != 0) intent.addFlags(extraFlags)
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

    private fun resolveExplicitComponent(context: Context, entry: Entry): ComponentName? {
        val pm = context.packageManager
        return entry.activityNames.asSequence()
            .map { ComponentName(entry.packageName, it) }
            .firstOrNull { component -> isExportedActivity(pm, component) }
    }

    private fun resolveComponent(
        context: Context,
        entry: Entry,
        fallbacks: MutableMap<String, ComponentName?>? = null
    ): ComponentName? {
        resolveExplicitComponent(context, entry)?.let { return it }
        // Only the explicit CAN activity understands the vehicle shortcut URI.
        if (entry.dataUri != null) return null
        val pkg = entry.packageName
        if (fallbacks != null && pkg in fallbacks) return fallbacks[pkg]
        return packageLaunchIntent(context, pkg)?.component.also { fallbacks?.put(pkg, it) }
    }

    private fun isExportedActivity(pm: PackageManager, component: ComponentName): Boolean =
        runCatching {
            pm.getActivityInfo(component, 0).exported
        }.getOrDefault(false)

    @JvmOverloads
    fun getHiddenJancarApps(context: Context, job: Job? = null): List<AppInfo> {
        val allHidden = frequentApps + radioSettings
        val fallbacks = mutableMapOf<String, ComponentName?>()
        return allHidden.mapNotNull { entry ->
            job?.ensureActive()
            resolveComponent(context, entry, fallbacks)?.let { component ->
                AppInfo(
                    label = entry.label,
                    packageName = component.packageName,
                    activityName = component.className
                )
            }
        }
    }
}
