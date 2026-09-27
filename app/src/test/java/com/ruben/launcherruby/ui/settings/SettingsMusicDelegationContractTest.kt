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
    private val backgroundController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt"
    ).readText()
    private val waveController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveController.kt"
    ).readText()

    @Test
    fun bindDelegatesEachMusicDomainExactlyOnceInCoordinatorOrder() {
        val bindVisual = KotlinSourceContract.directMethodStatements(controller, "bindVisual")
        val bindPlayback = KotlinSourceContract.directMethodStatements(controller, "bindPlayback")

        assertEquals(1, KotlinSourceContract.occurrences(bindVisual, "backgroundController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "backgroundController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(bindVisual, "presentationController.bindVisual(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "presentationController.bindVisual(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(bindVisual, "waveController.bind(binding)"))
        assertEquals(1, KotlinSourceContract.occurrences(controller, "waveController.bind(binding)"))
        assertOrdered(
            bindVisual,
            "backgroundController.bind(binding)",
            "presentationController.bindVisual(binding)",
            "waveController.bind(binding)"
        )
        assertContainsOnce(bindPlayback, "presentationController.bindPlayback(binding)")
        assertEquals(1, KotlinSourceContract.occurrences(controller, "presentationController.bindPlayback(binding)"))
    }

    @Test
    fun dismissDialogsDelegatesBackgroundThenWaveExactlyOnce() {
        val dismissDialogs = KotlinSourceContract.methodBody(controller, "dismissDialogs")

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
    fun presentationOwnsOnlyItsPreferencesAndExternalAction() {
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
        listOf(controller, backgroundController, waveController).forEach { otherController ->
            val otherCode = KotlinSourceContract.code(otherController)
            expectedPreferences.forEach { key -> assertFalse(otherCode.contains(key)) }
            listOf("Intent.ACTION_VIEW", "Uri.parse(", "startActivity(").forEach { action ->
                assertFalse(otherCode.contains(action))
            }
            assertFalse(otherController.contains("https://spotifyshuffler.com"))
        }
    }

    @Test
    fun presentationBindUsesExactToggleDefaultsAndDomainMethods() {
        val bindVisual = KotlinSourceContract.directMethodStatements(presentationController, "bindVisual")
        val bindPlayback = KotlinSourceContract.directMethodStatements(presentationController, "bindPlayback")

        assertContainsOnce(
            bindPlayback,
            "configureToggle(binding.btnResumeOff, binding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)"
        )
        assertContainsOnce(
            bindVisual,
            "configureToggle(binding.btnMusicWidgetOff, binding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)"
        )
        assertContainsOnce(bindVisual, "configureVinylEffect(binding)")
        assertContainsOnce(bindVisual, "configureMusicProgressStyle(binding)")
        assertContainsOnce(bindVisual, "configureVisualInfoButtons(binding)")
        assertContainsOnce(bindPlayback, "binding.btnTrueShuffleWeb.setOnClickListener")
        assertContainsOnce(bindPlayback, "binding.btnTrueShuffleInfo.setOnClickListener")
    }

    @Test
    fun genericToggleWritesOnlyFromExactOffAndOnListeners() {
        val configureToggle = KotlinSourceContract.methodBody(presentationController, "configureToggle")
        val update = KotlinSourceContract.lambdaBodyAfter(configureToggle, "fun update")
        val offListener = KotlinSourceContract.lambdaBodyAfter(
            configureToggle,
            "buttonOff.setOnClickListener"
        )
        val onListener = KotlinSourceContract.lambdaBodyAfter(
            configureToggle,
            "buttonOn.setOnClickListener"
        )

        assertContainsOnce(update, "if (persist) profilePrefs.putBoolean(key, on)")
        assertContainsOnce(update, "updateButtonState(buttonOff, !on)")
        assertContainsOnce(update, "updateButtonState(buttonOn, on)")
        assertContainsOnce(configureToggle, "update(profilePrefs.getBoolean(key, defaultValue), false)")
        assertContainsOnce(offListener, "update(false, true)")
        assertContainsOnce(onListener, "update(true, true)")
    }

    @Test
    fun vinylUsesPrefsDefaultAndWritesExactBooleanValues() {
        val vinyl = KotlinSourceContract.methodBody(presentationController, "configureVinylEffect")
        val offListener = KotlinSourceContract.lambdaBodyAfter(vinyl, "buttonOff.setOnClickListener")
        val onListener = KotlinSourceContract.lambdaBodyAfter(vinyl, "buttonOn.setOnClickListener")

        assertContainsOnce(
            vinyl,
            "profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT)"
        )
        assertContainsOnce(offListener, "profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, false)")
        assertContainsOnce(offListener, "update(false)")
        assertOrdered(
            offListener,
            "profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, false)",
            "update(false)"
        )
        assertContainsOnce(onListener, "profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, true)")
        assertContainsOnce(onListener, "update(true)")
        assertOrdered(
            onListener,
            "profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, true)",
            "update(true)"
        )
    }

    @Test
    fun progressUsesPrefsDefaultAndMapsLineBlockRingExactly() {
        val progress = KotlinSourceContract.methodBody(
            presentationController,
            "configureMusicProgressStyle"
        )
        val update = KotlinSourceContract.lambdaBodyAfter(progress, "fun update")

        assertContainsOnce(
            progress,
            "profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE)"
        )
        assertContainsOnce(update, "updateButtonState(binding.btnProgressLine, style == PROGRESS_LINE)")
        assertContainsOnce(update, "updateButtonState(binding.btnProgressBlock, style == PROGRESS_BLOCK)")
        assertContainsOnce(update, "updateButtonState(binding.btnProgressRing, style == PROGRESS_RING)")
        assertProgressListener(progress, "binding.btnProgressLine.setOnClickListener", "PROGRESS_LINE")
        assertProgressListener(progress, "binding.btnProgressBlock.setOnClickListener", "PROGRESS_BLOCK")
        assertProgressListener(progress, "binding.btnProgressRing.setOnClickListener", "PROGRESS_RING")
        assertTrue(presentationController.contains("const val PROGRESS_LINE = \"line\""))
        assertTrue(presentationController.contains("const val PROGRESS_BLOCK = \"block\""))
        assertTrue(presentationController.contains("const val PROGRESS_RING = \"ring\""))
    }

    @Test
    fun trueShuffleUsesExactViewIntentUrlLaunchAndError() {
        val bindPlayback = KotlinSourceContract.rawMethodBody(presentationController, "bindPlayback")
        val listener = KotlinSourceContract.rawLambdaBodyAfter(
            bindPlayback,
            "binding.btnTrueShuffleWeb.setOnClickListener"
        )
        val listenerCode = KotlinSourceContract.code(listener)

        assertContainsOnce(listenerCode, "Intent.ACTION_VIEW")
        assertContainsOnce(listenerCode, "Uri.parse(")
        assertContainsOnce(listenerCode, "activity.startActivity(intent)")
        assertContainsOnce(listenerCode, "catch (e: Exception)")
        assertContainsOnce(listenerCode, "AlertUtils.show(activity,")
        assertOrdered(
            listenerCode,
            "val intent = Intent(Intent.ACTION_VIEW, Uri.parse(",
            "activity.startActivity(intent)",
            "catch (e: Exception)",
            "AlertUtils.show(activity,"
        )
        assertEquals(
            listOf(
                "https://spotifyshuffler.com",
                "Error: No hay un navegador web instalado en el coche."
            ),
            KotlinSourceContract.stringLiterals(listener)
        )
    }

    @Test
    fun informationListenersPreserveEveryTitleAndMessageByteForByte() {
        val infoButtons = KotlinSourceContract.rawMethodBody(
            presentationController,
            "configureVisualInfoButtons"
        )
        val bindPlayback = KotlinSourceContract.rawMethodBody(presentationController, "bindPlayback")

        assertEquals(
            7,
            KotlinSourceContract.occurrences(
                KotlinSourceContract.code(infoButtons),
                ".setOnClickListener"
            )
        )
        assertInfoListener(
            bindPlayback,
            "binding.btnResumeInfo.setOnClickListener",
            "Auto Resume",
            "Intenta reanudar la música automáticamente al abrir el launcher o volver al coche.\n\n" +
                "Funciona mejor con apps que exponen controles multimedia estándar. Si una app bloquea " +
                "la reproducción automática, el launcher no fuerza nada."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnAlbumBackgroundInfo.setOnClickListener",
            "Fondo dinámico",
            "Usa los colores dominantes de la carátula para animar el fondo del reproductor.\n\n" +
                "Da más integración visual, pero puede cambiar mucho con algunas portadas y usar algo " +
                "más de CPU/GPU."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnMusicCanvasInfo.setOnClickListener",
            "Canvas de canción",
            "Convierte la carátula en un fondo con movimiento tipo Canvas dentro del reproductor.\n\n" +
                "Necesita Fondo dinámico activo. Se pausa con animaciones reducidas para cuidar el rendimiento."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnCanvasIntensityInfo.setOnClickListener",
            "Intensidad Canvas",
            "Controla cuánto movimiento tiene el Canvas: Suave prioriza lectura y fluidez, Medio es el " +
                "equilibrio recomendado, y Alto es más vistoso pero más exigente."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnVinylInfo.setOnClickListener",
            "Carátula giratoria",
            "Hace que la portada gire como un vinilo mientras hay música.\n\n" +
                "Es solo visual y tiene coste bajo, aunque puede desactivarse si prefieres una pantalla " +
                "más tranquila al conducir."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnMusicWidgetInfo.setOnClickListener",
            "Widget de música",
            "Muestra u oculta el reproductor en la pantalla principal.\n\n" +
                "Aunque lo ocultes, las apps de música siguen funcionando; solo se retira el widget del launcher."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnWaveInfo.setOnClickListener",
            "Visualizador de ondas",
            "Off lo desactiva. Simulado muestra una onda decorativa ligera. Reactivo analiza " +
                "el audio de salida de las radios compatibles; Android exige permiso de audio. " +
                "No graba sonido. Algunas radios FM pueden no exponer su audio al sistema."
        )
        assertInfoListener(
            infoButtons,
            "binding.btnProgressInfo.setOnClickListener",
            "Estilo de progreso",
            "Línea y Bloque muestran la posición de la canción y permiten tocar o arrastrar para avanzar " +
                "si la app de música lo admite.\n\n" +
                "Anillo rodea los controles y queda más integrado visualmente, pero es solo indicador: no " +
                "se usa para buscar dentro de la canción."
        )
        assertInfoListener(
            bindPlayback,
            "binding.btnTrueShuffleInfo.setOnClickListener",
            "True Shuffle",
            "Abre la web Spotify Shuffler para reordenar tu playlist de forma 100% aleatoria real, evitando el algoritmo predictivo de Spotify."
        )
    }

    private fun assertProgressListener(method: String, anchor: String, value: String) {
        val listener = KotlinSourceContract.lambdaBodyAfter(method, anchor)
        val write = "profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, $value)"
        val update = "update($value)"

        assertContainsOnce(listener, write)
        assertContainsOnce(listener, update)
        assertOrdered(
            listener,
            write,
            update
        )
    }

    private fun assertInfoListener(container: String, anchor: String, title: String, message: String) {
        val listener = KotlinSourceContract.rawLambdaBodyAfter(container, anchor)

        assertContainsOnce(KotlinSourceContract.code(listener), "showInfo(")
        assertEquals(listOf(title, message), KotlinSourceContract.stringLiterals(listener).let {
            listOf(it.first(), it.drop(1).joinToString(""))
        })
    }

    private fun assertContainsOnce(source: String, expected: String) {
        assertEquals(
            "Expected exactly one executable occurrence of $expected",
            1,
            KotlinSourceContract.occurrences(source, expected)
        )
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
        return code(rawMethodBody(source, name))
    }

    fun rawMethodBody(source: String, name: String): String {
        val executable = code(source)
        val declaration = Regex("\\bfun\\s+${Regex.escape(name)}\\s*\\(").find(executable)
            ?: error("Missing method $name")
        val parametersStart = executable.indexOf('(', declaration.range.first)
        val parametersEnd = closingDelimiterIndex(executable, parametersStart, '(', ')')
        val openingBrace = executable.indexOf('{', parametersEnd + 1)
        val expressionStart = executable.indexOf('=', parametersEnd + 1)
        if (expressionStart >= 0 && (openingBrace < 0 || expressionStart < openingBrace)) {
            val bodyEnd = nextTopLevelMemberIndex(executable, expressionStart + 1) ?: source.length
            return source.substring(expressionStart, bodyEnd)
        }
        require(openingBrace >= 0) { "Missing body for method $name" }
        val closingBrace = closingBraceIndex(executable, openingBrace)
        return source.substring(openingBrace, closingBrace + 1)
    }

    fun rawMethodSignature(source: String, name: String): String {
        val executable = code(source)
        val declaration = Regex("\\bfun\\s+${Regex.escape(name)}\\s*\\(").find(executable)
            ?: error("Missing method $name")
        val parametersStart = executable.indexOf('(', declaration.range.first)
        val parametersEnd = closingDelimiterIndex(executable, parametersStart, '(', ')')
        val openingBrace = executable.indexOf('{', parametersEnd + 1)
        val expressionStart = executable.indexOf('=', parametersEnd + 1)
        val bodyStart = when {
            expressionStart >= 0 && (openingBrace < 0 || expressionStart < openingBrace) -> expressionStart
            openingBrace >= 0 -> openingBrace
            else -> error("Missing body for method $name")
        }
        return source.substring(declaration.range.first, bodyStart).trimEnd()
    }

    fun lambdaBodyAfter(source: String, anchor: String): String {
        val executable = code(source)
        val anchorIndex = executable.indexOf(anchor)
        require(anchorIndex >= 0) { "Missing lambda anchor $anchor" }
        val openingBrace = executable.indexOf('{', anchorIndex + anchor.length)
        require(openingBrace >= 0) { "Missing lambda body after $anchor" }
        return bracedBlock(executable, openingBrace)
    }

    fun rawLambdaBodyAfter(source: String, anchor: String): String {
        val executable = code(source)
        val anchorIndex = executable.indexOf(anchor)
        require(anchorIndex >= 0) { "Missing lambda anchor $anchor" }
        val openingBrace = executable.indexOf('{', anchorIndex + anchor.length)
        require(openingBrace >= 0) { "Missing lambda body after $anchor" }
        val closingBrace = closingBraceIndex(executable, openingBrace)
        return source.substring(openingBrace, closingBrace + 1)
    }

    fun ifBranchesAfter(source: String, conditionAnchor: String): Pair<String, String> {
        val executable = code(source)
        val conditionIndex = executable.indexOf(conditionAnchor)
        require(conditionIndex >= 0) { "Missing if condition $conditionAnchor" }
        val grantedOpeningBrace = executable.indexOf('{', conditionIndex + conditionAnchor.length)
        require(grantedOpeningBrace >= 0) { "Missing granted branch for $conditionAnchor" }
        val grantedClosingBrace = closingBraceIndex(executable, grantedOpeningBrace)
        val elseMatch = Regex("\\belse\\b").find(executable, grantedClosingBrace + 1)
            ?: error("Missing else branch for $conditionAnchor")
        val deniedOpeningBrace = executable.indexOf('{', elseMatch.range.last + 1)
        require(deniedOpeningBrace >= 0) { "Missing denied branch for $conditionAnchor" }

        return bracedBlock(executable, grantedOpeningBrace) to
            bracedBlock(executable, deniedOpeningBrace)
    }

    fun stringLiterals(source: String): List<String> =
        Regex("\"(?:\\\\.|[^\"\\\\])*\"")
            .findAll(source)
            .map { decodeStringLiteral(it.value.substring(1, it.value.length - 1)) }
            .toList()

    fun functionalTokens(source: String): List<String> {
        val tokens = mutableListOf<String>()
        var index = 0

        while (index < source.length) {
            when {
                source[index].isWhitespace() -> index++
                source.startsWith("//", index) -> {
                    index = source.indexOf('\n', index + 2).let { if (it < 0) source.length else it }
                }
                source.startsWith("/*", index) -> {
                    var depth = 1
                    index += 2
                    while (index < source.length && depth > 0) {
                        when {
                            source.startsWith("/*", index) -> {
                                depth++
                                index += 2
                            }
                            source.startsWith("*/", index) -> {
                                depth--
                                index += 2
                            }
                            else -> index++
                        }
                    }
                    require(depth == 0) { "Unclosed block comment" }
                }
                source.startsWith("\"\"\"", index) -> {
                    val valueStart = index + 3
                    val valueEnd = source.indexOf("\"\"\"", valueStart)
                    require(valueEnd >= 0) { "Unclosed multiline string" }
                    tokens += literalToken("STRING", source.substring(valueStart, valueEnd))
                    index = valueEnd + 3
                }
                source[index] == '"' -> {
                    val valueStart = index + 1
                    index = valueStart
                    while (index < source.length && source[index] != '"') {
                        index += if (source[index] == '\\' && index + 1 < source.length) 2 else 1
                    }
                    require(index < source.length) { "Unclosed string" }
                    tokens += literalToken(
                        "STRING",
                        decodeStringLiteral(source.substring(valueStart, index))
                    )
                    index++
                }
                source[index] == '\'' -> {
                    val valueStart = index + 1
                    index = valueStart
                    while (index < source.length && source[index] != '\'') {
                        index += if (source[index] == '\\' && index + 1 < source.length) 2 else 1
                    }
                    require(index < source.length) { "Unclosed character literal" }
                    tokens += literalToken(
                        "CHAR",
                        decodeStringLiteral(source.substring(valueStart, index))
                    )
                    index++
                }
                source[index].isLetterOrDigit() || source[index] == '_' -> {
                    val tokenStart = index
                    while (
                        index < source.length &&
                        (source[index].isLetterOrDigit() || source[index] == '_')
                    ) {
                        index++
                    }
                    tokens += source.substring(tokenStart, index)
                }
                else -> {
                    tokens += source[index].toString()
                    index++
                }
            }
        }
        return tokens
    }

    fun tokenOccurrences(source: String, expected: String): Int {
        val sourceTokens = functionalTokens(source)
        val expectedTokens = functionalTokens(expected)
        require(expectedTokens.isNotEmpty()) { "Expected functional tokens cannot be empty" }
        return sourceTokens.windowed(expectedTokens.size).count { it == expectedTokens }
    }

    fun directMethodStatements(source: String, name: String): String =
        directStatements(methodBody(source, name))

    fun directRawMethodStatements(source: String, name: String): String {
        val body = rawMethodBody(source, name)
        return if (body.trimStart().startsWith("=") && '{' !in code(body)) {
            body.substringAfter('=')
        } else {
            directRawStatements(body)
        }
    }

    private fun directRawStatements(block: String): String {
        val executable = code(block)
        val direct = StringBuilder(block.length)
        var depth = 0
        executable.forEachIndexed { index, character ->
            when (character) {
                '{' -> depth++
                '}' -> depth--
                else -> if (depth == 1) direct.append(block[index])
            }
        }
        return direct.toString()
    }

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
        val closingBrace = closingBraceIndex(source, openingBrace)
        return source.substring(openingBrace, closingBrace + 1)
    }

    private fun closingBraceIndex(source: String, openingBrace: Int): Int {
        var depth = 0
        for (index in openingBrace until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        error("Unclosed block")
    }

    private fun closingDelimiterIndex(
        source: String,
        openingIndex: Int,
        opening: Char,
        closing: Char
    ): Int {
        require(openingIndex >= 0 && source[openingIndex] == opening) { "Missing opening $opening" }
        var depth = 0
        for (index in openingIndex until source.length) {
            when (source[index]) {
                opening -> depth++
                closing -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        error("Unclosed $opening")
    }

    private fun nextTopLevelMemberIndex(source: String, start: Int): Int? {
        var braceDepth = 0
        var parenthesisDepth = 0
        var bracketDepth = 0
        var index = start
        while (index < source.length) {
            when (source[index]) {
                '{' -> braceDepth++
                '}' -> braceDepth--
                '(' -> parenthesisDepth++
                ')' -> parenthesisDepth--
                '[' -> bracketDepth++
                ']' -> bracketDepth--
                '\n', '\r' -> if (braceDepth == 0 && parenthesisDepth == 0 && bracketDepth == 0) {
                    val candidate = index + 1
                    if (TOP_LEVEL_MEMBER.matchesAt(source, candidate)) return index
                }
            }
            index++
        }
        return null
    }

    private fun decodeStringLiteral(value: String): String {
        val decoded = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character != '\\') {
                decoded.append(character)
                index++
                continue
            }

            require(index + 1 < value.length) { "Incomplete string escape" }
            decoded.append(
                when (val escaped = value[index + 1]) {
                    'n' -> '\n'
                    'r' -> '\r'
                    't' -> '\t'
                    'b' -> '\b'
                    '\\' -> '\\'
                    '\"' -> '\"'
                    '\'' -> '\''
                    else -> error("Unsupported string escape: \\$escaped")
                }
            )
            index += 2
        }
        return decoded.toString()
    }

    private fun literalToken(type: String, value: String): String =
        "$type(${value.length}):$value"

    private enum class LexicalState {
        CODE,
        LINE_COMMENT,
        BLOCK_COMMENT,
        STRING,
        MULTILINE_STRING,
        CHARACTER
    }

    private val TOP_LEVEL_MEMBER = Regex(
        "[ \\t]*(?:(?:private|internal|public|protected|override|open|final|abstract|" +
            "suspend|inline|tailrec|operator|infix|external|const|lateinit)\\s+)*" +
            "(?:fun|val|var|companion\\s+object|class|object)\\b"
    )
}
