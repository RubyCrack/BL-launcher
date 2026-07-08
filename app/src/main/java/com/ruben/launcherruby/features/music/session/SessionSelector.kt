package com.ruben.launcherruby.features.music.session

/**
 * Selección de la sesión de audio activa, extraída de MusicManager como función pura.
 *
 * MusicManager es un "God-manager" con estado mutable tocado desde tres dispatchers; su lógica
 * más regresada históricamente ha sido "qué sesión represento" (el caso preferido=radio mientras
 * suena Bluetooth, y la radio nativa surfaceada por un proxy OEM). Esa política vivía enredada con
 * tipos de Android (MediaController, MediaSessionManager) y un singleton estático
 * (JancarMediaSourceClient), por lo que no podía cubrirse con tests sin un dispositivo.
 *
 * Aquí la política es pura: el caller clasifica cada candidato (paquete, si está reproduciendo, si
 * es una fuente Bluetooth nativa) y SessionSelector aplica el orden de prioridad. Testeable en JVM
 * sin Robolectric, igual que LocationFusionEngine. Sin cambio de comportamiento respecto a la
 * antigua seleccionarSesionActiva().
 */
internal object SessionSelector {

    /**
     * Un candidato a sesión activa.
     *
     * @param payload el objeto del caller a devolver si se elige (en prod: el MediaController;
     *   en tests: un String). SessionSelector nunca lo inspecciona.
     * @param packageName paquete que publica la sesión.
     * @param isActive la sesión está reproduciendo o buffering.
     * @param isNativeBluetoothSource el paquete es una fuente de audio Bluetooth nativa del OEM.
     * @param isOemProxySource el paquete es un proxy OEM (services/bluetooth/music) que puede
     *   surfacear la radio FM nativa.
     * @param isNativeRadioSource el paquete es una app de radio nativa.
     */
    data class Candidate<out T>(
        val payload: T,
        val packageName: String?,
        val isActive: Boolean,
        val isNativeBluetoothSource: Boolean,
        val isOemProxySource: Boolean = false,
        val isNativeRadioSource: Boolean = false
    )

    /**
     * Elige la sesión que el widget debe representar, o null si no hay candidatos válidos.
     *
     * @param preferredPackage paquete preferido por el usuario (MUSICA_PKG_PREF).
     * @param preferredIsNativeRadio el paquete preferido es una app de radio nativa.
     * @param radioActiveNative el head unit reporta la radio nativa como fuente real (IMedia).
     */
    fun <T> select(
        candidates: List<Candidate<T>>,
        preferredPackage: String?,
        preferredIsNativeRadio: Boolean,
        radioActiveNative: Boolean
    ): T? {
        // Proteger "preferido=radio pero suena BT": si el preferido es radio nativa y la fuente real
        // NO es la radio, descartamos las sesiones de fuente BT para no mostrar Bluetooth como radio.
        // Si la radio SÍ es la fuente real, su sesión la publica un proxy OEM (que puede ser el de
        // Bluetooth): NO la filtramos —la queremos seleccionar y reetiquetar como "Radio".
        val protegerRadioNativa = preferredIsNativeRadio && !radioActiveNative
        val selectables = candidates.filterNot {
            protegerRadioNativa && it.isNativeBluetoothSource
        }

        val chosen = selectables.firstOrNull { it.packageName == preferredPackage && it.isActive }
            // Cuando IMedia confirma que la fuente real es la radio nativa, su sesión la publica un
            // proxy OEM (services/bluetooth/music) cuyo packageName ≠ paquete de radio preferido →
            // la regla "preferido activo" no la captura. Sin esta prioridad, una sesión activa
            // residual (p.ej. Spotify) podría ganar por la regla "primer activo" y el widget mostraría
            // la app equivocada mientras suena la radio. Por eso el proxy/radio activo va ANTES.
            ?: selectables.firstOrNull {
                radioActiveNative && it.isActive && (it.isOemProxySource || it.isNativeRadioSource)
            }
            // Separación Jancar/OEM vs apps normales: una app estándar (Spotify, Deezer, RockFM…)
            // que está reproduciendo gana al proxy OEM / fuente nativa. Sin esto, desde que el proxy
            // OEM registra IMediaInfoCallback publica una sesión "activa" con metadata vacía que,
            // por orden de lista, robaba el "primer activo" y el widget mostraba "Sin reproducción".
            // La radio real ya se resolvió arriba (radioActiveNative); aquí solo priorizamos apps.
            ?: selectables.firstOrNull {
                it.isActive && !it.isOemProxySource && !it.isNativeRadioSource && !it.isNativeBluetoothSource
            }
            ?: selectables.firstOrNull { it.isActive }
            ?: selectables.firstOrNull { it.packageName == preferredPackage }
            ?: selectables.firstOrNull()

        return chosen?.payload
    }
}
