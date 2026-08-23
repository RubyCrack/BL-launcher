package com.ruben.launcherruby.features.maps.navigation

/** Parses Waze notification text without applying Google Maps-specific assumptions. */
object WazeNavigationNotificationParser {

    private val distance = Regex(
        """\d+(?:[.,]\d+)?\s?(?:km|m|mi|ft|yd|metros|kil[oó]metros)\b""",
        RegexOption.IGNORE_CASE
    )
    private val clock = Regex("""\b\d{1,2}:\d{2}\b""")
    private val minutes = Regex("""\b\d+\s?min\b""", RegexOption.IGNORE_CASE)
    private val trailingConnector = Regex(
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
        val maneuver = inferManeuver(allText)
        val routeDistance = fields.firstNotNullOfOrNull { distance.find(it)?.value }
            ?.normalizeSpaces()
            .orEmpty()
        val explicitArrival = isExplicitArrival(allText)
        if (routeDistance.isBlank() && !explicitArrival) {
            return if (maneuver != NavigationState.Maneuver.UNKNOWN) {
                NavigationParseResult.Malformed(
                    NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
                    fieldShape
                )
            } else {
                NavigationParseResult.NotNavigation
            }
        }

        val instruction = fields
            .filterNot { it.equals("Waze", ignoreCase = true) }
            .maxByOrNull(::letterCount)
            ?.let(::cleanInstruction)
            .orEmpty()
        if (instruction.isBlank()) {
            return NavigationParseResult.Malformed(
                NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION,
                fieldShape
            )
        }

        val eta = fields.firstNotNullOfOrNull { clock.find(it)?.value }
            ?: fields.firstNotNullOfOrNull { minutes.find(it)?.value }
            ?: ""

        return NavigationParseResult.Success(
            NavigationState.State(
                active = true,
                maneuver = maneuver,
                distance = routeDistance,
                instruction = instruction,
                eta = eta
            )
        )
    }

    private fun inferManeuver(value: String): NavigationState.Maneuver {
        val normalized = value.lowercase()
        return when {
            normalized.containsAny("rotonda", "glorieta", "roundabout") -> NavigationState.Maneuver.ROUNDABOUT
            normalized.containsAny("cambio de sentido", "media vuelta", "u-turn", "giro de 180") -> NavigationState.Maneuver.UTURN
            normalized.containsAny("has llegado", "destino", "arrive", "destination") -> NavigationState.Maneuver.DESTINATION
            normalized.containsAny("izquierda", "left") -> NavigationState.Maneuver.TURN_LEFT
            normalized.containsAny("derecha", "right") -> NavigationState.Maneuver.TURN_RIGHT
            normalized.containsAny("recto", "continua", "continúa", "straight", "continue", "head") -> NavigationState.Maneuver.STRAIGHT
            else -> NavigationState.Maneuver.UNKNOWN
        }
    }

    private fun isExplicitArrival(value: String): Boolean {
        val normalized = value.lowercase()
        return normalized.containsAny(
            "has llegado",
            "hemos llegado",
            "you have arrived",
            "you've arrived",
            "arrived at your destination"
        )
    }

    private fun String.containsAny(vararg values: String): Boolean = values.any(this::contains)
    private fun String.normalizeSpaces(): String = replace(Regex("""\s+"""), " ").trim()
    private fun letterCount(value: String): Int = value.count(Char::isLetter)

    private fun cleanInstruction(value: String): String = distance.replace(value, "")
        .normalizeSpaces()
        .trim(' ', '.', '\u00b7', '-', '\u2022')
        .let { trailingConnector.replace(it, "") }
        .trim(' ', '.', '\u00b7', '-', '\u2022')
}
