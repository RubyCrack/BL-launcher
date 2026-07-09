package com.ruben.launcherruby.core.net

import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException

/**
 * Distingue "el certificado está fuera de su ventana de validez" de cualquier
 * otro fallo de cadena (raíz desconocida, firma inválida, hostname…).
 *
 * Solo el primero es excusable cuando sabemos que el reloj del equipo miente.
 * El resto significa que la conexión no es de quien dice ser.
 */
object CertificateDateFailure {

    /** Corta cadenas de causas cíclicas (Throwable.initCause permite construirlas). */
    private const val MAX_DEPTH = 16

    fun isDateOnly(error: Throwable?): Boolean {
        var actual = error
        var profundidad = 0
        while (actual != null && profundidad < MAX_DEPTH) {
            if (actual is CertificateExpiredException || actual is CertificateNotYetValidException) {
                return true
            }
            val siguiente = actual.cause
            if (siguiente === actual) return false
            actual = siguiente
            profundidad++
        }
        return false
    }
}
