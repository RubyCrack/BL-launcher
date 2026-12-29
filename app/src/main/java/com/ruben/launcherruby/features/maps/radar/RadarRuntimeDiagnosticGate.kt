package com.ruben.launcherruby.features.maps.radar

/** Emits deduplicated radar state only while the caller's diagnostic session is active. */
internal class RadarRuntimeDiagnosticGate(
    private val isActive: () -> Boolean,
    private val sessionToken: () -> Long = { 0L },
    private val emit: (String) -> Unit,
) {
    private var lastSignature: String? = null

    fun onPositionQuality(usable: Boolean) {
        if (isActive()) emit(if (usable) "RADAR_GPS_RECOVERED" else "RADAR_GPS_DEGRADED")
    }

    fun onSnapshot(snapshot: RadarRuntimeSnapshot) {
        if (!isActive()) {
            lastSignature = null
            return
        }
        val errorCategory = errorCategory(snapshot.lastErrorCode)
        val selection = snapshot.selection
        val range = selection?.proximity?.name ?: "NONE"
        val signature = listOf(
            sessionToken().toString(),
            snapshot.status.name,
            snapshot.source.name,
            snapshot.records.size.toString(),
            selection?.record?.id.toString(),
            selection?.ahead.toString(),
            range,
            errorCategory,
        ).joinToString("|")
        if (signature == lastSignature) return
        lastSignature = signature
        emit(
            "RADAR_RUNTIME status=${snapshot.status.name} source=${snapshot.source.name} " +
                "records=${snapshot.records.size} selected=${snapshot.selection != null} " +
                "error=$errorCategory ahead=${selection?.ahead == true} range=$range"
        )
    }

    fun reset() {
        lastSignature = null
    }

    private fun errorCategory(errorCode: String?): String = when {
        errorCode == null -> "none"
        errorCode.startsWith("network_") -> "network"
        errorCode.startsWith("http_") -> "http"
        errorCode.startsWith("parse_") -> "parse"
        errorCode == "empty_body" -> "empty_body"
        else -> "other"
    }

    companion object {
        fun disabled(): RadarRuntimeDiagnosticGate = RadarRuntimeDiagnosticGate(
            isActive = { false },
            sessionToken = { 0L },
            emit = {},
        )
    }
}
