package com.ruben.launcherruby.hardware.canbus.client

import android.content.Context
import android.content.res.Resources
import android.os.Parcel
import com.ruben.launcherruby.hardware.canbus.diagnostics.AlarmDiagnosticEntry
import com.ruben.launcherruby.hardware.canbus.diagnostics.AlarmDiagnosticGroup
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanCallbackCounter
import com.ruben.launcherruby.hardware.canbus.diagnostics.isValidAlarmEntryCount
import com.ruben.launcherruby.hardware.canbus.diagnostics.isValidAlarmGroupCount
import com.ruben.launcherruby.hardware.canbus.diagnostics.toAlertLog
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Decodes PSA alarm parcels and resolves localized OEM strings with locale-aware caching. */
internal class JancarCanAlarmDecoder(
    private val loadResources: (Context) -> Resources = { ctx ->
        ctx.packageManager.getResourcesForApplication(CAN_PACKAGE)
    },
    private val emitAlert: (String) -> Unit = CanBusDiagnosticLogger::log
) {
    private val cacheLock = Any()
    private val resourceCache = ConcurrentHashMap<Int, String>()
    private val lastDiagnostic = AtomicReference<String?>(null)
    @Volatile private var cachedResources: Resources? = null
    @Volatile private var cachedLocaleTag: String? = null

    fun reset() {
        lastDiagnostic.set(null)
    }

    fun decodeAndLog(
        parcel: Parcel,
        counter: CanCallbackCounter,
        appContext: () -> Context?,
        isStillCurrent: () -> Boolean,
        logDecodeError: (String, Throwable) -> Unit
    ) {
        runCatching {
            val groupCount = parcel.readRequiredInt()
            require(isValidAlarmGroupCount(groupCount)) { "invalid group count=$groupCount" }
            val groups = buildList(groupCount) {
                repeat(groupCount) {
                    val present = parcel.readRequiredInt()
                    if (present != 0) add(parcel.readAlarmGroup(appContext))
                }
            }
            val diagnostic = groups.toAlertLog().orEmpty()
            if (!isStillCurrent()) return
            counter.decoded()
            if (lastDiagnostic.getAndSet(diagnostic) == diagnostic) return
            val event = if (diagnostic.isBlank()) "state=clear" else diagnostic
            emitAlert("PSA_ALERTS $event")
        }.onFailure { error ->
            if (!isStillCurrent()) return
            counter.invalid()
            logDecodeError("ALARM", error)
        }
    }

    private fun Parcel.readAlarmGroup(appContext: () -> Context?): AlarmDiagnosticGroup {
        val groupId = readRequiredInt()
        val entryCount = readRequiredInt()
        require(isValidAlarmEntryCount(entryCount)) {
            "invalid entry count=$entryCount group=$groupId"
        }
        val entries = buildList(entryCount) {
            repeat(entryCount) {
                readRequiredString() // Parcelable class name
                val fontType = readRequiredInt()
                val resourceId = readRequiredInt()
                val literal = readNullableString()
                val text = literal?.takeIf { it.isNotBlank() }
                    ?: resolveAlarmResource(resourceId, appContext)
                add(AlarmDiagnosticEntry(title = fontType == ALARM_FONT_TITLE, text = text))
            }
        }
        return AlarmDiagnosticGroup(groupId = groupId, entries = entries)
    }

    private fun resolveAlarmResource(resourceId: Int, appContext: () -> Context?): String {
        if (resourceId == 0) return "--"
        val currentLocale = Locale.getDefault().toLanguageTag()
        synchronized(cacheLock) {
            if (cachedLocaleTag != currentLocale) {
                cachedResources = null
                resourceCache.clear()
                cachedLocaleTag = currentLocale
            }
        }
        resourceCache[resourceId]?.let { return it }
        val resolved = runCatching {
            val resources = synchronized(cacheLock) {
                if (cachedLocaleTag != currentLocale) {
                    cachedResources = null
                    resourceCache.clear()
                    cachedLocaleTag = currentLocale
                }
                cachedResources ?: run {
                    val context = requireNotNull(appContext()) { "application context unavailable" }
                    loadResources(context).also { cachedResources = it }
                }
            }
            resources.getString(resourceId).replace('\n', ' ').replace('\r', ' ')
        }.getOrNull()
        if (resolved != null) {
            synchronized(cacheLock) {
                if (cachedLocaleTag == currentLocale && resourceCache.size < MAX_ALARM_RESOURCE_CACHE) {
                    resourceCache.putIfAbsent(resourceId, resolved)
                }
            }
            return resolved
        }
        return "0x${resourceId.toUInt().toString(16)}"
    }

    private companion object {
        const val CAN_PACKAGE = "com.can.activity"
        const val ALARM_FONT_TITLE = 0
        const val MAX_ALARM_RESOURCE_CACHE = 256
    }
}
