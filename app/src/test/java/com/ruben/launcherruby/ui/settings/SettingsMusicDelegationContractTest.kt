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
    private val presentationController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicPresentationController.kt"
    ).readText()

    @Test
    fun bindDelegatesEachMusicDomainExactlyOnceInCoordinatorOrder() {
        val bind = KotlinSourceContract.directMethodStatements(controller, "bind")

        assertEquals(1, KotlinSourceContract.occurrences(bind, "backgroundController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "backgroundController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(bind, "presentationController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "presentationController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(bind, "waveController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "waveController.bind(binding)"))
        assertOrdered(
            bind,
            "backgroundController.bind(binding)",
            "presentationController.bind(binding)",
            "waveController.bind(binding)"
        )
    }

    @Test
    fun dismissDialogsDelegatesBackgroundThenWaveExactlyOnce() {
        val dismissDialogs = KotlinSourceContract.directMethodStatements(controller, "dismissDialogs")

        assertEquals(1, KotlinSourceContract.occurrences(dismissDialogs, "backgroundController.dismissDialogs()"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "backgroundController.dismissDialogs()"))
        assertEquals(1, KotlinSourceContract.occurrences(dismissDialogs, "waveController.dismissDialogs()"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "waveController.dismissDialogs()"))
        assertOrdered(
            dismissDialogs,
            "backgroundController.dismissDialogs()",
            "waveController.dismissDialogs()"
        )
    }

    @Test
    fun permissionCallbackDelegatesToWaveExactlyOnce() {
        val permissionGranted = KotlinSourceContract.directMethodStatements(
            controller,
            "onRecordAudioPermissionGranted"
        )

        assertEquals(1, KotlinSourceContract.occurrences(permissionGranted, "waveController.onRecordAudioPermissionGranted()"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "waveController.onRecordAudioPermissionGranted()"))
    }

    @Test
    fun facadeOnlyCoordinatesMusicDelegates() {
        listOf(
            "Prefs.Key.ANIMATED_BG_MODE",
            "Prefs.Key.MUSIC_BACKGROUND_STYLE",
            "Prefs.Key.MUSIC_CANVAS_BACKGROUND",
            "Prefs.Key.MUSIC_CANVAS_INTENSITY",
            "Prefs.Key.AUTO_RESUME",
            "Prefs.Key.SHOW_MUSIC_WIDGET",
            "Prefs.Key.VINYL_EFFECT",
            "Prefs.Key.MUSIC_PROGRESS_STYLE",
            "Prefs.Key.WAVE_MODE",
            "WeakReference",
            "AlertDialog",
            "requestPermissions",
            "checkSelfPermission",
            "setOnClickListener"
        ).forEach { key -> assertFalse(KotlinSourceContract.code(controller).contains(key)) }
    }

    @Test
    fun presentationOwnsOnlyPresentationPreferencesAndTrueShuffleAction() {
        val presentationCode = KotlinSourceContract.code(presentationController)
        val expectedPreferences = setOf(
            "Prefs.Key.AUTO_RESUME",
            "Prefs.Key.SHOW_MUSIC_WIDGET",
            "Prefs.Key.VINYL_EFFECT",
            "Prefs.Key.MUSIC_PROGRESS_STYLE"
        )
        val ownedPreferences = Regex("Prefs\\.Key\\.[A-Z_]+")
            .findAll(presentationCode)
            .map { it.value }
            .toSet()

        assertEquals(expectedPreferences, ownedPreferences)
        assertTrue(presentationCode.contains("Intent.ACTION_VIEW"))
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
    fun code(source: String): String {
        val result = StringBuilder(source.length)
        var state = LexicalState.CODE
        var blockCommentDepth = 0
        var index = 0

        fun mask(length: Int) {
            repeat(length) { offset ->
                val character = source[index + offset]
                result.append(if (character == '\n' || character == '\r') character else ' ')
            }
            index += length
        }

        while (index < source.length) {
            val character = source[index]
            when (state) {
                LexicalState.CODE -> when {
                    source.startsWith("//", index) -> {
                        mask(2)
                        state = LexicalState.LINE_COMMENT
                    }
                    source.startsWith("/*", index) -> {
                        mask(2)
                        blockCommentDepth = 1
                        state = LexicalState.BLOCK_COMMENT
                    }
                    source.startsWith("\"\"\"", index) -> {
                        mask(3)
                        state = LexicalState.MULTILINE_STRING
                    }
                    character == '"' -> {
                        mask(1)
                        state = LexicalState.STRING
                    }
                    character == '\'' -> {
                        mask(1)
                        state = LexicalState.CHARACTER
                    }
                    else -> {
                        result.append(character)
                        index++
                    }
                }
                LexicalState.LINE_COMMENT -> {
                    if (character == '\n' || character == '\r') {
                        result.append(character)
                        index++
                        state = LexicalState.CODE
                    } else {
                        mask(1)
                    }
                }
                LexicalState.BLOCK_COMMENT -> when {
                    source.startsWith("/*", index) -> {
                        mask(2)
                        blockCommentDepth++
                    }
                    source.startsWith("*/", index) -> {
                        mask(2)
                        blockCommentDepth--
                        if (blockCommentDepth == 0) state = LexicalState.CODE
                    }
                    else -> mask(1)
                }
                LexicalState.STRING -> when {
                    character == '\\' && index + 1 < source.length -> mask(2)
                    character == '"' -> {
                        mask(1)
                        state = LexicalState.CODE
                    }
                    else -> mask(1)
                }
                LexicalState.MULTILINE_STRING -> {
                    if (source.startsWith("\"\"\"", index)) {
                        mask(3)
                        state = LexicalState.CODE
                    } else {
                        mask(1)
                    }
                }
                LexicalState.CHARACTER -> when {
                    character == '\\' && index + 1 < source.length -> mask(2)
                    character == '\'' -> {
                        mask(1)
                        state = LexicalState.CODE
                    }
                    else -> mask(1)
                }
            }
        }
        return result.toString()
    }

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

    private enum class LexicalState {
        CODE,
        LINE_COMMENT,
        BLOCK_COMMENT,
        STRING,
        MULTILINE_STRING,
        CHARACTER
    }
}
