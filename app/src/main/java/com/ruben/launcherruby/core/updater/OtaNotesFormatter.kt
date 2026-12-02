package com.ruben.launcherruby.core.updater

import androidx.core.text.HtmlCompat

/**
 * Transforms GitHub Release markdown bodies into clean [CharSequence] / [android.text.Spanned]
 * instances suitable for vehicle head-unit display, stripping raw Markdown tokens (`#`, `---`, `**`,
 * `> [!NOTE]`) and internal metadata (`versionCode:`).
 */
internal object OtaNotesFormatter {
    private const val MAX_DISPLAY_CHARS = 2400
    private val versionCodePattern = Regex("(?im)^versionCode:\\s*\\d+\\s*$")
    private val headerPattern = Regex("^(#{1,6})\\s*(.*)$")
    private val horizontalRulePattern = Regex("^[ \t]*[-*_]{3,}[ \t]*$")
    private val bulletPattern = Regex("^([ \t]*)[-*]\\s+(.*)$")
    private val quotePattern = Regex("^[ \t]*>[ \t]*(.*)$")
    private val alertTagPattern = Regex("(?i)^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\\]$")
    private val boldPattern = Regex("(\\*\\*|__)(.*?)\\1")
    private val italicPattern = Regex("(?<![*_])([*_])(?![*_])([^*_]+)\\1")
    private val codePattern = Regex("`([^`]+)`")
    private val linkPattern = Regex("\\[([^\\]]+)\\]\\([^)]+\\)")

    fun format(rawNotes: String?): CharSequence {
        if (rawNotes.isNullOrBlank()) return ""
        val cleanInput = prepareInput(rawNotes)
        if (cleanInput.isBlank()) return ""
        val html = buildHtml(cleanInput)
        val spanned = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT)
        return spanned.trimEnd()
    }

    private fun prepareInput(raw: String): String {
        val filtered = raw.lineSequence()
            .filterNot { versionCodePattern.matches(it) }
            .joinToString("\n")
            .trim()
        if (filtered.length <= MAX_DISPLAY_CHARS) return filtered

        val cutoff = filtered.lastIndexOf('\n', MAX_DISPLAY_CHARS).let { idx ->
            if (idx > MAX_DISPLAY_CHARS / 2) idx else MAX_DISPLAY_CHARS
        }
        return filtered.substring(0, cutoff).trimEnd() + "\n\n… (continúa en notas de versión)"
    }

    private fun buildHtml(markdown: String): String {
        val out = StringBuilder()
        var consecutiveBreaks = 0

        fun appendBreak() {
            if (consecutiveBreaks < 2) {
                out.append("<br/>")
                consecutiveBreaks++
            }
        }

        for (line in markdown.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                appendBreak()
                continue
            }
            consecutiveBreaks = 0

            val content = formatLine(line, trimmed) ?: continue
            out.append(content)
            appendBreak()
        }

        return out.toString()
    }

    private fun formatLine(line: String, trimmed: String): String? {
        if (horizontalRulePattern.matches(trimmed)) return ""

        quotePattern.matchEntire(trimmed)?.let { quote ->
            val content = quote.groupValues[1].trim()
            // Suppress GitHub alert markers, e.g. > [!NOTE].
            if (alertTagPattern.matches(content)) return null
            return "<i>${inlineFormat(escapeHtml(content))}</i>"
        }

        headerPattern.matchEntire(trimmed)?.let { header ->
            val content = inlineFormat(escapeHtml(header.groupValues[2].trim()))
            return if (header.groupValues[1].length <= 2) {
                "<big><b>$content</b></big>"
            } else {
                "<b>$content</b>"
            }
        }

        bulletPattern.matchEntire(line)?.let { bullet ->
            val prefix = if (bullet.groupValues[1].length >= 2) "  • " else "• "
            return prefix + inlineFormat(escapeHtml(bullet.groupValues[2].trim()))
        }

        return inlineFormat(escapeHtml(trimmed))
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun inlineFormat(text: String): String {
        val codeSpans = mutableListOf<String>()
        var res = linkPattern.replace(text) { match -> "<b>${match.groupValues[1]}</b>" }
        // Stash inline code spans so bold/italic passes do not mangle snake_case identifiers.
        res = codePattern.replace(res) { match ->
            codeSpans += "<tt>${match.groupValues[1]}</tt>"
            "\uE000CODE${codeSpans.lastIndex}\uE000"
        }
        res = boldPattern.replace(res) { match -> "<b>${match.groupValues[2]}</b>" }
        res = italicPattern.replace(res) { match -> "<i>${match.groupValues[2]}</i>" }
        codeSpans.forEachIndexed { index, span ->
            res = res.replace("\uE000CODE$index\uE000", span)
        }
        return res
    }
}
