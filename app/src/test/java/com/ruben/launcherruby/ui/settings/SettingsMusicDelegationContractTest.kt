package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMusicDelegationContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt"
    ).readText()

    @Test
    fun bindDelegatesBackgroundExactlyOnceInCoordinatorOrder() {
        val bind = KotlinSourceContract.directMethodStatements(controller, "bind")

        assertEquals(1, KotlinSourceContract.occurrences(bind, "backgroundController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "backgroundController.bind(binding)"))
        assertOrdered(
            bind,
            "configureToggle(binding.btnResumeOff, binding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)",
            "configureToggle(binding.btnMusicWidgetOff, binding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)",
            "backgroundController.bind(binding)",
            "configureVinylEffect(binding)",
            "configureWave(binding)",
            "configureMusicProgressStyle(binding)",
            "configureInfoButtons(binding)"
        )
    }

    @Test
    fun dismissDialogsDelegatesBackgroundExactlyOnceAfterFacadeCleanup() {
        val dismissDialogs = KotlinSourceContract.directMethodStatements(controller, "dismissDialogs")

        assertEquals(1, KotlinSourceContract.occurrences(dismissDialogs, "backgroundController.dismissDialogs()"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "backgroundController.dismissDialogs()"))
        assertOrdered(
            dismissDialogs,
            "activeDialog?.dismiss()",
            "activeDialog = null",
            "backgroundController.dismissDialogs()"
        )
    }

    @Test
    fun facadeDoesNotOwnBackgroundProfiledKeys() {
        listOf(
            "Prefs.Key.ANIMATED_BG_MODE",
            "Prefs.Key.MUSIC_BACKGROUND_STYLE",
            "Prefs.Key.MUSIC_CANVAS_BACKGROUND",
            "Prefs.Key.MUSIC_CANVAS_INTENSITY"
        ).forEach { key -> assertFalse(KotlinSourceContract.code(controller).contains(key)) }
    }

    private fun assertOrdered(source: String, vararg expected: String) {
        val normalizedSource = KotlinSourceContract.normalize(source)
        var previousIndex = -1
        expected.forEach { statement ->
            val index = normalizedSource.indexOf(KotlinSourceContract.normalize(statement))
            assertTrue("Missing statement in coordinator: $statement", index >= 0)
            assertTrue("Statement is out of order: $statement", index > previousIndex)
            previousIndex = index
        }
    }
}

internal object KotlinSourceContract {
    fun code(source: String): String = source
        .replace(Regex("/\\*[\\s\\S]*?\\*/"), " ")
        .replace(Regex("//[^\\r\\n]*"), "")

    fun normalize(source: String): String = code(source).replace(Regex("\\s+"), "")

    fun methodBody(source: String, name: String): String {
        val executable = code(source)
        val declaration = Regex("\\bfun\\s+${Regex.escape(name)}\\s*\\(").find(executable)
            ?: error("Missing method $name")
        val openingBrace = executable.indexOf('{', declaration.range.last)
        val expressionStart = executable.indexOf('=', declaration.range.last)
        if (expressionStart >= 0 && (openingBrace < 0 || expressionStart < openingBrace)) {
            val nextMethod = Regex("\\n\\s*(?:(?:private|internal|public|protected)\\s+)?fun\\s+")
                .find(executable, expressionStart + 1)
            return executable.substring(expressionStart, nextMethod?.range?.first ?: executable.length)
        }
        require(openingBrace >= 0) { "Missing body for method $name" }
        return bracedBlock(executable, openingBrace)
    }

    fun lambdaBodyAfter(source: String, anchor: String): String {
        val executable = code(source)
        val anchorIndex = executable.indexOf(anchor)
        require(anchorIndex >= 0) { "Missing lambda anchor $anchor" }
        val openingBrace = executable.indexOf('{', anchorIndex + anchor.length)
        require(openingBrace >= 0) { "Missing lambda body after $anchor" }
        return bracedBlock(executable, openingBrace)
    }

    fun directMethodStatements(source: String, name: String): String =
        directStatements(methodBody(source, name))

    fun directStatements(block: String): String {
        val executable = code(block)
        val direct = StringBuilder(executable.length)
        var depth = 0
        executable.forEach { character ->
            when (character) {
                '{' -> depth++
                '}' -> depth--
                else -> if (depth == 1) direct.append(character)
            }
        }
        return direct.toString()
    }

    fun occurrences(source: String, expected: String): Int {
        val normalizedSource = normalize(source)
        val normalizedExpected = normalize(expected)
        var count = 0
        var startIndex = 0
        while (true) {
            val index = normalizedSource.indexOf(normalizedExpected, startIndex)
            if (index < 0) return count
            count++
            startIndex = index + normalizedExpected.length
        }
    }

    private fun bracedBlock(source: String, openingBrace: Int): String {
        var depth = 0
        for (index in openingBrace until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openingBrace, index + 1)
                }
            }
        }
        error("Unclosed block")
    }
}
