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

/** Decodes PSA alarm parcels and resolves localized OEM strings with locale-aware caching. */
internal class JancarCanAlarmDecoder(
    private val loadResources: (Context) -> Resources = { ctx ->
        ctx.packageManager.getResourcesForApplication(CAN_PACKAGE)
    },
    private val emitAlert: (String, Long?) -> Boolean = { event, token ->
        CanBusDiagnosticLogger.log(event, token)
    }
) {
    private val cacheLock = Any()
    private val diagnosticLock = Any()
    private val resourceCache = HashMap<Int, String>()
    private var lastDiagnostic: Pair<Long?, String>? = null
    private var cachedResources: Resources? = null
    private var cachedLocaleTag: String? = null

    fun decodeAndLog(
        parcel: Parcel,
        counter: CanCallbackCounter,
        appContext: Context?,
        isStillCurrent: () -> Boolean,
        logDecodeError: (Throwable) -> Unit,
        sessionToken: Long? = null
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
            counter.decoded()
            val event = if (diagnostic.isBlank()) "state=clear" else diagnostic
            synchronized(diagnosticLock) {
                if (!isStillCurrent()) return
                val current = sessionToken to diagnostic
                if (lastDiagnostic == current) return
                if (emitAlert("PSA_ALERTS $event", sessionToken)) lastDiagnostic = current
            }
        }.onFailure { error ->
            counter.invalid()
            if (isStillCurrent()) logDecodeError(error)
        }
    }

    private fun Parcel.readAlarmGroup(appContext: Context?): AlarmDiagnosticGroup {
        val groupId = readRequiredInt()
        val entryCount = readRequiredInt()
        require(isValidAlarmEntryCount(entryCount)) {
            "invalid entry count=$entryCount group=$groupId"
        }
        val entries = buildList(entryCount) {
            repeat(entryCount) {
                readNullableString() ?: return@repeat // Null Parcelable slot in OEM alarm parcel.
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

    private fun resolveAlarmResource(resourceId: Int, appContext: Context?): String {
        if (resourceId == 0) return "--"
        val (currentLocale, existingResources) = synchronized(cacheLock) {
            val locale = Locale.getDefault().toLanguageTag()
            if (cachedLocaleTag != locale) {
                cachedResources = null
                resourceCache.clear()
                cachedLocaleTag = locale
            }
            resourceCache[resourceId]?.let { return it }
            locale to cachedResources
        }
        var loadedResources: Resources? = null
        val resolved = runCatching {
            val resources = existingResources ?: run {
                val context = requireNotNull(appContext) { "application context unavailable" }
                loadResources(context).also { loadedResources = it }
            }
            resources.getString(resourceId).replace('\n', ' ').replace('\r', ' ')
        }.getOrNull()
        synchronized(cacheLock) {
            if (Locale.getDefault().toLanguageTag() == currentLocale) {
                if (cachedLocaleTag != currentLocale) {
                    cachedResources = null
                    resourceCache.clear()
                    cachedLocaleTag = currentLocale
                }
                if (cachedResources == null && loadedResources != null) {
                    cachedResources = loadedResources
                }
                if (resolved != null && resourceCache.size < MAX_ALARM_RESOURCE_CACHE) {
                    resourceCache.putIfAbsent(resourceId, resolved)
                }
            }
        }
        return resolved ?: "0x${resourceId.toUInt().toString(16)}"
    }

    private companion object {
        const val CAN_PACKAGE = "com.can.activity"
        const val ALARM_FONT_TITLE = 0
        const val MAX_ALARM_RESOURCE_CACHE = 256
    }
}
