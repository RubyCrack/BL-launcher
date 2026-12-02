package com.ruben.launcherruby.core.net

import android.util.Log
import com.ruben.launcherruby.core.time.ClockSanity
import okhttp3.OkHttpClient
import java.lang.reflect.InvocationTargetException
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Valida la cadena del servidor ignorando la ventana de validez **solo** cuando
 * el reloj del equipo es implausible.
 *
 * Extiende [X509ExtendedTrustManager] (API 24+) y expone la sobrecarga
 * `(chain, authType, host)` usada por `X509TrustManagerExtensions` en Android/OkHttp.
 */
class ClockTolerantTrustManager(
    private val delegate: X509TrustManager,
    private val fallbackValidator: (Array<out X509Certificate>, String) -> List<X509Certificate> =
        AndroidCertificateChainValidator()::validateIgnoringValidityWindow,
    private val clockIsSane: () -> Boolean = { !ClockSanity.isImplausible(System.currentTimeMillis()) },
    // Se invoca solo cuando la cadena se acepta ignorando la ventana temporal.
    private val onDateBypass: () -> Unit = {}
) : X509ExtendedTrustManager() {

    private val extendedDelegate: X509ExtendedTrustManager? = delegate as? X509ExtendedTrustManager

    private val delegateHostCheck = runCatching {
        delegate.javaClass.getMethod(
            "checkServerTrusted",
            Array<X509Certificate>::class.java,
            String::class.java,
            String::class.java
        ).takeIf { List::class.java.isAssignableFrom(it.returnType) }
    }.getOrNull()

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        runServerCheck(chain, authType) { delegate.checkServerTrusted(chain, authType) }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        runServerCheck(chain, authType) {
            extendedDelegate?.checkServerTrusted(chain, authType, socket)
                ?: delegate.checkServerTrusted(chain, authType)
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        runServerCheck(chain, authType) {
            extendedDelegate?.checkServerTrusted(chain, authType, engine)
                ?: delegate.checkServerTrusted(chain, authType)
        }
    }

    @Suppress("unused") // Invoked via reflection by android.net.http.X509TrustManagerExtensions.
    @Throws(CertificateException::class)
    fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
        host: String?
    ): List<X509Certificate> = try {
        delegateHostCheck?.let { method ->
            try {
                @Suppress("UNCHECKED_CAST")
                method.invoke(delegate, chain, authType, host) as List<X509Certificate>
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } ?: run {
            delegate.checkServerTrusted(chain, authType)
            chain?.toList().orEmpty()
        }
    } catch (e: CertificateException) {
        validateDateFallback(e, chain, authType)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        delegate.checkClientTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        extendedDelegate?.checkClientTrusted(chain, authType, socket)
            ?: delegate.checkClientTrusted(chain, authType)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        extendedDelegate?.checkClientTrusted(chain, authType, engine)
            ?: delegate.checkClientTrusted(chain, authType)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers

    private inline fun runServerCheck(
        chain: Array<out X509Certificate>?,
        authType: String?,
        block: () -> Unit
    ) {
        try {
            block()
        } catch (e: CertificateException) {
            validateDateFallback(e, chain, authType)
        }
    }

    private fun validateDateFallback(
        error: CertificateException,
        chain: Array<out X509Certificate>?,
        authType: String?
    ): List<X509Certificate> {
        if (clockIsSane() || !isDateOnly(error)) throw error
        return fallbackValidator(chain.orEmpty(), authType.orEmpty()).also {
            onDateBypass()
        }
    }

    internal companion object {
        private const val MAX_CAUSE_DEPTH = 16

        fun isDateOnly(error: Throwable?): Boolean {
            var current = error
            repeat(MAX_CAUSE_DEPTH) {
                if (current == null) return false
                if (current is CertificateExpiredException || current is CertificateNotYetValidException) {
                    return true
                }
                val next = current.cause
                if (next === current) return false
                current = next
            }
            return false
        }
    }
}

fun OkHttpClient.Builder.withClockTolerantTls(
    clockIsSane: () -> Boolean = { !ClockSanity.isImplausible(System.currentTimeMillis()) },
    onDateBypass: () -> Unit = {}
): OkHttpClient.Builder = apply {
    runCatching {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val defaultTm = factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        val tolerant = ClockTolerantTrustManager(
            delegate = defaultTm,
            clockIsSane = clockIsSane,
            onDateBypass = onDateBypass
        )
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(tolerant), null)
        }
        sslSocketFactory(sslContext.socketFactory, tolerant)
    }.onFailure { error ->
        Log.w("ClockTolerantTls", "TrustManager tolerante al reloj no instalado: $error")
    }
}
