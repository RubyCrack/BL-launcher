package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Test
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactDirectStatements
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactSignature
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertNoTokens
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertOnlyMutations
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertOrdered
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertTokensOnce

class SettingsHierarchyStylerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHierarchyStyler.kt"
    ).readText()

    @Test
    fun commonEntryNormalizesBlocksBeforeControlsAndContrastStartsUnpreserved() {
        assertExactDirectStatements(
            source,
            "applyCommonTabStyle",
            """
                normalizeDirectBlocks(root)
                normalizeSettingsControls(root)
            """.trimIndent()
        )
        assertExactDirectStatements(
            source,
            "applyLightThemeContrast",
            "adjustLightThemeContrast(root, preserveSurfaceText = false)"
        )
    }

    @Test
    fun directBlocksPreserveRootSelectionPaddingMarginsAndSubtabExclusion() {
        val body = method("normalizeDirectBlocks")

        assertOrdered(
            body,
            "is ScrollView -> root.getChildAt(0) as? LinearLayout",
            "is LinearLayout -> root",
            "else -> null",
            "val horizontalPadding = dp(20)",
            "if (content.paddingStart < horizontalPadding || content.paddingEnd < horizontalPadding)",
            "maxOf(content.paddingStart, horizontalPadding)",
            "content.paddingTop",
            "maxOf(content.paddingEnd, horizontalPadding)",
            "maxOf(content.paddingBottom, dp(28))",
            "content.children.forEach"
        )
        assertOrdered(
            body,
            "if (child !is LinearLayout || child.background != null) return@forEach",
            "if (child.tag == TAG_SUBTAB_BAR) return@forEach",
            "if (child.layoutParams.width != ViewGroup.LayoutParams.MATCH_PARENT) return@forEach",
            "child.background = controls.settingsCardBackground()",
            "maxOf(child.paddingStart, dp(18))",
            "maxOf(child.paddingTop, dp(16))",
            "maxOf(child.paddingEnd, dp(18))",
            "maxOf(child.paddingBottom, dp(16))",
            "layoutParams.bottomMargin = maxOf(layoutParams.bottomMargin, dp(14))",
            "child.layoutParams = layoutParams"
        )
        assertOnlyMutations(
            body,
            "content.setPadding(",
            "content.setPadding(maxOf(content.paddingStart, horizontalPadding), content.paddingTop, maxOf(content.paddingEnd, horizontalPadding), maxOf(content.paddingBottom, dp(28)))"
        )
        assertOnlyMutations(
            body,
            "child.background =",
            "child.background = controls.settingsCardBackground()"
        )
        assertOnlyMutations(
            body,
            "child.setPadding(",
            "child.setPadding(maxOf(child.paddingStart, dp(18)), maxOf(child.paddingTop, dp(16)), maxOf(child.paddingEnd, dp(18)), maxOf(child.paddingBottom, dp(16)))"
        )
        assertOnlyMutations(
            body,
            "layoutParams.bottomMargin =",
            "layoutParams.bottomMargin = maxOf(layoutParams.bottomMargin, dp(14))"
        )
        assertOnlyMutations(
            body,
            "child.layoutParams =",
            "child.layoutParams = layoutParams"
        )
    }

    @Test
    fun controlTraversalStylesParentThenEveryChildFromZeroToChildCount() {
        val body = method("normalizeSettingsControls")

        assertOrdered(
            body,
            "controls.normalizeSettingsControl(view)",
            "if (view is ViewGroup)",
            "for (index in 0 until view.childCount)",
            "normalizeSettingsControls(view.getChildAt(index))"
        )
        assertNoTokens(body, "view.minHeight")
    }

    @Test
    fun contrastStylesParentAndDividerBeforeTextOrEveryChild() {
        val body = method("adjustLightThemeContrast")

        assertOrdered(
            body,
            "controls.applyContrastControlStyles(view)",
            "adjustLightThemeDivider(view)",
            "is TextView -> adjustLightThemeText(view, preserveSurfaceText)",
            "val preserveChildText = controls.backgroundColor(view)?.let",
            "ThemeManager.luminance(it) < DARK_SURFACE_LUMINANCE",
            "?: preserveSurfaceText",
            "for (index in 0 until view.childCount)",
            "adjustLightThemeContrast(view.getChildAt(index), preserveChildText)"
        )
    }

    @Test
    fun textTagsAndEarlyReturnsPreserveSectionAndDarkSurfaceBehavior() {
        val body = method("adjustLightThemeText")

        assertOrdered(
            body,
            "if (textView.tag == TAG_KEEP_LIGHT_TEXT && (!isLightThemeActive() || preserveSurfaceText))",
            "textView.setTextColor(Color.WHITE)",
            "return",
            "if (textView.tag == TAG_SECTION_TAB)",
            "textView.setTextColor(controls.sectionTabTextColor(textView.isSelected))",
            "return",
            "if (textView.tag == SETTINGS_PERMISSION_GRANTED_TAG || textView.tag == SETTINGS_PERMISSION_PENDING_TAG)",
            "applyManagedTextColor(textView, SettingsPalettePolicy.permissionStatusColor(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), textView.tag == SETTINGS_PERMISSION_GRANTED_TAG))",
            "return",
            "if (textView.tag == TAG_DANGER_TEXT)",
            "applyManagedTextColor(textView, SettingsPalettePolicy.dangerColor(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)))",
            "return",
            "if (preserveSurfaceText) return",
            "if (textView.background != null) return",
            "val actual = textView.currentTextColor",
            "val alpha = Color.alpha(actual)"
        )
        assertOnlyMutations(
            body,
            "textView.setTextColor(",
            "textView.setTextColor(Color.WHITE)",
            "textView.setTextColor(controls.sectionTabTextColor(textView.isSelected))"
        )
        assertNoTokens(body, "textView.alpha =")
    }

    @Test
    fun managedTextColorSetsTextAndCompoundDrawableTintOnlyWhenDrawableExists() {
        assertTokensOnce(source, "import android.content.res.ColorStateList")
        assertTokensOnce(source, "private fun applyManagedTextColor")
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
    fun lightAndDarkTextBranchesPreserveThresholdsManagedColorsAndAlpha() {
        val body = method("adjustLightThemeText")

        assertOrdered(
            body,
            "if (isLightThemeActive())",
            "if (ThemeManager.luminance(actual) < LIGHT_LUMINANCE_THRESHOLD) return",
            "val palette = activePalette() ?: return",
            "if (alpha < LIGHT_ALPHA_SEMITRANSPARENT)",
            "palette.textSecondary",
            "else",
            "palette.textPrimary",
            "applyManagedTextColor(textView, Color.argb(alpha.coerceAtLeast(LIGHT_ALPHA_MIN), Color.red(base), Color.green(base), Color.blue(base)))",
            "else if (isManagedLightTextColor(actual))",
            "applyManagedTextColor(textView, Color.argb(alpha, 255, 255, 255))"
        )
        assertOnlyMutations(
            body,
            "applyManagedTextColor(",
            "applyManagedTextColor(textView, SettingsPalettePolicy.permissionStatusColor(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), textView.tag == SETTINGS_PERMISSION_GRANTED_TAG))",
            "applyManagedTextColor(textView, SettingsPalettePolicy.dangerColor(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)))",
            "applyManagedTextColor(textView, Color.argb(alpha.coerceAtLeast(LIGHT_ALPHA_MIN), Color.red(base), Color.green(base), Color.blue(base)))",
            "applyManagedTextColor(textView, Color.argb(alpha, 255, 255, 255))"
        )
    }

    @Test
    fun managedLightColorsCompareRgbOfBothPaletteTextColors() {
        assertExactDirectStatements(
            source,
            "isManagedLightTextColor",
            """
                val palette = SettingsPalettePolicy.forTheme("Light") ?: return false
                val red = Color.red(color)
                val green = Color.green(color)
                val blue = Color.blue(color)
                return (red == Color.red(palette.textPrimary) && green == Color.green(palette.textPrimary) && blue == Color.blue(palette.textPrimary)) ||
                    (red == Color.red(palette.textSecondary) && green == Color.green(palette.textSecondary) && blue == Color.blue(palette.textSecondary))
            """.trimIndent()
        )
    }

    @Test
    fun dividerRecognizesEitherOnePixelDimensionAndUsesCurrentTheme() {
        val body = method("adjustLightThemeDivider")

        assertOrdered(
            body,
            "val layoutParams = view.layoutParams ?: return",
            "if (layoutParams.height == 1 || layoutParams.width == 1)",
            "controls.styleDivider(view, isLightThemeActive())"
        )
    }

    @Test
    fun hierarchyConstantsPreserveTagsLuminanceAndAlphaThresholds() {
        val constants = KotlinSourceContract.rawLambdaBodyAfter(source, "private companion object")
        listOf(
            "TAG_SECTION_TAB = \"settings_section_tab\"",
            "TAG_SUBTAB_BAR = \"settings_subtab_bar\"",
            "TAG_KEEP_LIGHT_TEXT = \"settings_keep_light_text\"",
            "TAG_DANGER_TEXT = \"settings_danger_text\"",
            "LIGHT_ALPHA_SEMITRANSPARENT = 210",
            "LIGHT_ALPHA_MIN = 180",
            "LIGHT_LUMINANCE_THRESHOLD = 0.7",
            "DARK_SURFACE_LUMINANCE = 0.45"
        ).forEach { constant -> assertTokensOnce(constants, constant) }
    }

    @Test
    fun hierarchyUsesPalettePolicyAndPreservesExactThemeLookupAndDpFormula() {
        assertExactDirectStatements(
            source,
            "activePalette",
            "SettingsPalettePolicy.forTheme(profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME))"
        )
        assertExactDirectStatements(
            source,
            "isLightThemeActive",
            "profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == \"Light\""
        )
        assertExactDirectStatements(
            source,
            "dp",
            "(value * context.resources.displayMetrics.density).toInt()"
        )
    }

    private fun method(name: String) = KotlinSourceContract.rawMethodBody(source, name)

}
