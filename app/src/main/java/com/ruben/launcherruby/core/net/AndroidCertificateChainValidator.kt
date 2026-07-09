package com.ruben.launcherruby.core.net

import java.security.KeyStore
import java.security.cert.CertPathValidator
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate

/**
 * Respaldo PKIX que valida firma y cadena hasta una raíz del sistema, pero fija
 * la fecha de validación DENTRO de la ventana del propio certificado hoja en
 * lugar de leer el reloj del equipo.
 *
 * Es la variante estándar para dispositivos sin RTC fiable: se conserva todo lo
 * que el equipo *puede* comprobar (criptografía, cadena de confianza) y se
 * abandona lo único que no puede (¿qué día es hoy?).
 */
class AndroidCertificateChainValidator : CertificateChainValidator {

    private val anchors: Set<TrustAnchor> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { cargarAnclas() }

    override fun validateIgnoringValidityWindow(chain: Array<out X509Certificate>, authType: String) {
        if (chain.isEmpty()) throw CertificateException("Cadena vacía")
        val anclas = anchors
        if (anclas.isEmpty()) throw CertificateException("Sin anclas de confianza del sistema")

        // La hoja es chain[0]; las raíces autofirmadas no forman parte del CertPath.
        val ruta = chain.filterNot { esRaizAutofirmada(it) }
        if (ruta.isEmpty()) throw CertificateException("Cadena sin hoja tras filtrar raíces")

        // Instante garantizado dentro de la ventana de la hoja. Si la hoja está
        // estructuralmente rota (notBefore > notAfter), PKIX la rechazará igual.
        val fechaValidacion = chain[0].notBefore

        val parametros = PKIXParameters(anclas).apply {
            isRevocationEnabled = false // Sin reloj fiable, OCSP/CRL tampoco son evaluables.
            date = fechaValidacion
        }

        val certPath = CertificateFactory.getInstance("X.509").generateCertPath(ruta)
        try {
            CertPathValidator.getInstance("PKIX").validate(certPath, parametros)
        } catch (e: Exception) {
            throw CertificateException("Validación PKIX sin ventana temporal falló: ${e.message}", e)
        }
    }

    private fun esRaizAutofirmada(cert: X509Certificate): Boolean =
        cert.subjectX500Principal == cert.issuerX500Principal

    private fun cargarAnclas(): Set<TrustAnchor> = runCatching {
        val almacen = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        almacen.aliases().asSequence()
            .mapNotNull { almacen.getCertificate(it) as? X509Certificate }
            .map { TrustAnchor(it, null) }
            .toSet()
    }.getOrDefault(emptySet())
}
