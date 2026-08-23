package com.ruben.launcherruby.features.maps.navigation

sealed class NavigationParseResult {
    data class Success(val state: NavigationState.State) : NavigationParseResult()

    object NotNavigation : NavigationParseResult()

    data class Malformed(
        val reason: Reason,
        val fieldShape: NavigationFieldShape
    ) : NavigationParseResult() {
        enum class Reason {
            MISSING_DISTANCE,
            MISSING_INSTRUCTION
        }
    }
}

/** Privacy-safe notification field metadata for diagnostics. */
data class NavigationFieldShape(
    val titlePresent: Boolean,
    val titleLength: Int,
    val textPresent: Boolean,
    val textLength: Int,
    val subPresent: Boolean,
    val subLength: Int,
    val bigPresent: Boolean,
    val bigLength: Int
) {
    fun safeSummary(): String = listOf(
        "title=${safeValue(titlePresent, titleLength)}",
        "text=${safeValue(textPresent, textLength)}",
        "sub=${safeValue(subPresent, subLength)}",
        "big=${safeValue(bigPresent, bigLength)}"
    ).joinToString(",")

    private fun safeValue(present: Boolean, length: Int): String =
        if (present) "present:$length" else "missing:0"

    companion object {
        const val MAX_RECORDED_LENGTH = 64

        fun from(title: String?, text: String?, sub: String?, big: String?): NavigationFieldShape =
            NavigationFieldShape(
                titlePresent = title != null,
                titleLength = boundedLength(title),
                textPresent = text != null,
                textLength = boundedLength(text),
                subPresent = sub != null,
                subLength = boundedLength(sub),
                bigPresent = big != null,
                bigLength = boundedLength(big)
            )

        private fun boundedLength(value: String?): Int = value?.length?.coerceAtMost(MAX_RECORDED_LENGTH) ?: 0
    }
}
