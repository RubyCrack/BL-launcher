package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDisplayDelegationContractTest {
    private val displayController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeMotionController.kt"
    ).readText()
    private val brightnessController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessController.kt"
    ).readText()
    private val nightModeController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsNightModeController.kt"
    )
    private val ledController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsLedController.kt"
    )

    @Test
    fun facadeDelegatesThemeMotionBrightnessAndStoredBrightnessExactlyOnce() {
        assertOnlyDirectCall("bindDarkMode", "themeMotionController.bind(binding)")
        assertOnlyDirectCall("bindBrightness", "brightnessController.bind(binding)")
        assertOnlyDirectCall("applyStoredBrightness", "brightnessController.applyStoredBrightness()")
    }

    @Test
    fun facadeDelegatesAllFourDisplayDomainsExactlyOnce() {
        assertOnlyDirectCall("bindNoche", "nightModeController.bind(binding)")
        assertOnlyDirectCall("bindLed", "ledController.bind(binding)")
    }

    @Test
    fun facadeOwnsNoneOfTheExtractedPreferenceKeys() {
        extractedPreferenceKeys.forEach { key ->
            assertFalse(KotlinSourceContract.code(displayController).contains(key))
        }
        val facadeCode = KotlinSourceContract.code(displayController)
        assertFalse(facadeCode.contains("SeekBar"))
        assertFalse(facadeCode.contains("Color"))
        assertFalse(facadeCode.contains("configurarPresetsLed"))
    }

    @Test
    fun delegatesOwnTheirExactPreferenceDomains() {
        assertEquals(themeMotionPreferenceKeys, preferenceKeys(themeMotionController))
        assertEquals(brightnessPreferenceKeys, preferenceKeys(brightnessController))
        assertEquals(nightPreferenceKeys, preferenceKeys(nightModeController.readText()))
        assertEquals(ledPreferenceKeys, preferenceKeys(ledController.readText()))
    }

    @Test
    fun nightBindingOwnsExactModeMapSelectionAndHoursVisibility() {
        val source = nightModeController.readText()
        val bind = KotlinSourceContract.methodBody(source, "bind")
        val rawBind = KotlinSourceContract.rawMethodBody(source, "bind")
        val renderMode = KotlinSourceContract.lambdaBodyAfter(bind, "fun renderMode")
        val rawRenderMode = KotlinSourceContract.rawLambdaBodyAfter(rawBind, "fun renderMode")
        val directBind = KotlinSourceContract.directStatements(bind)

        listOf(
            "\"auto\" to binding.btnNocheAuto",
            "\"gps\" to binding.btnNocheGps",
            "\"on\" to binding.btnNocheOn",
            "\"off\" to binding.btnNocheOff"
        ).forEach { assertFunctionalContainsOnce(rawBind, it) }
        assertEquals(4, KotlinSourceContract.occurrences(bind, " to binding.btnNoche"))
        assertContainsOnce(
            directBind,
            "SettingsDisplayModePolicy.selectedNightMode(profilePrefs.getString(Prefs.Key.MODO_NOCHE, Prefs.Default.MODO_NOCHE))"
        )
        assertContainsOnce(renderMode, "updateButtonState(button, key == mode)")
        assertFunctionalContainsOnce(
            rawRenderMode,
            "binding.layoutHorasNoche.visibility = if (mode == \"auto\") View.VISIBLE else View.GONE"
        )
        assertEquals(0, KotlinSourceContract.occurrences(directBind, "profilePrefs.put"))
    }

    @Test
    fun nightBindingRestoresExactHourDefaultsAndFormatBeforeListeners() {
        val source = nightModeController.readText()
        val bind = KotlinSourceContract.methodBody(source, "bind")
        val directBind = KotlinSourceContract.directStatements(bind)
        val companion = KotlinSourceContract.rawLambdaBodyAfter(source, "private companion object")
        val progressChanged = KotlinSourceContract.methodBody(source, "onProgressChanged")

        assertOrdered(
            directBind,
            "profilePrefs.getInt(Prefs.Key.NOCHE_HORA_INI, 21)",
            "binding.seekNocheInicio.progress = startHour",
            "binding.txtNocheInicioValor.text = TIME_FORMAT.format(startHour)",
            "binding.seekNocheFin.progress = endHour",
            "binding.txtNocheFinValor.text = TIME_FORMAT.format(endHour)",
            "binding.seekNocheInicio.setOnSeekBarChangeListener(",
            "binding.seekNocheFin.setOnSeekBarChangeListener("
        )
        assertEquals(listOf("%02d:00"), KotlinSourceContract.stringLiterals(companion))
        assertContainsOnce(progressChanged, "txt.text = TIME_FORMAT.format(progress)")
        assertEquals(0, KotlinSourceContract.occurrences(directBind, "profilePrefs.put"))
    }

    @Test
    fun nightWritesOnlyFromExactModeClicksAndSliderStops() {
        val source = nightModeController.readText()
        val bind = KotlinSourceContract.methodBody(source, "bind")
        val renderMode = KotlinSourceContract.lambdaBodyAfter(bind, "fun renderMode")
        val stopTracking = KotlinSourceContract.methodBody(source, "onStopTrackingTouch")

        assertContainsOnce(
            renderMode,
            "if (persist && mode != null) profilePrefs.putString(Prefs.Key.MODO_NOCHE, mode)"
        )
        assertContainsOnce(bind, "button.setOnClickListener { renderMode(mode, persist = true) }")
        assertContainsOnce(
            bind,
            "createSeekBarListener(binding.txtNocheInicioValor, Prefs.Key.NOCHE_HORA_INI)"
        )
        assertContainsOnce(
            bind,
            "createSeekBarListener(binding.txtNocheFinValor, Prefs.Key.NOCHE_HORA_FIN)"
        )
        assertContainsOnce(stopTracking, "profilePrefs.putInt(key, seekBar?.progress ?: 0)")
        assertEquals(1, KotlinSourceContract.occurrences(source, "profilePrefs.putString("))
        assertEquals(1, KotlinSourceContract.occurrences(source, "profilePrefs.putInt("))
        assertEquals(2, KotlinSourceContract.occurrences(source, "profilePrefs.put"))
        assertEquals(
            0,
            KotlinSourceContract.occurrences(KotlinSourceContract.directStatements(bind), "profilePrefs.put")
        )
    }

    @Test
    fun ledModePolicyDrivesExactStatesVisibilityAndUserOnlyWrites() {
        val source = ledController.readText()
        val mode = KotlinSourceContract.methodBody(source, "configureMode")
        val rawMode = KotlinSourceContract.rawMethodBody(source, "configureMode")
        val selectMode = KotlinSourceContract.lambdaBodyAfter(mode, "fun selectMode")
        val directMode = KotlinSourceContract.directStatements(mode)
        val dynamicClick = KotlinSourceContract.rawLambdaBodyAfter(
            rawMode,
            "binding.btnLedDynamic.setOnClickListener"
        )
        val staticClick = KotlinSourceContract.rawLambdaBodyAfter(
            rawMode,
            "binding.btnLedStatic.setOnClickListener"
        )

        assertContainsOnce(selectMode, "if (persist) profilePrefs.putString(Prefs.Key.LED_MODE, mode)")
        assertOrdered(
            selectMode,
            "val dynamic = SettingsDisplayModePolicy.isDynamicLedMode(mode)",
            "updateButtonState(binding.btnLedDynamic, dynamic)",
            "updateButtonState(binding.btnLedStatic, !dynamic)",
            "if (dynamic) View.GONE else View.VISIBLE"
        )
        assertFunctionalContainsOnce(
            rawMode,
            "selectMode(profilePrefs.getString(Prefs.Key.LED_MODE, \"dynamic\"), false)"
        )
        assertEquals(
            KotlinSourceContract.functionalTokens("{ selectMode(\"dynamic\", true) }"),
            KotlinSourceContract.functionalTokens(dynamicClick)
        )
        assertEquals(
            KotlinSourceContract.functionalTokens("{ selectMode(\"static\", true) }"),
            KotlinSourceContract.functionalTokens(staticClick)
        )
        assertEquals(1, KotlinSourceContract.occurrences(source, "profilePrefs.putString("))
        assertEquals(0, KotlinSourceContract.occurrences(directMode, "profilePrefs.put"))
    }

    @Test
    fun ledPreviewUsesExactRgbChannelsDrawableAndUppercaseHex() {
        val source = ledController.readText()
        val controls = KotlinSourceContract.methodBody(source, "configureColorControls")
        val rawPreview = KotlinSourceContract.rawLambdaBodyAfter(source, "fun updatePreview")
        val preview = KotlinSourceContract.code(rawPreview)
        val progressChanged = KotlinSourceContract.methodBody(controls, "onProgressChanged")

        assertEquals(1, KotlinSourceContract.occurrences(preview, "Color.rgb("))
        assertOrdered(
            preview,
            "val color = Color.rgb(",
            "binding.seekLedR.progress",
            "binding.seekLedG.progress",
            "binding.seekLedB.progress",
            "binding.viewLedColorPreview.background as? GradientDrawable",
            "setColor(color)",
            "binding.txtLedColorHex.text ="
        )
        assertEquals(listOf("#%02X%02X%02X"), KotlinSourceContract.stringLiterals(rawPreview))
        assertOrdered(preview, "Color.red(color)", "Color.green(color)", "Color.blue(color)")
        assertContainsOnce(progressChanged, "if (fromUser) updatePreview()")
        assertEquals(0, KotlinSourceContract.occurrences(progressChanged, "profilePrefs.put"))
        assertEquals(0, KotlinSourceContract.occurrences(progressChanged, "saveAndSynchronize()"))
    }

    @Test
    fun ledSaveAndSynchronizePersistsAndSendsSameArgbExactlyOnce() {
        val source = ledController.readText()
        val controls = KotlinSourceContract.methodBody(source, "configureColorControls")
        val save = KotlinSourceContract.lambdaBodyAfter(controls, "fun saveAndSynchronize")
        val stop = KotlinSourceContract.methodBody(controls, "onStopTrackingTouch")
        val preset = KotlinSourceContract.rawLambdaBodyAfter(controls, "onSync =")
        val bind = KotlinSourceContract.methodBody(source, "bind")
        val preview = KotlinSourceContract.lambdaBodyAfter(controls, "fun updatePreview")

        assertEquals(1, KotlinSourceContract.occurrences(save, "Color.rgb("))
        assertOrdered(
            save,
            "val color = Color.rgb(",
            "binding.seekLedR.progress",
            "binding.seekLedG.progress",
            "binding.seekLedB.progress",
            "profilePrefs.putInt(Prefs.Key.LED_STATIC_COLOR, color)",
            "ThemeManager.updatePhysicalButtonsColor(activity, color)"
        )
        assertEquals(1, KotlinSourceContract.occurrences(save, "profilePrefs.putInt("))
        assertEquals(1, KotlinSourceContract.occurrences(save, "ThemeManager.updatePhysicalButtonsColor("))
        assertEquals(3, KotlinSourceContract.occurrences(controls, "saveAndSynchronize()"))
        assertEquals(
            KotlinSourceContract.normalize("saveAndSynchronize()"),
            KotlinSourceContract.normalize(KotlinSourceContract.directStatements(stop))
        )
        assertContainsOnce(preset, "saveAndSynchronize()")
        assertEquals(1, KotlinSourceContract.occurrences(preset, "saveAndSynchronize()"))
        val directControls = KotlinSourceContract.directStatements(controls)
        assertEquals(1, KotlinSourceContract.occurrences(directControls, "fun saveAndSynchronize()"))
        assertEquals(1, KotlinSourceContract.occurrences(directControls, "saveAndSynchronize()"))
        assertEquals(0, KotlinSourceContract.occurrences(bind, "saveAndSynchronize()"))
        assertEquals(0, KotlinSourceContract.occurrences(preview, "saveAndSynchronize()"))
    }

    @Test
    fun ledBindingRestoresArgbAfterListenersAndRendersWithoutWritesOrSync() {
        val source = ledController.readText()
        val controls = KotlinSourceContract.methodBody(source, "configureColorControls")
        val restoreAndPreset = controls.substring(controls.indexOf("val storedColor"))
        val initialRender = restoreAndPreset.substringBefore("configurePresets(")

        assertOrdered(
            controls,
            "setOnSeekBarChangeListener(listener)",
            "profilePrefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)"
        )
        assertOrdered(
            restoreAndPreset,
            "profilePrefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)",
            "binding.seekLedR.progress = Color.red(storedColor)",
            "binding.seekLedG.progress = Color.green(storedColor)",
            "binding.seekLedB.progress = Color.blue(storedColor)",
            "updatePreview()",
            "configurePresets("
        )
        assertEquals(0, KotlinSourceContract.occurrences(initialRender, "profilePrefs.put"))
        assertEquals(0, KotlinSourceContract.occurrences(initialRender, "saveAndSynchronize()"))
    }

    @Test
    fun ledPresetsPreserveArgbPaletteDimensionsAndCompletionCallbackOrder() {
        val presets = KotlinSourceContract.methodBody(ledController.readText(), "configurePresets")
        val click = KotlinSourceContract.lambdaBodyAfter(presets, "setOnClickListener")

        listOf(
            "Color.RED", "Color.GREEN", "Color.BLUE", "Color.YELLOW",
            "Color.CYAN", "Color.MAGENTA", "Color.WHITE"
        ).forEach { assertContainsOnce(presets, it) }
        assertOrdered(
            presets,
            "val size = dp(40)",
            "val margin = dp(8)",
            "LinearLayout.LayoutParams(size, size)",
            "setMargins(margin, margin, margin, margin)"
        )
        assertOrdered(
            click,
            "red.progress = Color.red(color)",
            "green.progress = Color.green(color)",
            "blue.progress = Color.blue(color)",
            "onSync()"
        )
    }

    @Test
    fun themeBindPreservesDefaultClicksAndHasNoDirectWritesOrMotionCallbacks() {
        val bind = KotlinSourceContract.methodBody(themeMotionController, "bind")
        val rawBind = KotlinSourceContract.rawMethodBody(themeMotionController, "bind")
        val select = KotlinSourceContract.lambdaBodyAfter(bind, "fun select")

        assertEquals(listOf("light", "dark", "auto", "dark"), KotlinSourceContract.stringLiterals(rawBind))
        assertContainsOnce(select, "if (persist) profilePrefs.putString(Prefs.Key.MODO_OSCURO, mode)")
        assertContainsOnce(select, "updateButtonState(button, key == mode)")
        assertContainsOnce(
            bind,
            "select(profilePrefs.getString(Prefs.Key.MODO_OSCURO, \"dark\"), false)"
        )
        assertContainsOnce(bind, "button.setOnClickListener { select(key, true) }")
        assertContainsOnce(bind, "configureScreenOnButtons(binding)")
        assertContainsOnce(bind, "configureMotionButtons(binding)")
        assertEquals(0, KotlinSourceContract.occurrences(
            KotlinSourceContract.directMethodStatements(themeMotionController, "bind"),
            "profilePrefs.put"
        ))
        assertEquals(0, KotlinSourceContract.occurrences(bind, "applyMotionSettings()"))
    }

    @Test
    fun keepScreenPreservesDefaultFlagsAndExactClicks() {
        val setup = KotlinSourceContract.methodBody(themeMotionController, "configureScreenOnButtons")
        val select = KotlinSourceContract.lambdaBodyAfter(setup, "fun select")

        assertContainsOnce(select, "if (persist) profilePrefs.putBoolean(Prefs.Key.PANTALLA_ON, on)")
        assertContainsOnce(select, "updateButtonState(buttonOff, !on)")
        assertContainsOnce(select, "updateButtonState(buttonOn, on)")
        assertOrdered(
            select,
            "if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)",
            "else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)"
        )
        assertContainsOnce(setup, "select(profilePrefs.getBoolean(Prefs.Key.PANTALLA_ON, true), false)")
        assertContainsOnce(setup, "buttonOff.setOnClickListener { select(false, true) }")
        assertContainsOnce(setup, "buttonOn.setOnClickListener { select(true, true) }")
    }

    @Test
    fun motionPresetsAndTogglesEachApplyExactlyOnce() {
        val motionSetup = KotlinSourceContract.methodBody(themeMotionController, "configureMotionButtons")
        val selectMode = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun selectMode")
        val switchToggled = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun onSwitchToggled")

        listOf(
            "MotionSettingsManager.MODE_OFF to binding.btnMotionOff",
            "MotionSettingsManager.MODE_LOW to binding.btnMotionLow",
            "MotionSettingsManager.MODE_MEDIUM to binding.btnMotionMedium",
            "MotionSettingsManager.MODE_HIGH to binding.btnMotionHigh",
            "MotionSettingsManager.MODE_CUSTOM to binding.btnMotionCustom"
        ).forEach { assertContainsOnce(motionSetup, it) }
        assertContainsOnce(motionSetup, "button.setOnClickListener { selectMode(mode, true) }")
        assertContainsOnce(selectMode, "val normalized = MotionSettingsManager.normalize(mode)")
        assertContainsOnce(selectMode, "if (persist) profilePrefs.putString(Prefs.Key.MOTION_MODE, normalized)")
        assertOrdered(
            selectMode,
            "highlight(normalized)",
            "renderSwitches(MotionSettingsManager.config(profilePrefs))",
            "applyMotionSettings()"
        )
        assertEquals(1, KotlinSourceContract.occurrences(selectMode, "applyMotionSettings()"))
        assertEquals(1, KotlinSourceContract.occurrences(switchToggled, "applyMotionSettings()"))
        assertOrdered(
            switchToggled,
            "profilePrefs.putBoolean(key, checked)",
            "profilePrefs.putString(Prefs.Key.MOTION_MODE, MotionSettingsManager.MODE_CUSTOM)",
            "highlight(MotionSettingsManager.MODE_CUSTOM)",
            "applyMotionSettings()"
        )
    }

    @Test
    fun customMotionSeedsExactlySevenSwitchesAndSuppressesRenderSideEffects() {
        val motionSetup = KotlinSourceContract.methodBody(themeMotionController, "configureMotionButtons")
        val render = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun renderSwitches")
        val switchToggled = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun onSwitchToggled")
        val seedBranch = KotlinSourceContract.lambdaBodyAfter(
            switchToggled,
            "if (current != MotionSettingsManager.MODE_CUSTOM)"
        )

        val switchBindings = listOf(
            "binding.switchMotionTouch" to "Prefs.Key.MOTION_CUSTOM_TOUCH",
            "binding.switchMotionTransitions" to "Prefs.Key.MOTION_CUSTOM_TRANSITIONS",
            "binding.switchMotionAmbient" to "Prefs.Key.MOTION_CUSTOM_AMBIENT",
            "binding.switchMotionGlow" to "Prefs.Key.MOTION_CUSTOM_GLOW",
            "binding.switchMotionFft" to "Prefs.Key.MOTION_CUSTOM_FFT",
            "binding.switchMotionCanvas" to "Prefs.Key.MOTION_CUSTOM_CANVAS",
            "binding.switchMotionMap" to "Prefs.Key.MOTION_CUSTOM_MAP"
        )
        switchBindings.forEach { (view, key) ->
            assertContainsOnce(motionSetup, "$view to $key")
            assertContainsOnce(seedBranch, "profilePrefs.putBoolean($key, seed.")
        }
        assertEquals(7, KotlinSourceContract.occurrences(seedBranch, "profilePrefs.putBoolean("))
        assertOrdered(
            render,
            "suppress = true",
            "binding.switchMotionTouch.isChecked = config.touch",
            "binding.switchMotionTransitions.isChecked = config.transitions",
            "binding.switchMotionAmbient.isChecked = config.ambient",
            "binding.switchMotionGlow.isChecked = config.glow",
            "binding.switchMotionFft.isChecked = config.fft",
            "binding.switchMotionCanvas.isChecked = config.canvas",
            "binding.switchMotionMap.isChecked = config.map",
            "suppress = false"
        )
        assertEquals(0, KotlinSourceContract.occurrences(render, "profilePrefs.put"))
        assertEquals(0, KotlinSourceContract.occurrences(render, "applyMotionSettings()"))
        assertContainsOnce(motionSetup, "if (!suppress) onSwitchToggled(key, isChecked)")
    }

    @Test
    fun motionInitialRenderAndReduceDrivingPreserveDefaultsWithoutCallbacks() {
        val motionSetup = KotlinSourceContract.methodBody(themeMotionController, "configureMotionButtons")
        val directSetup = KotlinSourceContract.directStatements(motionSetup)
        val reduceListener = KotlinSourceContract.lambdaBodyAfter(
            motionSetup,
            "binding.switchReduceMotionDriving.setOnCheckedChangeListener"
        )

        assertContainsOnce(
            directSetup,
            "profilePrefs.getString(Prefs.Key.MOTION_MODE, Prefs.Default.MOTION_MODE)"
        )
        assertContainsOnce(directSetup, "renderSwitches(MotionSettingsManager.config(profilePrefs))")
        assertContainsOnce(
            directSetup,
            "profilePrefs.getBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, Prefs.Default.REDUCE_MOTION_WHILE_DRIVING)"
        )
        assertContainsOnce(
            reduceListener,
            "profilePrefs.putBoolean(Prefs.Key.REDUCE_MOTION_WHILE_DRIVING, isChecked)"
        )
        assertEquals(0, KotlinSourceContract.occurrences(directSetup, "profilePrefs.put"))
        assertEquals(0, KotlinSourceContract.occurrences(directSetup, "applyMotionSettings()"))
        assertEquals(0, KotlinSourceContract.occurrences(reduceListener, "applyMotionSettings()"))
    }

    @Test
    fun motionInformationTextsRemainByteForByte() {
        val info = KotlinSourceContract.rawMethodBody(themeMotionController, "configureMotionInfoButtons")

        assertInfoListener(
            info,
            "binding.infoMotionPresets.setOnClickListener",
            "Niveles de movimiento",
            "Elige cuánta animación quieres en todo el launcher:\n\n" +
                "• OFF — Sin animaciones. Máxima fluidez y mínimo consumo.\n" +
                "• LOW — Solo lo esencial: feedback al tocar y transiciones de pantalla.\n" +
                "• MED — Equilibrado: añade el fondo animado del panel. (Recomendado)\n" +
                "• HIGH — Todos los efectos activos. El más vistoso, el que más CPU/GPU usa.\n" +
                "• CUST — Tú eliges efecto por efecto en la lista de abajo."
        )
        assertInfoListener(
            info,
            "binding.infoMotionTouch.setOnClickListener",
            "Feedback táctil",
            "Pequeña animación de respuesta al pulsar botones e iconos (efecto de onda y " +
                "escala). Hace que la interfaz se sienta más reactiva. Coste muy bajo."
        )
        assertInfoListener(
            info,
            "binding.infoMotionTransitions.setOnClickListener",
            "Transiciones de pantalla",
            "Animación al cambiar entre pantallas y secciones (deslizamientos y fundidos) " +
                "en lugar de saltos secos. Coste bajo."
        )
        assertInfoListener(
            info,
            "binding.infoMotionAmbient.setOnClickListener",
            "Fondo animado",
            "El degradado del panel principal se mueve suavemente de forma continua, dando " +
                "sensación de fondo \"vivo\". Coste medio: se dibuja sin parar mientras está visible."
        )
        assertInfoListener(
            info,
            "binding.infoMotionGlow.setOnClickListener",
            "Aura de carátula",
            "Un halo de luz alrededor de la carátula del álbum, con los colores dominantes de " +
                "la propia portada. Efecto decorativo del reproductor. Coste medio."
        )
        assertInfoListener(
            info,
            "binding.infoMotionFft.setOnClickListener",
            "Espectro FFT",
            "Barras y ondas que reaccionan a la música en tiempo real, analizando el audio que " +
                "suena. Es el efecto más pesado: úsalo solo si la radio va holgada de recursos."
        )
        assertInfoListener(
            info,
            "binding.infoMotionCanvas.setOnClickListener",
            "Canvas de carátula",
            "Movimiento tipo \"Canvas\": usa la carátula del álbum como fondo animado del " +
                "reproductor. Requiere el fondo dinámico activo. Coste medio-alto."
        )
        assertInfoListener(
            info,
            "binding.infoMotionMap.setOnClickListener",
            "Animaciones de mapa",
            "Animaciones de la cámara del mapa (acercamientos y centrado suave) y de los " +
                "marcadores. Si lo desactivas, el mapa se mueve de forma instantánea. Coste medio."
        )
    }

    @Test
    fun brightnessRestoresLevelProgressAndTextBeforeInstallingListener() {
        val bind = KotlinSourceContract.methodBody(brightnessController, "bind")

        assertOrdered(
            bind,
            "val storedLevel = SettingsBrightnessPolicy.normalizedLevel(",
            "profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70)",
            "binding.seekBrillo.progress = SettingsBrightnessPolicy.seekProgress(storedLevel)",
            "binding.txtBrilloValor.text = \"${'$'}storedLevel%\"",
            "binding.seekBrillo.setOnSeekBarChangeListener(",
            "updateMode(profilePrefs.getString(Prefs.Key.BRILLO_MODO, \"manual\") == \"manual\", false)"
        )
    }

    @Test
    fun brightnessBindModeAndClicksHaveExactApplicationsAndWrites() {
        val bind = KotlinSourceContract.methodBody(brightnessController, "bind")
        val updateMode = KotlinSourceContract.lambdaBodyAfter(bind, "fun updateMode")
        val modeBranches = KotlinSourceContract.ifBranchesAfter(updateMode, "if (manual)")
        val manualClick = KotlinSourceContract.lambdaBodyAfter(
            bind,
            "binding.btnBrilloManual.setOnClickListener"
        )
        val autoClick = KotlinSourceContract.lambdaBodyAfter(
            bind,
            "binding.btnBrilloAuto.setOnClickListener"
        )

        assertContainsOnce(
            updateMode,
            "profilePrefs.putString(Prefs.Key.BRILLO_MODO, if (manual) \"manual\" else \"auto\")"
        )
        assertContainsOnce(modeBranches.first, "applyStoredBrightness()")
        assertEquals(0, KotlinSourceContract.occurrences(modeBranches.first, "applyBrightness("))
        assertContainsOnce(
            modeBranches.second,
            "applyBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)"
        )
        assertEquals(0, KotlinSourceContract.occurrences(modeBranches.second, "applyStoredBrightness()"))
        assertContainsOnce(
            bind,
            "updateMode(profilePrefs.getString(Prefs.Key.BRILLO_MODO, \"manual\") == \"manual\", false)"
        )
        assertContainsOnce(manualClick, "updateMode(true, true)")
        assertContainsOnce(autoClick, "updateMode(false, true)")
    }

    @Test
    fun brightnessSliderChangeAppliesOnceAndStopPersistsOnce() {
        val bind = KotlinSourceContract.methodBody(brightnessController, "bind")
        val progressChanged = KotlinSourceContract.methodBody(bind, "onProgressChanged")
        val stopTracking = KotlinSourceContract.methodBody(bind, "onStopTrackingTouch")

        assertContainsOnce(progressChanged, "val level = SettingsBrightnessPolicy.levelFromSeek(progress)")
        assertContainsOnce(progressChanged, "binding.txtBrilloValor.text = \"${'$'}level%\"")
        assertContainsOnce(
            progressChanged,
            "applyBrightness(SettingsBrightnessPolicy.windowBrightness(level))"
        )
        assertEquals(0, KotlinSourceContract.occurrences(progressChanged, "profilePrefs.put"))
        assertContainsOnce(stopTracking, "profilePrefs.putInt(")
        assertContainsOnce(stopTracking, "Prefs.Key.BRILLO_VALOR")
        assertContainsOnce(
            stopTracking,
            "SettingsBrightnessPolicy.levelFromSeek(seekBar?.progress ?: 60)"
        )
        assertEquals(0, KotlinSourceContract.occurrences(stopTracking, "applyBrightness("))
    }

    @Test
    fun storedBrightnessAppliesOnceOnlyForManualAndNeverPersists() {
        val storedApply = KotlinSourceContract.methodBody(brightnessController, "applyStoredBrightness")

        assertEquals(0, KotlinSourceContract.occurrences(storedApply, "profilePrefs.put"))
        assertContainsOnce(
            storedApply,
            "if (profilePrefs.getString(Prefs.Key.BRILLO_MODO, \"manual\") == \"manual\")"
        )
        assertContainsOnce(storedApply, "profilePrefs.getInt(Prefs.Key.BRILLO_VALOR, 70)")
        assertContainsOnce(
            storedApply,
            "applyBrightness(SettingsBrightnessPolicy.windowBrightness(storedLevel))"
        )
        assertEquals(1, KotlinSourceContract.occurrences(storedApply, "applyBrightness("))
    }

    @Test
    fun sourceContractsIgnoreCommentAndLiteralDecoys() {
        val source = """
            fun bindBrightness(binding: Any) {
                // brightnessController.bind(binding)
                val decoy = "brightnessController.bind(binding)"
                brightnessController.bind(binding)
            }
        """.trimIndent()

        val direct = KotlinSourceContract.directMethodStatements(source, "bindBrightness")

        assertEquals(1, KotlinSourceContract.occurrences(direct, "brightnessController.bind(binding)"))
    }

    private fun assertOnlyDirectCall(method: String, expected: String) {
        val direct = KotlinSourceContract.directMethodStatements(displayController, method)

        assertEquals(KotlinSourceContract.normalize(expected), KotlinSourceContract.normalize(direct))
        assertEquals(1, KotlinSourceContract.occurrences(displayController, expected))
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

    private fun assertFunctionalContainsOnce(source: String, expected: String) {
        assertEquals(
            "Expected exactly one functional token occurrence of $expected",
            1,
            KotlinSourceContract.tokenOccurrences(source, expected)
        )
    }

    private fun assertOrdered(source: String, vararg expected: String) {
        val normalizedSource = KotlinSourceContract.normalize(source)
        var previousIndex = -1
        expected.forEach { statement ->
            val index = normalizedSource.indexOf(KotlinSourceContract.normalize(statement))
            assertTrue("Missing statement: $statement", index >= 0)
            assertTrue("Statement is out of order: $statement", index > previousIndex)
            previousIndex = index
        }
    }

    private fun preferenceKeys(source: String): Set<String> =
        Regex("Prefs\\.Key\\.[A-Z_]+")
            .findAll(KotlinSourceContract.code(source))
            .map { it.value }
            .toSet()

    private companion object {
        val themeMotionPreferenceKeys = setOf(
            "Prefs.Key.MODO_OSCURO",
            "Prefs.Key.PANTALLA_ON",
            "Prefs.Key.MOTION_MODE",
            "Prefs.Key.MOTION_CUSTOM_TOUCH",
            "Prefs.Key.MOTION_CUSTOM_TRANSITIONS",
            "Prefs.Key.MOTION_CUSTOM_AMBIENT",
            "Prefs.Key.MOTION_CUSTOM_GLOW",
            "Prefs.Key.MOTION_CUSTOM_FFT",
            "Prefs.Key.MOTION_CUSTOM_CANVAS",
            "Prefs.Key.MOTION_CUSTOM_MAP",
            "Prefs.Key.REDUCE_MOTION_WHILE_DRIVING"
        )
        val brightnessPreferenceKeys = setOf(
            "Prefs.Key.BRILLO_MODO",
            "Prefs.Key.BRILLO_VALOR"
        )
        val nightPreferenceKeys = setOf(
            "Prefs.Key.MODO_NOCHE",
            "Prefs.Key.NOCHE_HORA_INI",
            "Prefs.Key.NOCHE_HORA_FIN"
        )
        val ledPreferenceKeys = setOf(
            "Prefs.Key.LED_MODE",
            "Prefs.Key.LED_STATIC_COLOR"
        )
        val extractedPreferenceKeys =
            themeMotionPreferenceKeys + brightnessPreferenceKeys + nightPreferenceKeys + ledPreferenceKeys
    }
}
