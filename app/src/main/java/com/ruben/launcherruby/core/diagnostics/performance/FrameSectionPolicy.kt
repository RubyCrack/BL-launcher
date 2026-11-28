package com.ruben.launcherruby.core.diagnostics.performance

/**
 * Decide el apartado ("section") al que el FrameMetricsLogger atribuye los frames.
 *
 * El apartado es un ESTADO de pantalla completa mutuamente excluyente: el modo de Home activo
 * (dashboard = modo Card / classic / performance) más el overlay de la phone card, que gana cuando
 * está visible. Exactamente uno está activo a la vez, así que la atribución es honesta.
 *
 * NO se separan mapa / música / fondo animado: co-renderizan en el MISMO frame de ventana, así que
 * atribuir ese frame a uno solo falsearía la medida (un frame "mapa" incluiría también el coste de
 * la música y del fondo). El etiquetado por evento es además "pegajoso" entre frames, lo que haría
 * esa separación aún menos fiable. Por eso medimos por estado de pantalla, no por sub-elemento.
 */
internal object FrameSectionPolicy {
    const val SECTION_DASHBOARD = "dashboard"   // modo Card
    const val SECTION_DASHBOARD_FREEFORM = "dashboard_freeform" // modo Card con mapa externo Freeform
    const val SECTION_CLASSIC = "classic"
    const val SECTION_PERFORMANCE = "performance"
    const val SECTION_PHONE_CARD = "phone_card"

    /** La phone card es un overlay del modo Card y gana cuando está visible; si no, el modo de Home. */
    fun resolve(phoneCardVisible: Boolean, homeSection: String): String =
        if (phoneCardVisible) SECTION_PHONE_CARD else homeSection
}
