package com.ruben.launcherruby.core.net

import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CertificateDateFailureTest {

    @Test
    fun `certificado aun no valido es fallo de fecha`() {
        assertTrue(CertificateDateFailure.isDateOnly(CertificateNotYetValidException()))
    }

    @Test
    fun `certificado caducado es fallo de fecha`() {
        assertTrue(CertificateDateFailure.isDateOnly(CertificateExpiredException()))
    }

    @Test
    fun `detecta la causa anidada bajo SSLHandshakeException`() {
        // Forma real en que OkHttp entrega el fallo con el reloj en 2018.
        val raiz = CertificateNotYetValidException("notBefore 2025-01-01")
        val envuelto = CertificateException("Chain validation failed", raiz)
        val handshake = SSLHandshakeException("handshake").apply { initCause(envuelto) }

        assertTrue(CertificateDateFailure.isDateOnly(handshake))
    }

    @Test
    fun `una raiz no confiable NO es fallo de fecha`() {
        val handshake = SSLHandshakeException("handshake").apply {
            initCause(CertificateException("Trust anchor for certification path not found"))
        }
        assertFalse(CertificateDateFailure.isDateOnly(handshake))
    }

    @Test
    fun `null no es fallo de fecha`() {
        assertFalse(CertificateDateFailure.isDateOnly(null))
    }

    @Test
    fun `una cadena de causas ciclica termina sin colgarse`() {
        val a = CertificateException("a")
        val b = CertificateException("b", a)
        a.initCause(b)
        assertFalse(CertificateDateFailure.isDateOnly(a))
    }
}
