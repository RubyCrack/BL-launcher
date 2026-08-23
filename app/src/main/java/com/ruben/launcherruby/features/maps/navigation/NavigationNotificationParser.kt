package com.ruben.launcherruby.features.maps.navigation

/**
 * Parser puro (sin Android, testeable) de los textos de la notificación de navegación de
 * Google Maps. El formato varía por idioma/versión, así que parseamos defensivamente:
 *  - distancia → primer token que parezca distancia en cualquier campo.
 *  - ETA       → primera hora (HH:MM) o "N min".
 *  - maniobra  → por palabras clave (ES/EN), con prioridad (rotonda/u-turn antes que izq/der).
 *  - instrucción → el campo con más texto, quitando la distancia.
 *
 * Clasifica los campos sin propagar texto crudo a los diagnósticos.
 */
object NavigationNotificationParser {

    private val DISTANCE = Regex(
        """\d+(?:[.,]\d+)?\s?(?:km|m|mi|ft|yd|metros|kil[óo]metros)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CLOCK = Regex("""\b\d{1,2}:\d{2}\b""")
    private val MINUTES = Regex("""\b\d+\s?min\b""", RegexOption.IGNORE_CASE)
    private val TRAILING_CONNECTOR = Regex(
        """\s+(?:dentro\s+de|en|in|within)\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(title: String?, text: String?, sub: String?, big: String?): NavigationState.State? =
        (parseResult(title, text, sub, big) as? NavigationParseResult.Success)?.state

    fun parseResult(
        title: String?,
        text: String?,
        sub: String?,
        big: String?
    ): NavigationParseResult {
        val fieldShape = NavigationFieldShape.from(title, text, sub, big)
        val fields = listOfNotNull(title, text, sub, big)
            .map(String::trim)
            .filter(String::isNotEmpty)
        if (fields.isEmpty()) return NavigationParseResult.NotNavigation

        val allText = fields.joinToString(" ")
        val distance = fields.firstNotNullOfOrNull { DISTANCE.find(it)?.value }?.normalizeSpaces().orEmpty()
        val eta = fields.firstNotNullOfOrNull { CLOCK.find(it)?.value }
            ?: fields.firstNotNullOfOrNull { MINUTES.find(it)?.value }
            ?: ""
        val maneuver = inferManeuver(allText)
        val instruction = fields
            .map(::cleanInstruction)
            .filter(::isUsableInstruction)
            .maxByOrNull(::letterCount)
            .orEmpty()
        val explicitArrival = isExplicitArrival(allText)
        val hasManeuverEvidence = maneuver != NavigationState.Maneuver.UNKNOWN

        if (explicitArrival && instruction.isNotBlank()) {
            return success(NavigationState.Maneuver.DESTINATION, distance, instruction, eta)
        }
        if (distance.isBlank()) {
            return if (hasManeuverEvidence) {
                NavigationParseResult.Malformed(
                    NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
                    fieldShape
                )
            } else {
                NavigationParseResult.NotNavigation
            }
        }
        if (instruction.isBlank() && !hasManeuverEvidence) {
            return NavigationParseResult.Malformed(
                NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION,
                fieldShape
            )
        }

        return success(maneuver, distance, instruction, eta)
    }

    private fun success(
        maneuver: NavigationState.Maneuver,
        distance: String,
        instruction: String,
        eta: String
    ): NavigationParseResult.Success = NavigationParseResult.Success(
        NavigationState.State(
            active = true,
            maneuver = maneuver,
            distance = distance,
            instruction = instruction,
            eta = eta
        )
    )

    private fun inferManeuver(value: String): NavigationState.Maneuver {
        val t = value.lowercase()
        return when {
            t.containsAny("rotonda", "glorieta", "roundabout") -> NavigationState.Maneuver.ROUNDABOUT
            t.containsAny("cambio de sentido", "media vuelta", "u-turn", "haz un giro de 180") -> NavigationState.Maneuver.UTURN
            isExplicitArrival(t) -> NavigationState.Maneuver.DESTINATION
            t.containsAny("incorpórate", "incorporate", "merge") -> NavigationState.Maneuver.STRAIGHT
            t.containsAny("izquierda", "left") -> NavigationState.Maneuver.TURN_LEFT
            t.containsAny("derecha", "right") -> NavigationState.Maneuver.TURN_RIGHT
            t.containsAny(
                "recto",
                "continúa",
                "continua",
                "sigue",
                "straight",
                "continue",
                "head"
            ) -> NavigationState.Maneuver.STRAIGHT
            else -> NavigationState.Maneuver.UNKNOWN
        }
    }

    private fun isExplicitArrival(value: String): Boolean = value.lowercase().containsAny(
        "has llegado",
        "hemos llegado",
        "llegaste a tu destino",
        "you have arrived",
        "you've arrived",
        "arrived at your destination"
    )

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }
    private fun String.normalizeSpaces(): String = replace(Regex("""\s+"""), " ").trim()
    private fun letterCount(value: String): Int = value.count(Char::isLetter)

    private fun cleanInstruction(value: String): String = value
        .let { DISTANCE.replace(it, "") }
        .let { CLOCK.replace(it, "") }
        .let { MINUTES.replace(it, "") }
        .normalizeSpaces()
        .trim(' ', '.', '·', '-', '•')
        .let { TRAILING_CONNECTOR.replace(it, "") }
        .trim(' ', '.', '·', '-', '•')

    private fun isUsableInstruction(value: String): Boolean =
        letterCount(value) >= 3 && !value.equals("Google Maps", ignoreCase = true)
}
