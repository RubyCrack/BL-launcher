package com.ruben.launcherruby.features.maps.navigation

/**
 * Parser puro (sin Android, testeable) de los textos de la notificación de navegación de
 * Google Maps. El formato varía por idioma/versión, así que parseamos defensivamente:
 *  - distancia → primer token que parezca distancia en cualquier campo.
 *  - ETA       → primera hora (HH:MM) o "N min".
 *  - maniobra  → por palabras clave (ES/EN), con prioridad (rotonda/u-turn antes que izq/der).
 *  - instrucción → el campo con más texto, quitando la distancia.
 *
 * Devuelve null si no parece una notificación de navegación (sin distancia ni instrucción útil).
 */
object NavigationNotificationParser {

    private val DISTANCE = Regex(
        """\d+(?:[.,]\d+)?\s?(?:km|m|mi|ft|yd|metros|kil[óo]metros)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CLOCK = Regex("""\b\d{1,2}:\d{2}\b""")
    private val MINUTES = Regex("""\b\d+\s?min\b""", RegexOption.IGNORE_CASE)

    fun parse(title: String?, text: String?, sub: String?, big: String?): NavigationState.State? {
        val campos = listOfNotNull(title, text, sub, big).map { it.trim() }.filter { it.isNotEmpty() }
        if (campos.isEmpty()) return null

        val distancia = campos.firstNotNullOfOrNull { DISTANCE.find(it)?.value }?.normalizarEspacios() ?: ""
        val eta = campos.firstNotNullOfOrNull { CLOCK.find(it)?.value }
            ?: campos.firstNotNullOfOrNull { MINUTES.find(it)?.value }
            ?: ""

        // Instrucción: el campo con más letras, sin la distancia. Preferimos text/title sobre sub.
        val instruccion = campos
            .sortedByDescending { contarLetras(it) }
            .firstOrNull { contarLetras(it) >= 3 }
            ?.let { DISTANCE.replace(it, "").normalizarEspacios() }
            ?.trim(' ', '·', '-', '•')
            ?: ""

        if (distancia.isBlank() && instruccion.isBlank()) return null

        val maniobra = inferirManiobra(campos.joinToString(" "))
        return NavigationState.State(
            active = true,
            maneuver = maniobra,
            distance = distancia,
            instruction = instruccion,
            eta = eta
        )
    }

    private fun inferirManiobra(texto: String): NavigationState.Maneuver {
        val t = texto.lowercase()
        return when {
            t.containsAny("rotonda", "glorieta", "roundabout") -> NavigationState.Maneuver.ROUNDABOUT
            t.containsAny("cambio de sentido", "media vuelta", "u-turn", "haz un giro de 180") -> NavigationState.Maneuver.UTURN
            t.containsAny("has llegado", "llegar", "destino", "arrive", "destination") -> NavigationState.Maneuver.DESTINATION
            t.containsAny("izquierda", "left") -> NavigationState.Maneuver.TURN_LEFT
            t.containsAny("derecha", "right") -> NavigationState.Maneuver.TURN_RIGHT
            t.containsAny("recto", "continúa", "continua", "sigue", "straight", "continue", "head") -> NavigationState.Maneuver.STRAIGHT
            else -> NavigationState.Maneuver.UNKNOWN
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }
    private fun String.normalizarEspacios(): String = this.replace(Regex("""\s+"""), " ").trim()
    private fun contarLetras(s: String): Int = s.count { it.isLetter() }
}
