package com.ruben.launcherruby.hardware.canbus

import android.content.Context
import android.database.Cursor
import android.net.Uri

/**
 * Snapshot pasivo de la configuración CAN seleccionada por la app OEM
 * com.can.activity. Solo consulta ContentProvider/SystemProperties: no escribe nada.
 */
data class JancarCanBoxConfig(
    val source: String = "",
    val brand: String = "",
    val model: String = "",
    val year: String = "",
    val config: String = "",
    val canbox: String = "",
    val protocol: String = "",
    val canboxId: String = "",
    val carCode: String = "",
    val subId: String = "",
    val error: String = ""
) {
    fun toDiagnosticLines(): List<String> = listOf(
        "source=${source.diagnosticValue()}",
        "brand=${brand.diagnosticValue()}",
        "model=${model.diagnosticValue()}",
        "year=${year.diagnosticValue()}",
        "config=${config.diagnosticValue()}",
        "canbox=${canbox.diagnosticValue()}",
        "protocol=${protocol.diagnosticValue()}",
        "canboxId=${canboxId.diagnosticValue()}",
        "carCode=${carCode.diagnosticValue()}",
        "subId=${subId.diagnosticValue()}",
        "error=${error.diagnosticValue()}"
    )

    private fun String.diagnosticValue(): String =
        trim().ifBlank { "--" }
}

object JancarCanBoxConfigReader {

    fun read(context: Context): JancarCanBoxConfig {
        val appContext = context.applicationContext
        val ids = CanSelectionIds.read()
        return querySelected(appContext, ids)
            ?: queryFallback(appContext)
            ?: JancarCanBoxConfig(
                source = "provider:unavailable",
                error = "no_rows_or_provider_missing"
            )
    }

    private fun querySelected(context: Context, ids: CanSelectionIds): JancarCanBoxConfig? {
        if (!ids.hasSelection()) return null
        val uri = Uri.parse("$CANBUS_URI/${ids.series}/${ids.model}/${ids.year}/${ids.config}/${ids.box}")
        return queryFirst(context, uri, "provider:canbus:selected")
    }

    private fun queryFallback(context: Context): JancarCanBoxConfig? =
        queryFirst(context, Uri.parse("$CANBUS_URI/0/0/0/0/0"), "provider:canbus:fallback")

    private fun queryFirst(context: Context, uri: Uri, source: String): JancarCanBoxConfig? =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.toCanBoxConfig(source)
            }
        }.getOrNull()

    private fun Cursor.toCanBoxConfig(source: String): JancarCanBoxConfig =
        JancarCanBoxConfig(
            source = source,
            brand = firstAvailable("autobrand_describe", "autobrand_name"),
            model = firstAvailable("model_describe"),
            year = firstAvailable("year_describe"),
            config = firstAvailable("cfg_describe"),
            canbox = firstAvailable("canbox_describe"),
            protocol = firstAvailable("canbox_file"),
            canboxId = firstAvailable("canbox_id"),
            carCode = firstAvailable("carcode"),
            subId = firstAvailable("canbox_subid")
        )

    private fun Cursor.firstAvailable(vararg columns: String): String =
        columns.firstNotNullOfOrNull { column ->
            val index = getColumnIndex(column)
            if (index < 0 || isNull(index)) null else getString(index)?.trim()?.takeIf { it.isNotBlank() }
        }.orEmpty()

    private data class CanSelectionIds(
        val box: Int,
        val config: Int,
        val year: Int,
        val model: Int,
        val series: Int
    ) {
        fun hasSelection(): Boolean =
            box > 0 && config >= 0 && year >= 0 && model >= 0 && series >= 0

        companion object {
            fun read(): CanSelectionIds = CanSelectionIds(
                box = systemPropertyInt("persist.sys.can_box"),
                config = systemPropertyInt("persist.sys.can_car_cfg"),
                year = systemPropertyInt("persist.sys.can_car_year"),
                model = systemPropertyInt("persist.sys.can_car_mode"),
                series = systemPropertyInt("persist.sys.can_car_series")
            )
        }
    }

    private fun systemPropertyInt(name: String): Int =
        runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
            method.invoke(null, name, 0) as Int
        }.getOrDefault(0)

    private const val CANBUS_URI = "content://com.autoai.canbus.provider/canbus"
}
