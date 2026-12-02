package com.ruben.launcherruby.core.net

import okhttp3.OkHttpClient
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pruebas de contrato para [ClockTolerantTrustManager] y [withClockTolerantTls].
 */
class ClockTolerantTrustManagerTest {

    private class DelegadoFalso(val fallo: CertificateException? = null) : X509ExtendedTrustManager() {
        var vecesServidor = 0
        var vecesServidorSocket = 0
        var vecesServidorEngine = 0
        var vecesServidorHost = 0
        var vecesCliente = 0
        var vecesClienteSocket = 0
        var vecesClienteEngine = 0

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            vecesServidor++
            fallo?.let { throw it }
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
            vecesServidorSocket++
            fallo?.let { throw it }
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
            vecesServidorEngine++
            fallo?.let { throw it }
        }
        @Suppress("unused")
        fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, host: String?): List<X509Certificate> {
            vecesServidorHost++
            fallo?.let { throw it }
            return chain?.toList().orEmpty()
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            vecesCliente++
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
            vecesClienteSocket++
        }
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
            vecesClienteEngine++
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class ValidadorFalso(
        val fallo: CertificateException? = null,
        val resultado: List<X509Certificate> = emptyList()
    ) {
        var veces = 0
        val fn: (Array<out X509Certificate>, String) -> List<X509Certificate> = { _, _ ->
            veces++
            fallo?.let { throw it }
            resultado
        }
    }

    private fun tm(
        delegado: X509TrustManager,
        validador: ValidadorFalso,
        relojSano: Boolean,
        onBypass: () -> Unit = {}
    ) = ClockTolerantTrustManager(delegado, validador.fn, clockIsSane = { relojSano }, onDateBypass = onBypass)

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

        tm(delegado, ValidadorFalso(), relojSano = false) { avisos++ }
            .checkServerTrusted(cadena, "RSA")

        assertEquals(1, avisos)
    }

    @Test
    fun `no se avisa de bypass si el respaldo rechaza la cadena`() {
        var avisos = 0
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val validador = ValidadorFalso(fallo = CertificateException("firma invalida"))

        try {
            tm(delegado, validador, relojSano = false) { avisos++ }
                .checkServerTrusted(cadena, "RSA")
            fail("debía propagar")
        } catch (_: CertificateException) {
            // esperado
        }
        assertEquals("no hubo bypass: la cadena se rechazó", 0, avisos)
    }

    @Test
    fun `no se avisa de bypass cuando el delegado acepta`() {
        var avisos = 0
        tm(DelegadoFalso(), ValidadorFalso(), relojSano = true) { avisos++ }
            .checkServerTrusted(cadena, "RSA")

        assertEquals(0, avisos)
    }

    @Test
    fun `sobrecargas de X509ExtendedTrustManager y 3-arg host delegan y aplican respaldo`() {
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val validador = ValidadorFalso()
        val sujeto = tm(delegado, validador, relojSano = false)
        val trustManager: javax.net.ssl.X509TrustManager = sujeto

        assertTrue(trustManager is X509ExtendedTrustManager)
        sujeto.checkServerTrusted(cadena, "RSA", null as Socket?)
        sujeto.checkServerTrusted(cadena, "RSA", null as SSLEngine?)
        val cleaned = sujeto.checkServerTrusted(cadena, "RSA", "overpass-api.de")
        assertTrue(cleaned.isEmpty())

        assertEquals(1, delegado.vecesServidorSocket)
        assertEquals(1, delegado.vecesServidorEngine)
        assertEquals(1, delegado.vecesServidorHost)
        assertEquals(3, validador.veces)

        sujeto.checkClientTrusted(cadena, "RSA")
        sujeto.checkClientTrusted(cadena, "RSA", null as Socket?)
        sujeto.checkClientTrusted(cadena, "RSA", null as SSLEngine?)
        assertEquals(1, delegado.vecesCliente)
        assertEquals(1, delegado.vecesClienteSocket)
        assertEquals(1, delegado.vecesClienteEngine)
        assertTrue(sujeto.acceptedIssuers.isEmpty())
    }

    @Test
    fun `isDateOnly detecta fecha anidada y corta cadenas ciclicas`() {
        assertTrue(ClockTolerantTrustManager.isDateOnly(CertificateNotYetValidException()))
        assertTrue(ClockTolerantTrustManager.isDateOnly(CertificateExpiredException()))

        val nested = SSLHandshakeException("handshake").apply {
            initCause(CertificateException("Chain", CertificateNotYetValidException("notBefore")))
        }
        assertTrue(ClockTolerantTrustManager.isDateOnly(nested))

        val untrusted = SSLHandshakeException("handshake").apply {
            initCause(CertificateException("Trust anchor not found"))
        }
        assertFalse(ClockTolerantTrustManager.isDateOnly(untrusted))
        assertFalse(ClockTolerantTrustManager.isDateOnly(null))

        val a = CertificateException("a")
        val b = CertificateException("b", a)
        a.initCause(b)
        assertFalse(ClockTolerantTrustManager.isDateOnly(a))
    }

    @Test
    fun `checkServerTrusted con host devuelve la cadena depurada por el respaldo y no la cruda`() {
        val rawLeaf = io.mockk.mockk<X509Certificate>()
        val cleanedAnchor = io.mockk.mockk<X509Certificate>()
        val delegado = DelegadoFalso(CertificateException("chain", CertificateNotYetValidException()))
        val validador = ValidadorFalso(resultado = listOf(cleanedAnchor))

        val cleaned = tm(delegado, validador, relojSano = false)
            .checkServerTrusted(arrayOf(rawLeaf), "RSA", "overpass-api.de")

        assertEquals(listOf(cleanedAnchor), cleaned)
    }

    @Test
    fun `withClockTolerantTls configura OkHttpClient con ClockTolerantTrustManager`() {
        val client = OkHttpClient.Builder().withClockTolerantTls().build()
        assertNotNull(client.sslSocketFactory)
        assertTrue(client.x509TrustManager is ClockTolerantTrustManager)
        val defaultProtocols = javax.net.ssl.SSLContext.getDefault().defaultSSLParameters.protocols.toSet()
        val clientProtocols = (client.sslSocketFactory.createSocket() as javax.net.ssl.SSLSocket).use {
            it.enabledProtocols.toSet()
        }
        if ("TLSv1.3" in defaultProtocols) assertTrue("TLSv1.3" in clientProtocols)
    }
}
