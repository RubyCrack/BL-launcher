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
    private val KNOWN_ALERT = Regex(
        """\broad\s+hazard\b|\bhazard\s+(?:ahead|reported|on|at|in|near)\b|\b(?:heavy|slow|stopped)\s+traffic\b|\btraffic\s+(?:ahead|reported|jam|congestion|on|at|in|near)\b|\bpolice\s+(?:ahead|reported|on|at|in|near)\b|\b(?:stopped|stalled|disabled)\s+vehicle\b|\bvehicle\s+(?:stopped|stalled|disabled)\b|\b(?:accident|crash)\s*(?:(?:ahead|reported|on|at|in|near)\b|[:,;-])|\bpeligro\s+(?:en|reportado|cerca|delante)\b|\btr[aá]fico\s+(?:intenso|denso|detenido|lento|en|cerca|delante)\b|\bpolic[ií]a\s+(?:reportada|reportado|en|cerca|delante)\b|\b(?:veh[ií]culo|coche)\s+(?:detenido|parado|averiado)\b|\b(?:accidente|choque)\s*(?:(?:reportado|en|cerca|delante)\b|[:,;-])""",
        RegexOption.IGNORE_CASE
    )
    private val KNOWN_ALERT_LABEL = Regex(
        """\s*(?:road\s+hazard|hazard|traffic|police|accident|crash|peligro|tr[aá]fico|polic[ií]a|accidente|choque)\s*[.!]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val ROUNDABOUT_ROUTE = Regex(
        """\b(?:rotonda|glorieta|roundabout)\b""",
        RegexOption.IGNORE_CASE
    )
    private val UTURN_ROUTE = Regex(
        """\b(?:cambio\s+de\s+sentido|media\s+vuelta|u-turn|giro\s+de\s+180)\b""",
        RegexOption.IGNORE_CASE
    )
    private val MERGE_ROUTE = Regex(
        """\b(?:merge|incorp[oó]rate|incorp[oó]rese)\b""",
        RegexOption.IGNORE_CASE
    )
    private val LEFT_ROUTE = directionalRouteRegex("left", "izquierda")
    private val RIGHT_ROUTE = directionalRouteRegex("right", "derecha")
    private val STRAIGHT_ROUTE = Regex(
        """\b(?:straight|recto)\b|\b(?:continue|go)\s+(?:straight|on|onto|along|toward|towards|for)\b|\b(?:contin[uú]a|sigue)\s+(?:recto|por|en|hacia)\b|\bhead\s+(?:straight|north(?:east|west)?|south(?:east|west)?|east|west|on|onto|along|toward|towards)\b""",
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
        if (fields.any(::isKnownAlert)) return NavigationParseResult.NotNavigation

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
        if (instruction.isBlank()) {
            return NavigationParseResult.Malformed(
                NavigationParseResult.Malformed.Reason.MISSING_INSTRUCTION,
                fieldShape
            )
        }
        if (!hasManeuverEvidence) return NavigationParseResult.NotNavigation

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
        return when {
            ROUNDABOUT_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.ROUNDABOUT
            UTURN_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.UTURN
            isExplicitArrival(value) -> NavigationState.Maneuver.DESTINATION
            MERGE_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.STRAIGHT
            LEFT_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.TURN_LEFT
            RIGHT_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.TURN_RIGHT
            STRAIGHT_ROUTE.containsMatchIn(value) -> NavigationState.Maneuver.STRAIGHT
            else -> NavigationState.Maneuver.UNKNOWN
        }
    }

    private fun directionalRouteRegex(english: String, spanish: String): Regex = Regex(
        """\b(?:turn|bear)\s+(?:(?:slight|sharp)(?:ly)?\s+)?(?:to\s+the\s+)?$english\b|\b(?:slight|sharp)\s+$english\b|\bkeep\s+$english\b|\bexit\s+(?:to\s+the\s+)?$english\b|\b(?:take|use)\b[^.!?\n]{0,40}\bexit\b[^.!?\n]{0,20}\b$english\b|\b(?:gira|gire|giro|dobla|doble)\b[^.!?\n]{0,32}\b$spanish\b|\b(?:ligeramente|pronunciad[ao](?:mente)?)\s+(?:a\s+la\s+)?$spanish\b|\bmant[eé]n(?:te|gase)\s+(?:a\s+la\s+)?$spanish\b|\bsalida\s+(?:a\s+la\s+)?$spanish\b|\b(?:toma|tome|usa|utiliza|sal)\b[^.!?\n]{0,40}\b(?:salida\b[^.!?\n]{0,20})?$spanish\b""",
        RegexOption.IGNORE_CASE
    )

    private fun isKnownAlert(value: String): Boolean =
        KNOWN_ALERT.containsMatchIn(value) || KNOWN_ALERT_LABEL.matches(value)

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
