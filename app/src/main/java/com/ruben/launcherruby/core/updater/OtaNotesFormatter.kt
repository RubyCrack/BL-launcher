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

            if (horizontalRulePattern.matches(trimmed)) {
                appendBreak()
                continue
            }

            val quoteMatch = quotePattern.matchEntire(trimmed)
            if (quoteMatch != null) {
                val quoteContent = quoteMatch.groupValues[1].trim()
                if (alertTagPattern.matches(quoteContent)) {
                    // Suppress GitHub alert marker, e.g. > [!NOTE]
                    continue
                }
                out.append("<i>").append(inlineFormat(escapeHtml(quoteContent))).append("</i>")
                appendBreak()
                continue
            }

            val headerMatch = headerPattern.matchEntire(trimmed)
            if (headerMatch != null) {
                val level = headerMatch.groupValues[1].length
                val content = inlineFormat(escapeHtml(headerMatch.groupValues[2].trim()))
                if (level <= 2) {
                    out.append("<big><b>").append(content).append("</b></big>")
                } else {
                    out.append("<b>").append(content).append("</b>")
                }
                appendBreak()
                continue
            }

            val bulletMatch = bulletPattern.matchEntire(line)
            if (bulletMatch != null) {
                val indent = bulletMatch.groupValues[1].length
                val content = inlineFormat(escapeHtml(bulletMatch.groupValues[2].trim()))
                if (indent >= 2) {
                    out.append("  • ").append(content)
                } else {
                    out.append("• ").append(content)
                }
                appendBreak()
                continue
            }

            // Normal text line
            out.append(inlineFormat(escapeHtml(trimmed)))
            appendBreak()
        }

        return out.toString()
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun inlineFormat(text: String): String {
        var res = text
        // Links: [Label](url) -> <b>Label</b>
        res = linkPattern.replace(res) { match -> "<b>${match.groupValues[1]}</b>" }
        // Code: `code` -> <tt>code</tt>
        res = codePattern.replace(res) { match -> "<tt>${match.groupValues[1]}</tt>" }
        // Bold: **text** or __text__ -> <b>text</b>
        res = boldPattern.replace(res) { match -> "<b>${match.groupValues[2]}</b>" }
        // Italic: *text* or _text_ -> <i>text</i>
        res = italicPattern.replace(res) { match -> "<i>${match.groupValues[2]}</i>" }
        return res
    }
}
