package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactDirectStatements
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactSignature
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertOnlyMutations
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertOrdered
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertTokensOnce

class SettingsControlStylerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsControlStyler.kt"
    ).readText()

    @Test
    fun chromePreservesPaletteFallbacksGeometryAndMutationOrder() {
        val body = method("applySettingsChrome")

        assertOrdered(
            body,
            "val palette = activePalette()",
            "animatedBackground.setColores(palette.backgroundPrimary, palette.backgroundSecondary)",
            "sidebarContainer.setCardBackgroundColor(palette?.sidebarSurface ?: DARK_SIDEBAR_SURFACE)",
            "sidebarContainer.cardElevation = dp(2).toFloat()",
            "sidebarContainer.radius = dp(18).toFloat()",
            "sidebarContainer.strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE",
            "sidebar.background = null",
            "sidebarSelection.background = roundedSurface(",
            "backButton.background = roundedSurface("
        )
        assertTokensOnce(
            body,
            "sidebarSelection.background = roundedSurface(palette?.sidebarSelection ?: DARK_SIDEBAR_SELECTION, radiusDp = 14)"
        )
        assertTokensOnce(
            body,
            "backButton.background = roundedSurface(palette?.backSurface ?: DARK_BACK_SURFACE, radiusDp = 12, strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE)"
        )
        assertOnlyMutations(
            body,
            "animatedBackground.setColores(",
            "animatedBackground.setColores(palette.backgroundPrimary, palette.backgroundSecondary)"
        )
        assertOnlyMutations(
            body,
            "sidebarContainer.setCardBackgroundColor(",
            "sidebarContainer.setCardBackgroundColor(palette?.sidebarSurface ?: DARK_SIDEBAR_SURFACE)"
        )
        assertOnlyMutations(body, "sidebarContainer.cardElevation =", "sidebarContainer.cardElevation = dp(2).toFloat()")
        assertOnlyMutations(body, "sidebarContainer.radius =", "sidebarContainer.radius = dp(18).toFloat()")
        assertOnlyMutations(
            body,
            "sidebarContainer.strokeColor =",
            "sidebarContainer.strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE"
        )
        assertOnlyMutations(body, "sidebar.background =", "sidebar.background = null")
        assertOnlyMutations(
            body,
            "sidebarSelection.background =",
            "sidebarSelection.background = roundedSurface(palette?.sidebarSelection ?: DARK_SIDEBAR_SELECTION, radiusDp = 14)"
        )
        assertOnlyMutations(
            body,
            "backButton.background =",
            "backButton.background = roundedSurface(palette?.backSurface ?: DARK_BACK_SURFACE, radiusDp = 12, strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE)"
        )
    }

    @Test
    fun segmentStatePreservesStateThenEveryLightAndDarkDrawableBranch() {
        val body = method("applySegmentOptionState")

        assertOrdered(
            body,
            "val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)",
            "val style = SettingsPalettePolicy.segmentOptionStyle(themeName, selected)",
            "option.isSelected = selected",
            "option.setTextColor(style.textColor)",
            "option.alpha = style.alpha",
            "if (!styleBackground) return",
            "val palette = SettingsPalettePolicy.forTheme(themeName)",
            "(option.background as? GradientDrawable)?.apply"
        )
        listOf(
            "palette != null && selected -> { setColor(palette.selectedSurface) setStroke(dp(1), palette.cardStroke) }",
            "palette != null -> { setColor(palette.controlSurface) setStroke(0, Color.TRANSPARENT) }",
            "selected -> { setColor(Color.BLACK) setStroke(dp(2), Color.WHITE) }",
            "else -> { setColor(DARK_INLINE_CONTROL_SURFACE) setStroke(0, Color.TRANSPARENT) }"
        ).forEach { branch -> assertTokensOnce(body, branch) }
        assertOnlyMutations(body, "option.isSelected =", "option.isSelected = selected")
        assertOnlyMutations(body, "option.setTextColor(", "option.setTextColor(style.textColor)")
        assertOnlyMutations(body, "option.alpha =", "option.alpha = style.alpha")
        assertOnlyMutations(
            body,
            "setColor(",
            "setColor(palette.selectedSurface)",
            "setColor(palette.controlSurface)",
            "setColor(Color.BLACK)",
            "setColor(DARK_INLINE_CONTROL_SURFACE)"
        )
        assertOnlyMutations(
            body,
            "setStroke(",
            "setStroke(dp(1), palette.cardStroke)",
            "setStroke(0, Color.TRANSPARENT)",
            "setStroke(dp(2), Color.WHITE)",
            "setStroke(0, Color.TRANSPARENT)"
        )
    }

    @Test
    fun sectionTabStatePreservesAllSixMutationsExactly() {
        assertExactDirectStatements(
            source,
            "applySectionTabState",
            """
                tab.isSelected = active
                tab.alpha = 1f
                tab.paint.isFakeBoldText = active
                tab.setTextColor(sectionTabTextColor(active))
                tab.backgroundTintList = ColorStateList.valueOf(featureTabBackgroundColor(active))
                tab.invalidate()
            """.trimIndent()
        )
    }

    @Test
    fun themeBackgroundAndChipTextPreserveEveryPaletteBranchAndStroke() {
        val background = method("createThemeBackground")
        val text = method("themeChipTextColor")

        assertTokensOnce(background, "SettingsPalettePolicy.forTheme(if (lightTheme) \"Light\" else null)")
        listOf(
            "active && palette != null -> palette.selectedSurface",
            "active -> Color.BLACK",
            "palette != null -> palette.controlSurface",
            "else -> DARK_CHIP_BG"
        ).forEach { branch -> assertTokensOnce(background, branch) }
        assertOrdered(
            background,
            "setColor(",
            "cornerRadius = CHIP_CORNER_RADIUS",
            "if (active && palette == null) setStroke(CHIP_STROKE_ACTIVE_WIDTH, Color.WHITE)",
            "else if (palette != null) setStroke(CHIP_STROKE_LIGHT_WIDTH, palette.cardStroke)"
        )
        assertOnlyMutations(background, "setColor(", "setColor(")
        assertOnlyMutations(background, "cornerRadius =", "cornerRadius = CHIP_CORNER_RADIUS")
        assertOnlyMutations(
            background,
            "setStroke(",
            "setStroke(CHIP_STROKE_ACTIVE_WIDTH, Color.WHITE)",
            "setStroke(CHIP_STROKE_LIGHT_WIDTH, palette.cardStroke)"
        )

        listOf(
            "active && palette != null -> palette.textPrimary",
            "active -> Color.WHITE",
            "palette != null -> palette.textSecondary",
            "else -> COLOR_INACTIVO"
        ).forEach { branch -> assertTokensOnce(text, branch) }
    }

    @Test
    fun chipUpdateAndDrawableMutationPreserveSelectionOrderAndFallbacks() {
        val update = method("updateThemeChip")
        val drawable = KotlinSourceContract.rawLambdaBodyAfter(
            source,
            "private fun GradientDrawable.applyThemeChipBackground"
        )

        assertOrdered(
            update,
            "val current = chip.tag == theme || chip.text == theme",
            "chip.setTextColor(themeChipTextColor(current, lightTheme))",
            "(chip.background as? GradientDrawable)?.apply",
            "applyThemeChipBackground(current, lightTheme)"
        )
        assertOnlyMutations(
            update,
            "chip.setTextColor(",
            "chip.setTextColor(themeChipTextColor(current, lightTheme))"
        )
        assertOnlyMutations(
            update,
            "applyThemeChipBackground(",
            "applyThemeChipBackground(current, lightTheme)"
        )
        assertOrdered(
            drawable,
            "val palette = SettingsPalettePolicy.forTheme(if (lightTheme) \"Light\" else null)",
            "if (current)",
            "setColor(palette?.selectedSurface ?: Color.BLACK)",
            "if (palette != null) CHIP_STROKE_LIGHT_WIDTH else CHIP_STROKE_ACTIVE_WIDTH",
            "palette?.cardStroke ?: Color.WHITE",
            "return",
            "setColor(palette?.controlSurface ?: DARK_CHIP_BG)",
            "if (palette != null) CHIP_STROKE_LIGHT_WIDTH else 0",
            "palette?.cardStroke ?: Color.TRANSPARENT"
        )
        assertOnlyMutations(
            drawable,
            "setColor(",
            "setColor(palette?.selectedSurface ?: Color.BLACK)",
            "setColor(palette?.controlSurface ?: DARK_CHIP_BG)"
        )
        assertOnlyMutations(
            drawable,
            "setStroke(",
            "setStroke(if (palette != null) CHIP_STROKE_LIGHT_WIDTH else CHIP_STROKE_ACTIVE_WIDTH, palette?.cardStroke ?: Color.WHITE)",
            "setStroke(if (palette != null) CHIP_STROKE_LIGHT_WIDTH else 0, palette?.cardStroke ?: Color.TRANSPARENT)"
        )
    }

    @Test
    fun sectionAndFeatureColorsPreserveAllLightAndDarkBranches() {
        val section = method("sectionTabTextColor")
        val feature = method("featureTabBackgroundColor")

        listOf(
            "active && palette != null -> palette.textPrimary",
            "active -> Color.BLACK",
            "palette != null -> palette.textSecondary",
            "else -> COLOR_INACTIVO"
        ).forEach { branch -> assertTokensOnce(section, branch) }
        listOf(
            "palette != null && active -> palette.selectedSurface",
            "palette != null -> palette.controlSurface",
            "active -> DARK_CHIP_ACTIVE_BG",
            "else -> DARK_CHIP_BG"
        ).forEach { branch -> assertTokensOnce(feature, branch) }
    }

    @Test
    fun recognizedControlsPreserveTouchTargetAndParentStyleOrder() {
        val normalize = method("normalizeSettingsControl")
        val contrast = method("applyContrastControlStyles")

        assertTokensOnce(normalize, "is MaterialButton -> styleMaterialButton(view)")
        assertOrdered(
            normalize,
            "if (view.isClickable && view.background != null)",
            "view.minHeight = maxOf(view.minHeight, dp(64))",
            "view.includeFontPadding = false",
            "view.gravity = view.gravity or android.view.Gravity.CENTER_VERTICAL"
        )
        assertOnlyMutations(
            normalize,
            "view.minHeight =",
            "view.minHeight = maxOf(view.minHeight, dp(64))"
        )
        assertOnlyMutations(
            normalize,
            "view.includeFontPadding =",
            "view.includeFontPadding = false"
        )
        assertOnlyMutations(
            normalize,
            "view.gravity =",
            "view.gravity = view.gravity or android.view.Gravity.CENTER_VERTICAL"
        )
        assertOrdered(
            contrast,
            "styleSettingsSurface(view)",
            "if (view is MaterialButton) styleMaterialButton(view)",
            "if (view is TextView) styleInlineTextControl(view)"
        )
    }

    @Test
    fun contrastStylesApplyPressedFeedbackAfterExistingStyles() {
        val contrast = method("applyContrastControlStyles")

        assertOrdered(
            contrast,
            "styleSettingsSurface(view)",
            "if (view is MaterialButton) styleMaterialButton(view)",
            "if (view is TextView) styleInlineTextControl(view)",
            "applyPressedFeedback(view)"
        )
        assertTokensOnce(contrast, "applyPressedFeedback(view)")
    }

    @Test
    fun managedTextColorSetsTextAndCompoundDrawableTintOnlyWhenDrawableExists() {
        assertTokensOnce(source, "internal fun applyManagedTextColor")
        assertExactSignature(
            source,
            "applyManagedTextColor",
            "fun applyManagedTextColor(textView: TextView, color: Int)"
        )

        val body = method("applyManagedTextColor")

        assertOrdered(
            body,
            "textView.setTextColor(color)",
            "if (textView.compoundDrawablesRelative.any { it != null })",
            "textView.compoundDrawableTintList = ColorStateList.valueOf(color)"
        )
        assertOnlyMutations(
            body,
            "textView.setTextColor(",
            "textView.setTextColor(color)"
        )
        assertOnlyMutations(
            body,
            "textView.compoundDrawableTintList =",
            "textView.compoundDrawableTintList = ColorStateList.valueOf(color)"
        )
    }

    @Test
    fun pressedFeedbackFiltersControlsAndResolvesPolicyColor() {
        val pressed = method("applyPressedFeedback")

        assertOrdered(
            pressed,
            "if (!view.isClickable) return",
            "if (view !is ViewGroup) return",
            "val themeName = profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)",
            "val color = ColorStateList.valueOf(SettingsPalettePolicy.pressedFeedbackColor(themeName))"
        )
        listOf(
            "if (!view.isClickable) return",
            "if (view !is ViewGroup) return",
            "ColorStateList.valueOf(SettingsPalettePolicy.pressedFeedbackColor(themeName))"
        ).forEach { assertTokensOnce(pressed, it) }
    }

    @Test
    fun pressedFeedbackReusesOwnedRippleAndRespectsForeignForeground() {
        val pressed = method("applyPressedFeedback")

        assertOrdered(
            pressed,
            "val existing = view.getTag(R.id.tag_settings_press_feedback) as? RippleDrawable",
            "if (existing != null)",
            "existing.setColor(color)",
            "return",
            "if (view.foreground != null) return",
            "val mask = GradientDrawable().apply",
            "setColor(Color.WHITE)",
            "cornerRadius = if (view is CardView) view.radius else dp(16).toFloat()",
            "val ripple = RippleDrawable(color, null, mask)",
            "view.foreground = ripple",
            "view.setTag(R.id.tag_settings_press_feedback, ripple)"
        )
        assertTokensOnce(pressed, "view is CardView")
        assertTokensOnce(pressed, "view.radius")
        assertTokensOnce(pressed, "else dp(16).toFloat()")
        assertTokensOnce(pressed, "existing.setColor(color)")
        assertTokensOnce(pressed, "if (view.foreground != null) return")
        assertTokensOnce(pressed, "val ripple = RippleDrawable(color, null, mask)")
        assertOnlyMutations(pressed, "view.foreground =", "view.foreground = ripple")
        assertOnlyMutations(
            pressed,
            "view.setTag(",
            "view.setTag(R.id.tag_settings_press_feedback, ripple)"
        )
        assertTrue(
            "the same ripple instance must be assigned and tagged",
            KotlinSourceContract.normalize(pressed).indexOf(
                KotlinSourceContract.normalize("view.foreground = ripple")
            ) < KotlinSourceContract.normalize(pressed).indexOf(
                KotlinSourceContract.normalize("view.setTag(R.id.tag_settings_press_feedback, ripple)")
            )
        )
    }

    @Test
    fun pressedFeedbackDeclaresStableTagId() {
        val ids = File("src/main/res/values/ids.xml").readText()
        assertTrue(ids.contains("<item name=\"tag_settings_press_feedback\" type=\"id\" />"))
    }

    @Test
    fun materialAndInlineControlsPreserveTintsStrokesCornersAndText() {
        val material = method("styleMaterialButton")
        val inline = method("styleInlineTextControl")

        assertOrdered(
            material,
            "val palette = activePalette()",
            "button.backgroundTintList = ColorStateList.valueOf(palette?.controlSurface ?: DARK_BUTTON_SURFACE)",
            "button.strokeColor = ColorStateList.valueOf(palette?.cardStroke ?: DARK_SURFACE_STROKE)",
            "button.strokeWidth = dp(1)",
            "button.cornerRadius = dp(12)",
            "button.setTextColor(palette?.textPrimary ?: Color.WHITE)",
            "button.isAllCaps = false"
        )
        assertOnlyMutations(
            material,
            "button.backgroundTintList =",
            "button.backgroundTintList = ColorStateList.valueOf(palette?.controlSurface ?: DARK_BUTTON_SURFACE)"
        )
        assertOnlyMutations(
            material,
            "button.strokeColor =",
            "button.strokeColor = ColorStateList.valueOf(palette?.cardStroke ?: DARK_SURFACE_STROKE)"
        )
        assertOnlyMutations(material, "button.strokeWidth =", "button.strokeWidth = dp(1)")
        assertOnlyMutations(material, "button.cornerRadius =", "button.cornerRadius = dp(12)")
        assertOnlyMutations(
            material,
            "button.setTextColor(",
            "button.setTextColor(palette?.textPrimary ?: Color.WHITE)"
        )
        assertOnlyMutations(material, "button.isAllCaps =", "button.isAllCaps = false")
        assertOrdered(
            inline,
            "val palette = activePalette() ?: return",
            "val tint = textView.backgroundTintList?.defaultColor ?: return",
            "if (tint != DARK_INLINE_CONTROL_SURFACE) return",
            "textView.backgroundTintList = ColorStateList.valueOf(palette.controlSurface)",
            "textView.setTextColor(palette.textPrimary)"
        )
        assertOnlyMutations(
            inline,
            "textView.backgroundTintList =",
            "textView.backgroundTintList = ColorStateList.valueOf(palette.controlSurface)"
        )
        assertOnlyMutations(
            inline,
            "textView.setTextColor(",
            "textView.setTextColor(palette.textPrimary)"
        )
    }

    @Test
    fun surfacesPreserveRecognitionTagRadiiColorsAndStrokes() {
        val surface = method("styleSettingsSurface")

        assertOrdered(
            surface,
            "val group = view as? ViewGroup ?: return",
            "val taggedKind = group.getTag(R.id.tag_settings_surface_kind) as? Int",
            "DARK_CARD_SURFACE -> SURFACE_KIND_CARD",
            "DARK_CONTROL_SURFACE -> SURFACE_KIND_CONTROL",
            "else -> return",
            "group.setTag(R.id.tag_settings_surface_kind, it)",
            "val palette = activePalette()",
            "group.background = when (kind)"
        )
        assertTokensOnce(
            surface,
            "SURFACE_KIND_CONTROL -> roundedSurface(palette?.controlSurface ?: DARK_CONTROL_SURFACE, radiusDp = 24, strokeColor = palette?.cardStroke ?: DARK_CONTROL_STROKE)"
        )
        assertTokensOnce(
            surface,
            "else -> roundedSurface(palette?.cardSurface ?: DARK_CARD_SURFACE, radiusDp = 16, strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE)"
        )
        assertOnlyMutations(
            surface,
            "group.setTag(",
            "group.setTag(R.id.tag_settings_surface_kind, it)"
        )
        assertOnlyMutations(surface, "group.background =", "group.background = when (kind)")
        assertOnlyMutations(
            surface,
            "roundedSurface(",
            "roundedSurface(palette?.controlSurface ?: DARK_CONTROL_SURFACE, radiusDp = 24, strokeColor = palette?.cardStroke ?: DARK_CONTROL_STROKE)",
            "roundedSurface(palette?.cardSurface ?: DARK_CARD_SURFACE, radiusDp = 16, strokeColor = palette?.cardStroke ?: DARK_SURFACE_STROKE)"
        )
    }

    @Test
    fun drawableHelpersPreserveResourceStrokeDividerAndDepthFirstLayerPriority() {
        assertTokensOnce(
            method("settingsCardBackground"),
            "ContextCompat.getDrawable(context, R.drawable.bg_settings_card)"
        )
        assertTokensOnce(
            method("styleDivider"),
            "view.setBackgroundColor(if (lightTheme) LIGHT_DIVIDER else DARK_DIVIDER)"
        )
        assertOnlyMutations(
            method("styleDivider"),
            "view.setBackgroundColor(",
            "view.setBackgroundColor(if (lightTheme) LIGHT_DIVIDER else DARK_DIVIDER)"
        )
        assertOrdered(
            method("roundedSurface"),
            "GradientDrawable().apply",
            "setColor(color)",
            "cornerRadius = dp(radiusDp).toFloat()",
            "if (strokeColor != null) setStroke(dp(1), strokeColor)"
        )
        assertOnlyMutations(method("roundedSurface"), "setColor(", "setColor(color)")
        assertOnlyMutations(
            method("roundedSurface"),
            "cornerRadius =",
            "cornerRadius = dp(radiusDp).toFloat()"
        )
        assertOnlyMutations(
            method("roundedSurface"),
            "setStroke(",
            "setStroke(dp(1), strokeColor)"
        )

        assertExactDirectStatements(
            source,
            "backgroundColor",
            "backgroundColor(view.background)"
        )

        val backgroundColor = KotlinSourceContract.rawLambdaBodyAfter(
            source,
            "private fun backgroundColor(drawable: Drawable?)"
        )
        assertOrdered(
            backgroundColor,
            "if (drawable == null) return null",
            "val pending = ArrayDeque<Drawable>()",
            "pending.add(drawable)",
            "while (pending.isNotEmpty())",
            "val current = pending.removeFirst()",
            "is GradientDrawable -> current.color?.defaultColor?.let { return it }",
            "is LayerDrawable",
            "for (index in current.numberOfLayers - 1 downTo 0)",
            "pending.addFirst(current.getDrawable(index))",
            "return null"
        )
    }

    @Test
    fun controlConstantsPreserveExactVisualValues() {
        val constants = KotlinSourceContract.rawLambdaBodyAfter(source, "private companion object")
        listOf(
            "COLOR_INACTIVO = \"#BBFFFFFF\".toColorInt()",
            "LIGHT_DIVIDER = \"#22000000\".toColorInt()",
            "DARK_DIVIDER = \"#33FFFFFF\".toColorInt()",
            "DARK_CARD_SURFACE = \"#1A1C20\".toColorInt()",
            "DARK_CONTROL_SURFACE = \"#181923\".toColorInt()",
            "DARK_BUTTON_SURFACE = \"#252331\".toColorInt()",
            "DARK_INLINE_CONTROL_SURFACE = \"#2A2A3A\".toColorInt()",
            "DARK_SIDEBAR_SURFACE = \"#0D0D18\".toColorInt()",
            "DARK_SIDEBAR_SELECTION = \"#34343D\".toColorInt()",
            "DARK_BACK_SURFACE = \"#292A34\".toColorInt()",
            "DARK_SURFACE_STROKE = \"#1FFFFFFF\".toColorInt()",
            "DARK_CONTROL_STROKE = \"#33FFFFFF\".toColorInt()",
            "DARK_CHIP_BG = \"#1AFFFFFF\".toColorInt()",
            "DARK_CHIP_ACTIVE_BG = \"#CCFFFFFF\".toColorInt()",
            "CHIP_CORNER_RADIUS = 40f",
            "CHIP_STROKE_ACTIVE_WIDTH = 4",
            "CHIP_STROKE_LIGHT_WIDTH = 1"
        ).forEach { constant -> assertTokensOnce(constants, constant) }
    }

    @Test
    fun interactiveControlsStyleSeekBarsActionButtonsInputsAndDots() {
        val contrast = method("applyContrastControlStyles")
        assertOrdered(
            contrast,
            "applyPressedFeedback(view)",
            "styleInteractiveControls(view)"
        )
        assertTokensOnce(contrast, "styleInteractiveControls(view)")

        val interactive = KotlinSourceContract.rawMethodBody(source, "styleInteractiveControls")
        assertOrdered(
            interactive,
            "is SeekBar -> styleSeekBar(view)",
            "is ProgressBar -> styleProgressBar(view)",
            "is EditText -> styleEditText(view)",
            "is SwitchCompat -> styleSwitch(view)",
            "is TextView ->",
            "styleActionTextView(view)",
            "styleSegmentOption(view)",
            "is ImageView -> styleImageView(view)",
            "else -> styleDotIndicator(view)"
        )

        val seekBar = KotlinSourceContract.rawMethodBody(source, "styleSeekBar")
        assertTokensOnce(seekBar, "if (seekBar.id == R.id.seekLedR || seekBar.id == R.id.seekLedG || seekBar.id == R.id.seekLedB) return")
        assertOrdered(
            seekBar,
            "seekBar.progressTintList = tintList",
            "seekBar.thumbTintList = tintList",
            "seekBar.progressBackgroundTintList = trackBgList"
        )

        val editText = KotlinSourceContract.rawMethodBody(source, "styleEditText")
        assertOrdered(
            editText,
            "editText.setTextColor(palette.textPrimary)",
            "editText.setHintTextColor(palette.textSecondary)",
            "editText.backgroundTintList = ColorStateList.valueOf(palette.cardStroke)"
        )
    }

    private fun method(name: String) = KotlinSourceContract.rawMethodBody(source, name)

}

