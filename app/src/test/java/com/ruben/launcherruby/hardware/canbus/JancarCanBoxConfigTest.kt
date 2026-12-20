package com.ruben.launcherruby.hardware.canbus

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import com.ruben.launcherruby.hardware.canbus.diagnostics.PsaHvacSetpointCalibration
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionPolicy
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarCanBoxConfigTest {

    @Test fun diagnosticLines_incluyeCamposDisponiblesYMarcaAusentes() {
        val config = JancarCanBoxConfig(
            source = "provider:canbox",
            brand = "Citroen",
            model = "C4",
            year = "",
            canbox = "Raise",
            protocol = "RZC",
            carCode = "123",
            subId = ""
        )

        assertEquals(
            listOf(
                "source=provider:canbox",
                "brand=Citroen",
                "model=C4",
                "year=--",
                "config=--",
                "canbox=Raise",
                "protocol=RZC",
                "canboxId=--",
                "carCode=123",
                "subId=--",
                "psaRaiseProfileFromSelection=false",
                "error=--"
            ),
            config.toDiagnosticLines()
        )
    }

    @Test fun isPsaC4LRaise20102012_soloCoincideConPerfilExacto() {
        val match = JancarCanBoxConfig(
            brand = "citroen",
            model = "c4l",
            year = "2010~2012",
            canbox = "raise"
        )
        assertTrue(match.isPsaC4LRaise20102012())
        assertFalse(match.copy(model = "C4").isPsaC4LRaise20102012())
        assertFalse(match.copy(year = "2013~2016").isPsaC4LRaise20102012())
        assertFalse(match.copy(canbox = "Hiworld").isPsaC4LRaise20102012())
    }

    @Test fun read_consultaUriSeleccionadoCuandoHayPropiedadesValidas() {
        val cursor = configCursor(brand = "Citroen", model = "C4L", year = "2010~2012", canbox = "Raise")
        val resolver = mockk<ContentResolver>()
        val selectedUri = Uri.parse("content://com.autoai.canbus.provider/canbus/5/4/3/2/1")
        every { resolver.query(selectedUri, null, null, null, null) } returns cursor
        val context = mockContext(resolver)

        val result = JancarCanBoxConfigReader.read(context) { key ->
            when (key) {
                "persist.sys.can_box" -> 1
                "persist.sys.can_car_cfg" -> 2
                "persist.sys.can_car_year" -> 3
                "persist.sys.can_car_mode" -> 4
                "persist.sys.can_car_series" -> 5
                else -> 0
            }
        }

        assertEquals("provider:canbus:selected", result.source)
        assertEquals("Citroen", result.brand)
        assertEquals("C4L", result.model)
        assertEquals("", result.error)
    }

    @Test fun read_caeAFallbackSiSeleccionadoNoTieneFilas() {
        val emptyCursor = configCursor(addRow = false)
        val fallbackCursor = configCursor(brand = "Peugeot", model = "308", year = "2012", canbox = "Raise")
        val resolver = mockk<ContentResolver>()
        every {
            resolver.query(Uri.parse("content://com.autoai.canbus.provider/canbus/1/1/1/1/1"), null, null, null, null)
        } returns emptyCursor
        every {
            resolver.query(Uri.parse("content://com.autoai.canbus.provider/canbus/0/0/0/0/0"), null, null, null, null)
        } returns fallbackCursor
        val context = mockContext(resolver)

        val result = JancarCanBoxConfigReader.read(context) { 1 }

        assertEquals("provider:canbus:fallback", result.source)
        assertEquals("Peugeot", result.brand)
        assertEquals("", result.error)
    }

    @Test fun read_preservaCodigosDeErrorDiferenciados() {
        val emptyResolver = mockk<ContentResolver>()
        every { emptyResolver.query(any(), null, null, null, null) } returns configCursor(addRow = false)
        val reflectionError = JancarCanBoxConfigReader.read(mockContext(emptyResolver)) { null }
        assertEquals("provider:unavailable", reflectionError.source)
        assertEquals(JancarCanBoxConfigReader.ERROR_REFLECTION, reflectionError.error)

        val noRows = JancarCanBoxConfigReader.read(mockContext(emptyResolver)) { 0 }
        assertEquals(JancarCanBoxConfigReader.ERROR_NO_ROWS, noRows.error)

        val missingResolver = mockk<ContentResolver>()
        every { missingResolver.query(any(), null, null, null, null) } returns null
        val providerMissing = JancarCanBoxConfigReader.read(mockContext(missingResolver)) { 0 }
        assertEquals(JancarCanBoxConfigReader.ERROR_PROVIDER_MISSING, providerMissing.error)

        val securityResolver = mockk<ContentResolver>()
        every { securityResolver.query(any(), null, null, null, null) } throws SecurityException("denied")
        val securityError = JancarCanBoxConfigReader.read(mockContext(securityResolver)) { 1 }
        assertEquals(JancarCanBoxConfigReader.ERROR_PROVIDER_SECURITY, securityError.error)
    }

    @Test fun read_calibraClimatizadorConLosIdsExactosSiElProveedorNoDevuelveElPerfil() {
        val resolver = mockk<ContentResolver>()
        every { resolver.query(any(), null, null, null, null) } returns configCursor(addRow = false)
        val context = mockContext(resolver)
        val ids = mapOf(
            "persist.sys.can_car_series" to 13,
            "persist.sys.can_car_mode" to 5,
            "persist.sys.can_car_year" to 1,
            "persist.sys.can_car_cfg" to 1,
            "persist.sys.can_box" to 1
        )

        val config = JancarCanBoxConfigReader.read(context, ids::get)

        assertEquals(19f, PsaHvacSetpointCalibration.from(config).resolve(21f, 0, 14f, 32f).celsius, 0f)
        assertEquals(JancarCanBoxConfigReader.ERROR_NO_ROWS, config.error)
        assertEquals(InstantConsumptionPolicy.LITERS_PER_100_KM, InstantConsumptionPolicy.unitFor(config))

        for ((changedKey, value) in ids) {
            val otherIds = ids + (changedKey to (value + 1))
            val otherConfig = JancarCanBoxConfigReader.read(context, otherIds::get)
            val setpoint = PsaHvacSetpointCalibration.from(otherConfig).resolve(21f, 0, 14f, 32f)
            assertEquals(changedKey, 21f, setpoint.celsius, 0f)
            assertEquals(changedKey, InstantConsumptionPolicy.UNKNOWN_UNIT, InstantConsumptionPolicy.unitFor(otherConfig))
        }

        every { resolver.query(any(), null, null, null, null) } returns
            configCursor(brand = "Citroen", model = "C4L", year = "2013~2018", canbox = "Raise")
        val providerConfig = JancarCanBoxConfigReader.read(context, ids::get)
        assertEquals(21f, PsaHvacSetpointCalibration.from(providerConfig).resolve(21f, 0, 14f, 32f).celsius, 0f)
        assertEquals(InstantConsumptionPolicy.UNKNOWN_UNIT, InstantConsumptionPolicy.unitFor(providerConfig))
    }

    private fun mockContext(resolver: ContentResolver): Context = mockk {
        every { applicationContext } returns this
        every { contentResolver } returns resolver
    }

    private fun configCursor(
        brand: String = "",
        model: String = "",
        year: String = "",
        canbox: String = "",
        addRow: Boolean = true
    ): MatrixCursor {
        val columns = arrayOf(
            "autobrand_describe",
            "model_describe",
            "year_describe",
            "cfg_describe",
            "canbox_describe",
            "canbox_file",
            "canbox_id",
            "carcode",
            "canbox_subid"
        )
        return MatrixCursor(columns).apply {
            if (addRow) {
                addRow(arrayOf(brand, model, year, "", canbox, "", "", "", ""))
            }
        }
    }
}
