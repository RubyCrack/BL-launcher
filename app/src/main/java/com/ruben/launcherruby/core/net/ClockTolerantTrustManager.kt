package com.ruben.launcherruby.core.net

import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * Valida la cadena del servidor ignorando la ventana de validez **solo** cuando
 * el reloj del equipo es demostrablemente falso.
 *
 * Por qué existe: el HAL GPS del AC8257 mete 2018-06-03 en el reloj del sistema
 * al primer fix en frío. Con esa fecha, todo certificado emitido después de 2018
 * es "not yet valid" y el radar deja de avisar durante el resto del trayecto.
 *
 * Por qué NO es un `TrustManager` permisivo:
 *  - Si el reloj es sano, cualquier fallo de fecha se propaga: el certificado es malo de verdad.
 *  - Si el fallo no es de fecha (raíz desconocida, firma inválida), se propaga siempre.
 *    Un MITM no se acepta ni con el reloj roto.
 *  - El respaldo sigue exigiendo cadena firmada hasta una raíz del sistema; lo
 *    único que se neutraliza es la comprobación temporal, que es justo lo que el
 *    equipo no puede evaluar.
 *
 * OkHttp verifica el hostname aparte, vía HostnameVerifier: esto no lo toca.
 */
interface CertificateChainValidator {
    @Throws(CertificateException::class)
    fun validateIgnoringValidityWindow(chain: Array<out X509Certificate>, authType: String)
}

class ClockTolerantTrustManager(
    private val delegate: X509TrustManager,
    private val fallbackValidator: CertificateChainValidator,
    private val clockIsSane: () -> Boolean,
    // Se invoca solo cuando la cadena se acepta ignorando la ventana temporal.
    // Es la única señal observable de que esto actuó en la radio.
    private val onDateBypass: () -> Unit = {}
) : X509TrustManager {

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        try {
            delegate.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            if (clockIsSane() || !CertificateDateFailure.isDateOnly(e)) throw e
            fallbackValidator.validateIgnoringValidityWindow(chain.orEmpty(), authType.orEmpty())
            onDateBypass()
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        delegate.checkClientTrusted(chain, authType)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
}
