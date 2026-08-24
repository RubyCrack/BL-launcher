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
    private val knownAlert = Regex(
        """\broad\s+hazard\b|\bhazard\s+(?:ahead|reported|on|at|in|near)\b|\b(?:heavy|slow|stopped)\s+traffic\b|\btraffic\s+(?:ahead|reported|jam|congestion|on|at|in|near)\b|\bpolice\s+(?:ahead|reported|on|at|in|near)\b|\b(?:stopped|stalled|disabled)\s+vehicle\b|\bvehicle\s+(?:stopped|stalled|disabled)\b|\b(?:accident|crash)\s*(?:(?:ahead|reported|on|at|in|near)\b|[:,;-])|\bpeligro\s+(?:en|reportado|cerca|delante)\b|\btr[aá]fico\s+(?:intenso|denso|detenido|lento|en|cerca|delante)\b|\bpolic[ií]a\s+(?:reportada|reportado|en|cerca|delante)\b|\b(?:veh[ií]culo|coche)\s+(?:detenido|parado|averiado)\b|\b(?:accidente|choque)\s*(?:(?:reportado|en|cerca|delante)\b|[:,;-])""",
        RegexOption.IGNORE_CASE
    )
    private val knownAlertLabel = Regex(
        """\s*(?:road\s+hazard|hazard|traffic|police|accident|crash|peligro|tr[aá]fico|polic[ií]a|accidente|choque)\s*[.!]?\s*""",
        RegexOption.IGNORE_CASE
    )
    private val roundaboutRoute = Regex(
        """\b(?:rotonda|glorieta|roundabout)\b""",
        RegexOption.IGNORE_CASE
    )
    private val uTurnRoute = Regex(
        """\b(?:cambio\s+de\s+sentido|media\s+vuelta|u-turn|giro\s+de\s+180)\b""",
        RegexOption.IGNORE_CASE
    )
    private val mergeRoute = Regex(
        """\b(?:merge|incorp[oó]rate|incorp[oó]rese)\b""",
        RegexOption.IGNORE_CASE
    )
    private val leftRoute = directionalRouteRegex("left", "izquierda")
    private val rightRoute = directionalRouteRegex("right", "derecha")
    private val mergeLeftRoute = mergeDirectionRegex("left", "izquierda")
    private val mergeRightRoute = mergeDirectionRegex("right", "derecha")
    private val straightRoute = Regex(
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
        if (maneuver == NavigationState.Maneuver.UNKNOWN) {
            return NavigationParseResult.NotNavigation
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
        return when {
            roundaboutRoute.containsMatchIn(value) -> NavigationState.Maneuver.ROUNDABOUT
            uTurnRoute.containsMatchIn(value) -> NavigationState.Maneuver.UTURN
            isExplicitArrival(value) -> NavigationState.Maneuver.DESTINATION
            mergeLeftRoute.containsMatchIn(value) -> NavigationState.Maneuver.TURN_LEFT
            mergeRightRoute.containsMatchIn(value) -> NavigationState.Maneuver.TURN_RIGHT
            leftRoute.containsMatchIn(value) -> NavigationState.Maneuver.TURN_LEFT
            rightRoute.containsMatchIn(value) -> NavigationState.Maneuver.TURN_RIGHT
            mergeRoute.containsMatchIn(value) -> NavigationState.Maneuver.STRAIGHT
            straightRoute.containsMatchIn(value) -> NavigationState.Maneuver.STRAIGHT
            else -> NavigationState.Maneuver.UNKNOWN
        }
    }

    private fun directionalRouteRegex(english: String, spanish: String): Regex = Regex(
        """\b(?:turn|bear)\s+(?:(?:slight|sharp)(?:ly)?\s+)?(?:to\s+the\s+)?$english\b|\b(?:slight|sharp)\s+$english\b|\bkeep\s+$english\b|\bexit\s+(?:to\s+the\s+)?$english\b|\b(?:take|use)\b[^.!?\n]{0,40}\bexit\b[^.!?\n]{0,20}\b$english\b|\b(?:gira|gire|giro|dobla|doble)\b[^.!?\n]{0,32}\b$spanish\b|\b(?:ligeramente|pronunciad[ao](?:mente)?)\s+(?:a\s+la\s+)?$spanish\b|\bmant[eé]n(?:te|gase)\s+(?:a\s+la\s+)?$spanish\b|\bsalida\s+(?:a\s+la\s+)?$spanish\b|\b(?:toma|tome|usa|utiliza|sal)\b[^.!?\n]{0,40}\b(?:salida\b[^.!?\n]{0,20})?$spanish\b""",
        RegexOption.IGNORE_CASE
    )

    private fun mergeDirectionRegex(english: String, spanish: String): Regex = Regex(
        """\b(?:merge|incorp[oó]rate|incorp[oó]rese)\b[^.!?\n]{0,24}\b(?:$english|$spanish)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun isKnownAlert(value: String): Boolean =
        knownAlert.containsMatchIn(value) || knownAlertLabel.matches(value)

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
