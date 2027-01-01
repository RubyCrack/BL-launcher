package com.ruben.launcherruby.hardware.apps

import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object AppRegistryManager {

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)
    private val registry = AppRegistryCache()
    val state: StateFlow<List<AppInfo>?> = registry.state

    @Volatile
    private var receiverRegistered = false
    private val receiverLock = Any()
    private var registrationGap = false

    // FIX-RESCAN-DEBOUNCE: en hardware lento (eMMC AC8257), un PACKAGE_REPLACED en
    // ráfaga (p.ej. el Play Store actualizando varias apps) disparaba un scanInstalledApps
    // completo por cada broadcast. Coalescemos la ráfaga: cada broadcast marca dirty y
    // reprograma un único rescan retrasado, cancelando el anterior pendiente.
    @Volatile
    private var rescanJob: Job? = null
    private val rescanLock = Any()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action !in PACKAGE_ACTIONS) return
            if (action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            ) return
            val packageName = intent.data?.schemeSpecificPart ?: return
            AppIconCache.invalidate(packageName)
            registry.invalidate(packageName)
            val appContext = context?.applicationContext ?: return
            scheduleRefresh(appContext, RESCAN_DEBOUNCE_MS)
        }
    }

    fun getCachedApps(): List<AppInfo>? = state.value

    fun prewarm(context: Context) {
        val appContext = context.applicationContext
        ensureReceiverRegistered(appContext)
        scheduleRefresh(appContext, 0L)
    }

    private fun scheduleRefresh(appContext: Context, delayMs: Long) {
        synchronized(rescanLock) {
            rescanJob?.cancel()
            rescanJob = scope.launch {
                delay(delayMs)
                JancarMcuEventMonitor.state.first { it.powerAwake }
                loadAppsSafely(appContext)
            }
        }
    }

    private suspend fun loadAppsSafely(appContext: Context) {
        try {
            loadApps(appContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo escanear las aplicaciones", e)
        }
    }

    suspend fun loadApps(context: Context): List<AppInfo> {
        val appContext = context.applicationContext
        ensureReceiverRegistered(appContext)

        return registry.load {
            withContext(DispatcherProvider.telemetry) { scanInstalledApps(appContext) }
        }
    }

    suspend fun loadPackageApps(context: Context): List<Pair<String, String>> {
        val appContext = context.applicationContext
        val apps = loadApps(appContext)
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            withContext(DispatcherProvider.telemetry) { packageOptions(appContext, apps, coroutineContext[Job]) }
        } else {
            packageOptions(appContext, apps, currentCoroutineContext()[Job])
        }
    }

    internal fun packageOptions(context: Context, apps: List<AppInfo>, job: Job? = null): List<Pair<String, String>> =
        apps.groupBy { it.packageName }.mapNotNull { (packageName, entries) ->
            job?.ensureActive()
            val component = JancarAppCatalog.createLaunchIntent(context, packageName)?.component
                ?: return@mapNotNull null
            job?.ensureActive()
            val label = entries.firstOrNull { it.activityName == component.className }?.label
                ?: runCatching {
                    context.packageManager.getActivityInfo(component, 0).loadLabel(context.packageManager).toString()
                }.getOrNull()
                ?: return@mapNotNull null
            label to packageName
        }.sortedBy { it.first.lowercase() }

    private fun ensureReceiverRegistered(context: Context) {
        if (receiverRegistered) return
        synchronized(receiverLock) {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                PACKAGE_ACTIONS.forEach { addAction(it) }
                addDataScheme("package")
            }
            // Package broadcasts originate from system UID, which can reach unexported receivers.
            val registered = runCatching {
                ContextCompat.registerReceiver(
                    context,
                    packageReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }.onFailure { error ->
                Log.w(TAG, "No se pudo registrar packageReceiver", error)
            }.isSuccess
            // Changes can be missed until registration succeeds, including same-label icon updates.
            if (registrationGap && registered) {
                AppIconCache.trim()
                registry.invalidateAll()
            }
            registrationGap = !registered
            receiverRegistered = registered
        }
    }

    private suspend fun scanInstalledApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val scan = currentCoroutineContext()
        JancarMcuEventMonitor.state.first { it.powerAwake }
        val packages = pm.queryIntentActivities(intent, 0).asSequence()
            .filterNot { it.activityInfo.packageName == context.packageName }
            .groupBy { it.activityInfo.packageName }
        scan.ensureActive()
        val defaultActivities = if (packages.values.any { it.size > 1 }) {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapTo(hashSetOf()) { it.activityInfo.packageName to it.activityInfo.name }
        } else emptySet()

        val standardApps = packages.map { (pkg, activities) ->
            scan.ensureActive()
            val resolved = activities.singleOrNull() ?: activities.firstOrNull {
                (pkg to it.activityInfo.name) in defaultActivities
            } ?: activities.first()
            AppInfo(
                label = runCatching { resolved.loadLabel(pm).toString().trim() }
                    .getOrDefault(pkg)
                    .ifEmpty { pkg },
                packageName = pkg,
                activityName = resolved.activityInfo.name
            )
        }

        // Inyectamos las apps ocultas chinas del catálogo OEM (Radio, Bluetooth, Música, AV-IN,
        // CarPlay/Android Auto, Video, Galería, Archivos, Grabadora, Navegador, Zlink, ajustes…).
        // Sólo se añaden las que realmente resuelven a una activity exportada en esta unidad.
        val hiddenJancarApps = JancarAppCatalog.getHiddenJancarApps(context, scan[Job])

        // FIX-DRAWER-DEDUP: por (paquete, activity), no solo paquete. El HOME OEM expone varias
        // tiles del MISMO paquete (com.jancar.music → "Música" y "BT música"; com.jancar.settings →
        // varias pantallas); dedupe por paquete se quedaba con una sola y el resto "no aparecía".
        // standardApps ya colapsa a una activity por paquete, así que los extra vienen solo del
        // catálogo OEM, donde cada activity es una superficie distinta a propósito.
        val collator = java.text.Collator.getInstance(java.util.Locale.getDefault())
        return (standardApps + hiddenJancarApps)
            .distinctBy { it.packageName to it.activityName }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    private const val TAG = "AppRegistryManager"
    private const val RESCAN_DEBOUNCE_MS = 1_500L

    private val PACKAGE_ACTIONS = setOf(
        Intent.ACTION_PACKAGE_ADDED,
        Intent.ACTION_PACKAGE_REMOVED,
        Intent.ACTION_PACKAGE_REPLACED,
        // FIX-PKG-CHANGED: los ajustes de la radio OEM "activan" tiles (Ventilador, DAB…)
        // habilitando componentes deshabilitados; eso emite PACKAGE_CHANGED, no ADDED.
        // Sin esta action, la app activada no aparecía en el drawer hasta reiniciar.
        Intent.ACTION_PACKAGE_CHANGED
    )
}
