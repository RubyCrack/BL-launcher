package com.ruben.launcherruby.core.net

import com.ruben.launcherruby.core.time.ClockSanity
import java.security.KeyStore
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CertificateException
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.PKIXCertPathBuilderResult
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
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

        val leaf = chain[0]
        if (leaf.notAfter.time < ClockSanity.MIN_PLAUSIBLE_EPOCH_MS) {
            throw CertificateException("Certificado históricamente caducado: ${leaf.subjectX500Principal}")
        }
        val validationDate = Date(maxOf(leaf.notBefore.time, ClockSanity.MIN_PLAUSIBLE_EPOCH_MS))

        val validAnchors = anchors.filter { anchor ->
            val root = anchor.trustedCert ?: return@filter true
            runCatching { root.checkValidity(validationDate) }.isSuccess
        }.toSet()
        if (validAnchors.isEmpty()) throw CertificateException("Sin anclas de confianza vigentes")

        val selector = X509CertSelector().apply { certificate = leaf }
        val params = PKIXBuilderParameters(validAnchors, selector).apply {
            isRevocationEnabled = false // Sin reloj fiable, OCSP/CRL tampoco son evaluables.
            date = validationDate
            addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(chain.toList())))
        }

        val result = try {
            CertPathBuilder.getInstance("PKIX").build(params) as PKIXCertPathBuilderResult
        } catch (e: Exception) {
            throw CertificateException("Validación PKIX sin ventana temporal falló: ${e.message}", e)
        }
        val verifiedPath = result.certPath.certificates.filterIsInstance<X509Certificate>()
        if (verifiedPath.isEmpty()) throw CertificateException("Ruta PKIX vacía")
        val anchorCert = result.trustAnchor?.trustedCert
        val fullChain = if (anchorCert != null) verifiedPath + anchorCert else verifiedPath

        validateServerAuthEku(verifiedPath)
        return fullChain
    }

    private fun validateServerAuthEku(chain: List<X509Certificate>) {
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
