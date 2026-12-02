package com.ruben.launcherruby.core.net

import com.ruben.launcherruby.core.time.ClockSanity
import java.security.KeyStore
import java.security.cert.CertPathValidator
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXCertPathValidatorResult
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Respaldo PKIX que valida firma, cadena hasta una raíz del sistema y EKU TLS
 * de servidor, fijando la fecha de validación en la ventana plausible de la
 * hoja cuando el reloj del equipo es implausible.
 */
class AndroidCertificateChainValidator(
    private val anchorLoader: () -> Set<TrustAnchor> = ::loadSystemAnchors
) {

    @Volatile
    private var cachedAnchors: Set<TrustAnchor>? = null
    private val anchorLock = Any()

    @Throws(CertificateException::class)
    fun validateIgnoringValidityWindow(chain: Array<out X509Certificate>, authType: String): List<X509Certificate> {
        if (chain.isEmpty()) throw CertificateException("Cadena vacía")
        val anchors = anchors()
        if (anchors.isEmpty()) throw CertificateException("Sin anclas de confianza del sistema")

        for (cert in chain) {
            if (cert.notAfter.time < ClockSanity.MIN_PLAUSIBLE_EPOCH_MS) {
                throw CertificateException("Certificado históricamente caducado: ${cert.subjectX500Principal}")
            }
        }
        validateServerAuthEku(chain)

        // La hoja es chain[0]; solo las raíces autofirmadas en índices > 0 salen del CertPath.
        val pathCerts = chain.filterIndexed { index, cert -> index == 0 || !isSelfSignedRoot(cert) }
        val validationDate = Date(maxOf(chain[0].notBefore.time, ClockSanity.MIN_PLAUSIBLE_EPOCH_MS))

        val params = PKIXParameters(anchors).apply {
            isRevocationEnabled = false // Sin reloj fiable, OCSP/CRL tampoco son evaluables.
            date = validationDate
        }

        val certPath = CertificateFactory.getInstance("X.509").generateCertPath(pathCerts)
        val result = try {
            CertPathValidator.getInstance("PKIX").validate(certPath, params)
        } catch (e: Exception) {
            throw CertificateException("Validación PKIX sin ventana temporal falló: ${e.message}", e)
        }
        val verified = certPath.certificates.filterIsInstance<X509Certificate>()
        val anchorCert = (result as? PKIXCertPathValidatorResult)?.trustAnchor?.trustedCert
        return if (anchorCert != null) verified + anchorCert else verified
    }

    private fun validateServerAuthEku(chain: Array<out X509Certificate>) {
        chain.forEachIndexed { index, cert ->
            val eku = cert.extendedKeyUsage ?: return@forEachIndexed
            val allowed = SERVER_AUTH_EKU in eku || (index > 0 && ANY_EKU in eku)
            if (!allowed) {
                throw CertificateException("Certificado sin EKU serverAuth: ${cert.subjectX500Principal}")
            }
        }
    }

    private fun anchors(): Set<TrustAnchor> {
        cachedAnchors?.let { return it }
        return synchronized(anchorLock) {
            cachedAnchors?.let { return it }
            anchorLoader().also { loaded ->
                if (loaded.isNotEmpty()) cachedAnchors = loaded
            }
        }
    }

    private fun isSelfSignedRoot(cert: X509Certificate): Boolean =
        cert.subjectX500Principal == cert.issuerX500Principal

    private companion object {
        const val SERVER_AUTH_EKU = "1.3.6.1.5.5.7.3.1"
        const val ANY_EKU = "2.5.29.37.0"

        fun loadSystemAnchors(): Set<TrustAnchor> = try {
            val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            store.aliases().asSequence()
                .filter { it.startsWith("system:") }
                .mapNotNull { store.getCertificate(it) as? X509Certificate }
                .map { TrustAnchor(it, null) }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }
}
