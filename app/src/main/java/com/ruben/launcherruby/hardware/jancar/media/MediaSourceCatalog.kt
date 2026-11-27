package com.ruben.launcherruby.hardware.jancar.media

/**
 * Vocabulario de fuentes de audio del head unit y predicados puros sobre él.
 *
 * Por qué vive fuera de [JancarMediaSourceClient]: ese singleton construye en su
 * inicialización estática un `Binder` con `attachInterface()`, que en tests JVM
 * revienta con "Method attachInterface in android.os.Binder not mocked". Cualquier
 * test que rozara `sourceName()` o `isRadioSource()` arrastraba el `<clinit>` del
 * objeto entero y moría con ExceptionInInitializerError, aunque la función bajo
 * prueba fuese aritmética pura.
 *
 * Mismo patrón que SessionSelector / NotificationAccessPolicy / AutoReturnPolicy:
 * la lógica pura se prueba en la JVM; el IPC se queda en el cliente.
 *
 * Valores verificados contra IMedia del OEM (transacción 7, getActiveMedia()).
 */
object MediaSourceCatalog {

    const val SOURCE_NONE = -1
    const val SOURCE_MUSIC = 0
    const val SOURCE_RADIO = 1
    const val SOURCE_VIDEO = 2
    const val SOURCE_DVD = 4
    const val SOURCE_AUX = 5
    const val SOURCE_BT_MUSIC = 7

    const val PLAY_STATE_UNKNOWN = 0
    const val PLAY_STATE_STOPPED = 1
    const val PLAY_STATE_PAUSED = 2
    const val PLAY_STATE_PLAYING = 3

    fun sourceName(source: Int): String = when (source) {
        SOURCE_NONE -> "NONE"
        SOURCE_MUSIC -> "MUSIC"
        SOURCE_RADIO -> "RADIO"
        SOURCE_VIDEO -> "VIDEO"
        SOURCE_DVD -> "DVD"
        SOURCE_AUX -> "AUX"
        SOURCE_BT_MUSIC -> "BT_MUSIC"
        else -> "UNKNOWN"
    }

    fun isRadioSource(source: Int): Boolean = source == SOURCE_RADIO

    fun isBluetoothMusicSource(source: Int): Boolean = source == SOURCE_BT_MUSIC

    fun isNoMediaSource(source: Int): Boolean = source == SOURCE_NONE
}
