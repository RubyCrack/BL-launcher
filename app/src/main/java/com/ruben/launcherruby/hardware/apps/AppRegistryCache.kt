package com.ruben.launcherruby.hardware.apps

import com.ruben.launcherruby.models.AppInfo
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AppRegistryCache {
    private val lock = Any()
    private val scanMutex = Mutex()
    private val mutableState = MutableStateFlow<List<AppInfo>?>(null)
    val state = mutableState.asStateFlow()
    private var revision = 0L
    private var loadedRevision = -1L
    private val packageRevisions = mutableMapOf<String, Long>()

    fun invalidate(packageName: String) = synchronized(lock) {
        packageRevisions[packageName] = ++revision
    }

    fun invalidateAll() = synchronized(lock) {
        revision++
        mutableState.value?.forEach { packageRevisions[it.packageName] = revision }
    }

    suspend fun load(scan: suspend () -> List<AppInfo>): List<AppInfo> = scanMutex.withLock {
        var result: List<AppInfo>?
        do {
            val scanRevision = synchronized(lock) {
                mutableState.value?.takeIf { loadedRevision == revision }?.let { return@withLock it }
                revision
            }
            val apps = scan()
            currentCoroutineContext().ensureActive()
            result = synchronized(lock) {
                // A package broadcast during discovery must not be marked as already scanned.
                if (scanRevision != revision) null else {
                    val updated = apps.map { it.copy(iconRevision = packageRevisions[it.packageName] ?: 0L) }
                    packageRevisions.keys.retainAll(updated.mapTo(hashSetOf()) { it.packageName })
                    loadedRevision = scanRevision
                    mutableState.value = updated
                    updated
                }
            }
        } while (result == null)
        result
    }
}
