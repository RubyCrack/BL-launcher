package com.ruben.launcherruby.core.net

import com.ruben.launcherruby.core.time.ClockSanity
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class AndroidCertificateChainValidatorTest {

    @Test
    fun `acepta cadena valida con EKU serverAuth aunque notBefore sea anterior a 2025`() {
        val rootKeys = ecKeyPair()
        val interKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val inter = cert("CN=Test Inter", "CN=Test Root", interKeys.public, rootKeys.private,
            date("2022-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(SERVER_AUTH_OID), serial = 2)
        val leaf = cert("CN=overpass-api.de", "CN=Test Inter", leafKeys.public, interKeys.private,
            date("2024-06-01"), date("2026-06-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        val verified = validator.validateIgnoringValidityWindow(arrayOf(leaf, inter, root), "EC")
        assertEquals(listOf(leaf, inter, root), verified)
    }

    @Test
    fun `acepta hoja sin extension EKU cuando la cadena es valida`() {
        val rootKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val leaf = cert("CN=overpass-api.de", "CN=Test Root", leafKeys.public, rootKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = null, serial = 2)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        validator.validateIgnoringValidityWindow(arrayOf(leaf), "EC")
    }

    @Test
    fun `rechaza certificado hoja historicamente caducado antes de MIN_PLAUSIBLE_EPOCH_MS`() {
        val rootKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2018-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val expiredLeaf = cert("CN=old.example", "CN=Test Root", leafKeys.public, rootKeys.private,
            date("2019-01-01"), date("2020-01-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 2)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        assertRejected(validator, arrayOf(expiredLeaf), "certificado de 2020 debe rechazarse")
    }

    @Test
    fun `rechaza intermedio historicamente caducado antes de MIN_PLAUSIBLE_EPOCH_MS`() {
        val rootKeys = ecKeyPair()
        val interKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2018-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val expiredInter = cert("CN=Old Inter", "CN=Test Root", interKeys.public, rootKeys.private,
            date("2019-01-01"), date("2024-12-31"), isCa = true, serial = 2)
        val leaf = cert("CN=leaf.example", "CN=Old Inter", leafKeys.public, interKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        assertRejected(validator, arrayOf(leaf, expiredInter), "intermedio caducado debe rechazarse")
    }

    @Test
    fun `rechaza certificado hoja autofirmado no confiable sin eliminarlo de la ruta`() {
        val rootKeys = ecKeyPair()
        val rogueKeys = ecKeyPair()

        val root = cert("CN=Trusted Root", "CN=Trusted Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val selfSignedLeaf = cert("CN=rogue", "CN=rogue", rogueKeys.public, rogueKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 2)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        assertRejected(validator, arrayOf(selfSignedLeaf), "hoja autofirmada no confiable debe rechazarse")
    }

    @Test
    fun `rechaza hoja o intermedio con EKU distinto de serverAuth`() {
        val rootKeys = ecKeyPair()
        val interKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val codeSignLeaf = cert("CN=overpass-api.de", "CN=Test Root", leafKeys.public, rootKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(CODE_SIGNING_OID), serial = 2)
        val codeSignInter = cert("CN=Code Inter", "CN=Test Root", interKeys.public, rootKeys.private,
            date("2022-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(CODE_SIGNING_OID), serial = 3)
        val validLeaf = cert("CN=overpass-api.de", "CN=Code Inter", leafKeys.public, interKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 4)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        assertRejected(validator, arrayOf(codeSignLeaf), "hoja codeSigning debe rechazarse")
        assertRejected(validator, arrayOf(validLeaf, codeSignInter), "intermedio codeSigning debe rechazarse")
    }

    @Test
    fun `no cachea emptySet permanentemente si falla la carga inicial de anclas`() {
        val rootKeys = ecKeyPair()
        val leafKeys = ecKeyPair()
        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val leaf = cert("CN=overpass-api.de", "CN=Test Root", leafKeys.public, rootKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 2)

        var calls = 0
        val validator = AndroidCertificateChainValidator {
            calls++
            if (calls == 1) emptySet() else setOf(TrustAnchor(root, null))
        }

        assertRejected(validator, arrayOf(leaf), "sin anclas debe fallar")
        validator.validateIgnoringValidityWindow(arrayOf(leaf), "EC")
        validator.validateIgnoringValidityWindow(arrayOf(leaf), "EC")
        assertEquals("debe reintentar tras fallo y cachear cuando hay anclas", 2, calls)
    }

    @Test
    fun `rechaza cadena firmada por raiz caducada antes de 2025`() {
        val expiredRootKeys = ecKeyPair()
        val interKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val expiredRoot = cert("CN=Expired Root", "CN=Expired Root", expiredRootKeys.public, expiredRootKeys.private,
            date("2010-01-01"), date("2021-09-30"), isCa = true, serial = 1)
        val inter = cert("CN=Valid Inter", "CN=Expired Root", interKeys.public, expiredRootKeys.private,
            date("2022-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(SERVER_AUTH_OID), serial = 2)
        val leaf = cert("CN=api.open-meteo.com", "CN=Valid Inter", leafKeys.public, interKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(expiredRoot, null)) }
        assertRejected(validator, arrayOf(leaf, inter), "raiz caducada pre-2025 debe rechazarse")
    }

    @Test
    fun `acepta cadena cross-signed y con intermedios desordenados`() {
        val oldOuterKeys = ecKeyPair()
        val validRootKeys = ecKeyPair()
        val inter1Keys = ecKeyPair()
        val inter2Keys = ecKeyPair()
        val leafKeys = ecKeyPair()

        val validRoot = cert("CN=ISRG Root X1", "CN=ISRG Root X1", validRootKeys.public, validRootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val expiredCrossRoot = cert("CN=ISRG Root X1", "CN=DST Root X3", validRootKeys.public, oldOuterKeys.private,
            date("2020-01-01"), date("2024-09-30"), isCa = true, serial = 2)
        val inter1 = cert("CN=Inter 1", "CN=ISRG Root X1", inter1Keys.public, validRootKeys.private,
            date("2022-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)
        val inter2 = cert("CN=Inter 2", "CN=Inter 1", inter2Keys.public, inter1Keys.private,
            date("2023-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(SERVER_AUTH_OID), serial = 4)
        val leaf = cert("CN=overpass-api.de", "CN=Inter 2", leafKeys.public, inter2Keys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 5)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(validRoot, null)) }
        val crossVerified = validator.validateIgnoringValidityWindow(arrayOf(leaf, inter2, inter1, expiredCrossRoot), "EC")
        assertEquals(listOf(leaf, inter2, inter1, validRoot), crossVerified)

        val unorderedVerified = validator.validateIgnoringValidityWindow(arrayOf(leaf, inter1, inter2), "EC")
        assertEquals(listOf(leaf, inter2, inter1, validRoot), unorderedVerified)
    }

    @Test
    fun `filtra anclas caducadas tras 2025 o aun no vigentes respecto a validationDate`() {
        val oldRootKeys = ecKeyPair()
        val futureRootKeys = ecKeyPair()
        val leafKeys = ecKeyPair()

        // Both anchors share the same DN/key material; expiredPost2025 ends before leaf.notBefore.
        val expiredPost2025 = cert("CN=Renewed Root", "CN=Renewed Root", oldRootKeys.public, oldRootKeys.private,
            date("2020-01-01"), date("2025-06-01"), isCa = true, serial = 1)
        val validRoot = cert("CN=Renewed Root", "CN=Renewed Root", oldRootKeys.public, oldRootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 2)
        val leaf = cert("CN=api.example", "CN=Renewed Root", leafKeys.public, oldRootKeys.private,
            date("2026-01-01"), date("2027-01-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)

        val soleExpired = AndroidCertificateChainValidator { setOf(TrustAnchor(expiredPost2025, null)) }
        assertRejected(soleExpired, arrayOf(leaf), "raiz caducada antes de leaf.notBefore debe rechazarse")

        val bothAnchors = AndroidCertificateChainValidator {
            setOf(TrustAnchor(expiredPost2025, null), TrustAnchor(validRoot, null))
        }
        val verified = bothAnchors.validateIgnoringValidityWindow(arrayOf(leaf), "EC")
        assertEquals(listOf(leaf, validRoot), verified)

        val futureRoot = cert("CN=Future Root", "CN=Future Root", futureRootKeys.public, futureRootKeys.private,
            date("2028-01-01"), date("2035-01-01"), isCa = true, serial = 4)
        val futureLeaf = cert("CN=future.example", "CN=Future Root", leafKeys.public, futureRootKeys.private,
            date("2026-01-01"), date("2027-01-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 5)
        val notYetValid = AndroidCertificateChainValidator { setOf(TrustAnchor(futureRoot, null)) }
        assertRejected(notYetValid, arrayOf(futureLeaf), "raiz aun no vigente en validationDate debe rechazarse")
    }

    @Test
    fun `rechaza anyExtendedKeyUsage en hoja pero lo permite en intermedio`() {
        val rootKeys = ecKeyPair()
        val interKeys = ecKeyPair()
        val leafKeys = ecKeyPair()
        val anyEkuOid = "2.5.29.37.0"

        val root = cert("CN=Test Root", "CN=Test Root", rootKeys.public, rootKeys.private,
            date("2020-01-01"), date("2035-01-01"), isCa = true, serial = 1)
        val interAny = cert("CN=Any Inter", "CN=Test Root", interKeys.public, rootKeys.private,
            date("2022-01-01"), date("2030-01-01"), isCa = true, ekuOids = listOf(anyEkuOid), serial = 2)
        val leafServer = cert("CN=server.example", "CN=Any Inter", leafKeys.public, interKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(SERVER_AUTH_OID), serial = 3)
        val leafAny = cert("CN=any.example", "CN=Any Inter", leafKeys.public, interKeys.private,
            date("2025-02-01"), date("2027-02-01"), isCa = false, ekuOids = listOf(anyEkuOid), serial = 4)

        val validator = AndroidCertificateChainValidator { setOf(TrustAnchor(root, null)) }
        assertEquals(listOf(leafServer, interAny, root), validator.validateIgnoringValidityWindow(arrayOf(leafServer, interAny), "EC"))
        assertRejected(validator, arrayOf(leafAny, interAny), "anyExtendedKeyUsage en hoja debe rechazarse")
    }

    private fun assertRejected(validator: AndroidCertificateChainValidator, chain: Array<X509Certificate>, msg: String) {
        try {
            validator.validateIgnoringValidityWindow(chain, "EC")
            fail(msg)
        } catch (_: CertificateException) {
            // esperado
        }
    }

    private companion object {
        const val SERVER_AUTH_OID = "1.3.6.1.5.5.7.3.1"
        const val CODE_SIGNING_OID = "1.3.6.1.5.5.7.3.3"

        fun ecKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        fun date(isoDate: String): Date =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(isoDate)!!

        fun cert(
            subjectCn: String,
            issuerCn: String,
            publicKey: PublicKey,
            signingKey: PrivateKey,
            notBefore: Date,
            notAfter: Date,
            isCa: Boolean,
            ekuOids: List<String>? = null,
            serial: Long
        ): X509Certificate {
            val sigAlg = derSeq(derOid("1.2.840.10045.4.3.2")) // sha256WithECDSA
            val extensions = mutableListOf<ByteArray>()
            extensions += derExtension("2.5.29.19", critical = true, value = derSeq(if (isCa) derBoolean(true) else ByteArray(0)))
            if (ekuOids != null) {
                val ekuSeq = derSeq(*ekuOids.map { derOid(it) }.toTypedArray())
                extensions += derExtension("2.5.29.37", critical = false, value = ekuSeq)
            }
            val tbs = derSeq(
                derExplicit(0, derInteger(BigInteger.valueOf(2))),
                derInteger(BigInteger.valueOf(serial)),
                sigAlg,
                derName(issuerCn),
                derSeq(derUtcTime(notBefore), derUtcTime(notAfter)),
                derName(subjectCn),
                publicKey.encoded,
                derExplicit(3, derSeq(*extensions.toTypedArray()))
            )
            val signature = Signature.getInstance("SHA256withECDSA").apply {
                initSign(signingKey)
                update(tbs)
            }.sign()
            val fullDer = derSeq(tbs, sigAlg, derBitString(signature))
            return CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(fullDer)) as X509Certificate
        }

        fun derExtension(oid: String, critical: Boolean, value: ByteArray): ByteArray =
            if (critical) derSeq(derOid(oid), derBoolean(true), derOctetString(value))
            else derSeq(derOid(oid), derOctetString(value))

        fun derName(cn: String): ByteArray {
            val value = cn.removePrefix("CN=")
            val attr = derSeq(derOid("2.5.4.3"), derTag(0x0C, value.toByteArray(StandardCharsets.UTF_8)))
            return derSeq(derTag(0x31, attr))
        }

        fun derUtcTime(date: Date): ByteArray {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            return derTag(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
        }

        fun derBoolean(v: Boolean): ByteArray = derTag(0x01, byteArrayOf(if (v) 0xFF.toByte() else 0x00))
        fun derInteger(v: BigInteger): ByteArray = derTag(0x02, v.toByteArray())
        fun derBitString(bytes: ByteArray): ByteArray = derTag(0x03, byteArrayOf(0x00) + bytes)
        fun derOctetString(bytes: ByteArray): ByteArray = derTag(0x04, bytes)
        fun derSeq(vararg parts: ByteArray): ByteArray = derTag(0x30, concat(*parts))
        fun derExplicit(tagNum: Int, inner: ByteArray): ByteArray = derTag(0xA0 or tagNum, inner)

        fun derOid(oid: String): ByteArray {
            val parts = oid.split('.').map { it.toInt() }
            val out = ByteArrayOutputStream()
            out.write(parts[0] * 40 + parts[1])
            for (i in 2 until parts.size) {
                var v = parts[i]
                val buf = mutableListOf<Int>()
                buf += v and 0x7F
                v = v ushr 7
                while (v > 0) {
                    buf += (v and 0x7F) or 0x80
                    v = v ushr 7
                }
                buf.reversed().forEach { out.write(it) }
            }
            return derTag(0x06, out.toByteArray())
        }

        fun derTag(tag: Int, body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val len = body.size
            when {
                len < 0x80 -> out.write(len)
                len <= 0xFF -> { out.write(0x81); out.write(len) }
                else -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            }
            out.write(body)
            return out.toByteArray()
        }

        fun concat(vararg arrays: ByteArray): ByteArray =
            ByteArrayOutputStream().apply { arrays.forEach { write(it) } }.toByteArray()
    }
}
