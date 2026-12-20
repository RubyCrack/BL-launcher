package com.ruben.launcherruby.hardware.canbus

import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.lang.reflect.Method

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
    val error: String = "",
    internal val psaRaiseProfileFromSelection: Boolean = false
) {
    fun isPsaC4LRaise20102012(): Boolean =
        brand.equals("Citroen", ignoreCase = true) &&
            model.equals("C4L", ignoreCase = true) &&
            year.filter(Char::isDigit) == "20102012" &&
            canbox.equals("Raise", ignoreCase = true)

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
        "psaRaiseProfileFromSelection=$psaRaiseProfileFromSelection",
        "error=${error.diagnosticValue()}"
    )

    private fun String.diagnosticValue(): String =
        trim().ifBlank { "--" }
}

object JancarCanBoxConfigReader {

    private sealed interface QueryOutcome {
        data class Found(val config: JancarCanBoxConfig) : QueryOutcome
        data class Empty(val reason: String) : QueryOutcome
    }

    private val systemPropertiesGetIntMethod: Method? by lazy {
        runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
        }.getOrNull()
    }

    fun read(context: Context): JancarCanBoxConfig =
        read(context, ::systemPropertyIntOrNull)

    internal fun read(
        context: Context,
        readPropertyInt: (String) -> Int?
    ): JancarCanBoxConfig {
        val appContext = context.applicationContext ?: context
        val ids = CanSelectionIds.read(readPropertyInt)
        val selected = if (ids.hasSelection()) {
            val uri = Uri.parse("$CANBUS_URI/${ids.series}/${ids.model}/${ids.year}/${ids.config}/${ids.box}")
            queryFirst(appContext, uri, "provider:canbus:selected")
        } else {
            null
        }
        if (selected is QueryOutcome.Found) return selected.config

        val fallback = queryFirst(appContext, Uri.parse("$CANBUS_URI/0/0/0/0/0"), "provider:canbus:fallback")
        if (fallback is QueryOutcome.Found) {
            return if (ids.hadReflectionError) fallback.config.copy(error = ERROR_REFLECTION) else fallback.config
        }

        val error = when {
            selected is QueryOutcome.Empty && selected.reason == ERROR_PROVIDER_SECURITY -> ERROR_PROVIDER_SECURITY
            fallback is QueryOutcome.Empty && fallback.reason != ERROR_NO_ROWS -> fallback.reason
            ids.hadReflectionError -> ERROR_REFLECTION
            fallback is QueryOutcome.Empty -> fallback.reason
            else -> ERROR_NO_ROWS
        }
        return JancarCanBoxConfig(
            source = "provider:unavailable",
            error = error,
            // CAN 4025 omits this profile from the provider database while it remains selectable.
            psaRaiseProfileFromSelection = ids.series == 13 && ids.model == 5 &&
                ids.year == 1 && ids.config == 1 && ids.box == 1
        )
    }

    private fun queryFirst(context: Context, uri: Uri, source: String): QueryOutcome =
        try {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
                ?: return QueryOutcome.Empty(ERROR_PROVIDER_MISSING)
            cursor.use {
                if (!it.moveToFirst()) QueryOutcome.Empty(ERROR_NO_ROWS)
                else QueryOutcome.Found(it.toCanBoxConfig(source))
            }
        } catch (_: SecurityException) {
            QueryOutcome.Empty(ERROR_PROVIDER_SECURITY)
        } catch (_: Exception) {
            QueryOutcome.Empty(ERROR_PROVIDER_QUERY)
        }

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
        val series: Int,
        val hadReflectionError: Boolean
    ) {
        fun hasSelection(): Boolean =
            box > 0 && config >= 0 && year >= 0 && model >= 0 && series >= 0

        companion object {
            fun read(readPropertyInt: (String) -> Int?): CanSelectionIds {
                val box = readPropertyInt("persist.sys.can_box")
                val config = readPropertyInt("persist.sys.can_car_cfg")
                val year = readPropertyInt("persist.sys.can_car_year")
                val model = readPropertyInt("persist.sys.can_car_mode")
                val series = readPropertyInt("persist.sys.can_car_series")
                val hadError = box == null || config == null || year == null || model == null || series == null
                return CanSelectionIds(
                    box = box ?: 0,
                    config = config ?: 0,
                    year = year ?: 0,
                    model = model ?: 0,
                    series = series ?: 0,
                    hadReflectionError = hadError
                )
            }
        }
    }

    private fun systemPropertyIntOrNull(name: String): Int? =
        runCatching {
            val method = systemPropertiesGetIntMethod ?: return null
            method.invoke(null, name, 0) as? Int
        }.getOrNull()

    private const val CANBUS_URI = "content://com.autoai.canbus.provider/canbus"
    internal const val ERROR_REFLECTION = "reflection_error"
    internal const val ERROR_PROVIDER_SECURITY = "provider_security_error"
    internal const val ERROR_PROVIDER_QUERY = "provider_query_error"
    internal const val ERROR_NO_ROWS = "no_rows"
    internal const val ERROR_PROVIDER_MISSING = "provider_missing"
}
