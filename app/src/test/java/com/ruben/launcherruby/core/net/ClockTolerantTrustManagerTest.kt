package com.ruben.launcherruby.core.net

import java.security.cert.CertificateException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * El AC8257 pone el reloj en 2018 al primer fix GPS. Con esa fecha TODO
 * certificado es "not yet valid", así que el radar deja de funcionar durante
 * el resto del trayecto. Estas pruebas fijan cuándo se puede ignorar la
 * ventana de validez y, sobre todo, cuándo NO.
 */
class ClockTolerantTrustManagerTest {

    private class DelegadoFalso(val fallo: CertificateException? = null) : X509TrustManager {
        var vecesServidor = 0
        var vecesCliente = 0
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            vecesServidor++
            fallo?.let { throw it }
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            vecesCliente++
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class ValidadorFalso(val fallo: CertificateException? = null) : CertificateChainValidator {
        var veces = 0
        override fun validateIgnoringValidityWindow(chain: Array<out X509Certificate>, authType: String) {
            veces++
            fallo?.let { throw it }
        }
    }

    private fun tm(
        delegado: X509TrustManager,
        validador: CertificateChainValidator,
        relojSano: Boolean
    ) = ClockTolerantTrustManager(delegado, validador, clockIsSane = { relojSano })

    private val cadena = emptyArray<X509Certificate>()

    @Test
    fun `si el delegado acepta no se usa el validador de respaldo`() {
        val delegado = DelegadoFalso()
        val validador = ValidadorFalso()

        tm(delegado, validador, relojSano = true).checkServerTrusted(cadena, "RSA")

        assertEquals(1, delegado.vecesServidor)
        assertEquals(0, validador.veces)
    }

    @Test
    fun `fallo de fecha con reloj corrupto - valida la cadena ignorando la ventana`() {
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val validador = ValidadorFalso()

        tm(delegado, validador, relojSano = false).checkServerTrusted(cadena, "RSA")

        assertEquals(1, validador.veces)
    }

    @Test
    fun `fallo de fecha con reloj SANO - se propaga, el certificado es realmente malo`() {
        val fallo = CertificateException("chain", CertificateNotYetValidException())
        val delegado = DelegadoFalso(fallo)
        val validador = ValidadorFalso()

        try {
            tm(delegado, validador, relojSano = true).checkServerTrusted(cadena, "RSA")
            fail("debía propagar")
        } catch (e: CertificateException) {
            assertSame(fallo, e)
        }
        assertEquals("no debe relajarse con el reloj bueno", 0, validador.veces)
    }

    @Test
    fun `raiz no confiable con reloj corrupto - se propaga, no es problema de fecha`() {
        val fallo = CertificateException("Trust anchor for certification path not found")
        val delegado = DelegadoFalso(fallo)
        val validador = ValidadorFalso()

        try {
            tm(delegado, validador, relojSano = false).checkServerTrusted(cadena, "RSA")
            fail("debía propagar")
        } catch (e: CertificateException) {
            assertSame(fallo, e)
        }
        assertEquals("un MITM no se acepta ni con el reloj roto", 0, validador.veces)
    }

    @Test
    fun `si el respaldo tambien rechaza la cadena, se propaga`() {
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val rechazo = CertificateException("firma invalida")
        val validador = ValidadorFalso(fallo = rechazo)

        try {
            tm(delegado, validador, relojSano = false).checkServerTrusted(cadena, "RSA")
            fail("debía propagar")
        } catch (e: CertificateException) {
            assertSame(rechazo, e)
        }
    }

    @Test
    fun `el aviso de bypass solo salta cuando la cadena se acepta ignorando la fecha`() {
        var avisos = 0
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))

        ClockTolerantTrustManager(
            delegado, ValidadorFalso(), clockIsSane = { false }, onDateBypass = { avisos++ }
        ).checkServerTrusted(cadena, "RSA")

        assertEquals(1, avisos)
    }

    @Test
    fun `no se avisa de bypass si el respaldo rechaza la cadena`() {
        var avisos = 0
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val validador = ValidadorFalso(fallo = CertificateException("firma invalida"))

        try {
            ClockTolerantTrustManager(
                delegado, validador, clockIsSane = { false }, onDateBypass = { avisos++ }
            ).checkServerTrusted(cadena, "RSA")
            fail("debía propagar")
        } catch (e: CertificateException) {
            // esperado
        }
        assertEquals("no hubo bypass: la cadena se rechazó", 0, avisos)
    }

    @Test
    fun `no se avisa de bypass cuando el delegado acepta`() {
        var avisos = 0
        ClockTolerantTrustManager(
            DelegadoFalso(), ValidadorFalso(), clockIsSane = { true }, onDateBypass = { avisos++ }
        ).checkServerTrusted(cadena, "RSA")

        assertEquals(0, avisos)
    }

    @Test
    fun `checkClientTrusted y getAcceptedIssuers delegan siempre`() {
        val delegado = DelegadoFalso()
        val sujeto = tm(delegado, ValidadorFalso(), relojSano = false)

        sujeto.checkClientTrusted(cadena, "RSA")

        assertEquals(1, delegado.vecesCliente)
        assertTrue(sujeto.acceptedIssuers.isEmpty())
    }
}
