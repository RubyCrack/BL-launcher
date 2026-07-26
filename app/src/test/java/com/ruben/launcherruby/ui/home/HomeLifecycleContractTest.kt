package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeLifecycleContractTest {
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun onStop_delegatesStoppedStateAndVisibleWorkRelease() {
        val body = methodBody("onStop")

        body.assertCall("stagedStartupController", "onStopped")
        body.assertCall("musicProgressController", "detener")
        body.assertCall("viewModel", "desregistrarTelemetria")
        body.assertCall("mapManager", "detener")
    }

    @Test
    fun onPause_delegatesPausedStateToHomeControllers() {
        val body = methodBody("onPause")

        body.assertCall("stagedStartupController", "onPaused")
        body.assertCall("musicManager", "onHomeForegroundChanged", "false")
        body.assertCall("vinylController", "onPause")
        body.assertCall("albumArtController", "onPause")
        body.assertCall("mapFusionController", "stop")
        body.assertCall("phoneCardController", "stop")
        body.assertCall("radioWaveController", "detener")
        body.assertCall("mapManager", "pausar")
    }

    @Test
    fun onDestroy_delegatesPermanentReleaseToOwningControllers() {
        val body = methodBody("onDestroy")

        body.assertCall("stagedStartupController", "onDestroyed")
        body.assertCall("needleSweepController", "cancel")
        body.assertCall("vinylController", "onDestroy")
        body.assertCall("albumArtController", "onDestroy")
        body.assertCall("musicProgressController", "detener")
        body.assertCall("mapPresentationController", "clear")
        body.assertCall("autoLaunchController", "destroy")
    }

    @Test
    fun onTrimMemory_delegatesRegenerableResourceRelease() {
        val body = methodBody("onTrimMemory")

        body.assertCall("mapManager", "bajaMemoria")
        body.assertCall("albumArtController", "onTrimMemory")
    }

    @Test
    fun onLowMemory_delegatesSevereResourceRelease() {
        val body = methodBody("onLowMemory")

        body.assertCall("mapManager", "bajaMemoria")
        body.assertCall("albumArtController", "onTrimMemory")
    }

    private fun methodBody(methodName: String): String {
        val signature = Regex(
            """override\s+fun\s+${Regex.escape(methodName)}\s*\([^)]*\)\s*\{"""
        ).find(homeActivity)
        requireNotNull(signature) { "Missing HomeActivity.$methodName override" }
        val openingBrace = homeActivity.indexOf('{', signature.range.first)
        require(openingBrace >= 0) { "Missing body for HomeActivity.$methodName" }

        var depth = 0
        var index = openingBrace
        var state = ScanState.CODE
        while (index < homeActivity.length) {
            val current = homeActivity[index]
            val next = homeActivity.getOrNull(index + 1)
            when (state) {
                ScanState.CODE -> when {
                    current == '/' && next == '/' -> {
                        state = ScanState.LINE_COMMENT
                        index++
                    }
                    current == '/' && next == '*' -> {
                        state = ScanState.BLOCK_COMMENT
                        index++
                    }
                    current == '"' && homeActivity.startsWith("\"\"\"", index) -> {
                        state = ScanState.TRIPLE_QUOTED_STRING
                        index += 2
                    }
                    current == '"' -> state = ScanState.STRING
                    current == '\'' -> state = ScanState.CHAR
                    current == '{' -> depth++
                    current == '}' -> {
                        depth--
                        if (depth == 0) {
                            return homeActivity.substring(openingBrace + 1, index).codeOnly()
                        }
                    }
                }
                ScanState.LINE_COMMENT -> if (current == '\n') state = ScanState.CODE
                ScanState.BLOCK_COMMENT -> if (current == '*' && next == '/') {
                    state = ScanState.CODE
                    index++
                }
                ScanState.STRING -> when {
                    current == '\\' -> index++
                    current == '"' -> state = ScanState.CODE
                }
                ScanState.TRIPLE_QUOTED_STRING -> {
                    if (homeActivity.startsWith("\"\"\"", index)) {
                        state = ScanState.CODE
                        index += 2
                    }
                }
                ScanState.CHAR -> when {
                    current == '\\' -> index++
                    current == '\'' -> state = ScanState.CODE
                }
            }
            index++
        }
        error("Unclosed body for HomeActivity.$methodName")
    }

    private fun String.codeOnly(): String {
        val code = StringBuilder(length)
        var index = 0
        var state = ScanState.CODE
        while (index < length) {
            val current = this[index]
            val next = getOrNull(index + 1)
            when (state) {
                ScanState.CODE -> when {
                    current == '/' && next == '/' -> {
                        code.append("  ")
                        state = ScanState.LINE_COMMENT
                        index++
                    }
                    current == '/' && next == '*' -> {
                        code.append("  ")
                        state = ScanState.BLOCK_COMMENT
                        index++
                    }
                    current == '"' && startsWith("\"\"\"", index) -> {
                        code.append("   ")
                        state = ScanState.TRIPLE_QUOTED_STRING
                        index += 2
                    }
                    current == '"' -> {
                        code.append(' ')
                        state = ScanState.STRING
                    }
                    current == '\'' -> {
                        code.append(' ')
                        state = ScanState.CHAR
                    }
                    else -> code.append(current)
                }
                ScanState.LINE_COMMENT -> {
                    code.append(if (current == '\n') '\n' else ' ')
                    if (current == '\n') state = ScanState.CODE
                }
                ScanState.BLOCK_COMMENT -> {
                    code.append(if (current == '\n') '\n' else ' ')
                    if (current == '*' && next == '/') {
                        code.append(' ')
                        state = ScanState.CODE
                        index++
                    }
                }
                ScanState.STRING -> when {
                    current == '\\' && next != null -> {
                        code.append("  ")
                        index++
                    }
                    current == '"' -> {
                        code.append(' ')
                        state = ScanState.CODE
                    }
                    else -> code.append(if (current == '\n') '\n' else ' ')
                }
                ScanState.TRIPLE_QUOTED_STRING -> {
                    if (startsWith("\"\"\"", index)) {
                        code.append("   ")
                        state = ScanState.CODE
                        index += 2
                    } else {
                        code.append(if (current == '\n') '\n' else ' ')
                    }
                }
                ScanState.CHAR -> when {
                    current == '\\' && next != null -> {
                        code.append("  ")
                        index++
                    }
                    current == '\'' -> {
                        code.append(' ')
                        state = ScanState.CODE
                    }
                    else -> code.append(if (current == '\n') '\n' else ' ')
                }
            }
            index++
        }
        return code.toString()
    }

    private fun String.assertCall(
        receiver: String,
        method: String,
        argument: String = """[^)]*"""
    ) {
        val call = Regex(
            """\b${Regex.escape(receiver)}\s*\??\.\s*${Regex.escape(method)}\s*\(\s*$argument\s*\)"""
        )
        assertTrue(
            "HomeActivity lifecycle method does not delegate $receiver.$method(...)",
            call.containsMatchIn(this)
        )
    }

    private enum class ScanState {
        CODE,
        LINE_COMMENT,
        BLOCK_COMMENT,
        STRING,
        TRIPLE_QUOTED_STRING,
        CHAR
    }
}
