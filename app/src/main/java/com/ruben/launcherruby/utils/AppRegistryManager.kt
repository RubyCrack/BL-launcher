package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.models.AppInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object AppRegistryManager {

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private val scanMutex = Mutex()
    private val cacheLock = Any()

    @Volatile
    private var cachedApps: List<AppInfo>? = null

    private val _state = MutableStateFlow<List<AppInfo>?>(null)
    val state: StateFlow<List<AppInfo>?> = _state.asStateFlow()

    @Volatile
    private var dirty = true

    @Volatile
    private var receiverRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action !in PACKAGE_ACTIONS) return
            markDirty()
            context?.applicationContext?.let { prewarm(it) }
        }
    }

    fun getCachedApps(): List<AppInfo>? = _state.value ?: synchronized(cacheLock) { cachedApps }

    fun prewarm(context: Context) {
        val appContext = context.applicationContext
        ensureReceiverRegistered(appContext)
        scope.launch {
            runCatching { loadApps(appContext) }
        }
    }

    suspend fun loadApps(context: Context): List<AppInfo> {
        val appContext = context.applicationContext
        ensureReceiverRegistered(appContext)
        getCachedApps()?.takeIf { !dirty }?.let {
            _state.value = it
            return it
        }

        return scanMutex.withLock {
            getCachedApps()?.takeIf { !dirty }?.let {
                _state.value = it
                return@withLock it
            }
            val apps = withContext(DispatcherProvider.io) { scanInstalledApps(appContext) }
            synchronized(cacheLock) {
                cachedApps = apps
                dirty = false
            }
            _state.value = apps
            apps
        }
    }

    private fun markDirty() {
        synchronized(cacheLock) { dirty = true }
    }

    private fun ensureReceiverRegistered(context: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                PACKAGE_ACTIONS.forEach { addAction(it) }
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(
                context,
                packageReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    private fun scanInstalledApps(context: Context): List<AppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).toList()

        return apps.asSequence()
            .mapNotNull { resolveInfo ->
                val pkg = resolveInfo.activityInfo.packageName
                if (pkg == context.packageName) return@mapNotNull null
                val label = resolveInfo.loadLabel(pm).toString()
                AppInfo(label, pkg)
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    private val PACKAGE_ACTIONS = setOf(
        Intent.ACTION_PACKAGE_ADDED,
        Intent.ACTION_PACKAGE_REMOVED,
        Intent.ACTION_PACKAGE_REPLACED
    )
}
