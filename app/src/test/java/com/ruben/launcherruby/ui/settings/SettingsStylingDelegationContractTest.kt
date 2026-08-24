package com.ruben.launcherruby.ui.settings

import java.io.File
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactDirectStatements as assertOnlyStatements
import com.ruben.launcherruby.ui.settings.StylingSourceContractAssertions.assertExactSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStylingDelegationContractTest {
    private val facadeFile = sourceFile("SettingsUiStyler.kt")
    private val controlsFile = sourceFile("SettingsControlStyler.kt")
    private val hierarchyFile = sourceFile("SettingsHierarchyStyler.kt")

    @Test
    fun facadeRetainsItsPublicApiAndAddsSectionTabState() {
        val facade = readSource(facadeFile)
        val publicMethods = Regex("\\bfun\\s+(\\w+)\\s*\\(")
            .findAll(KotlinSourceContract.code(facade))
            .map { it.groupValues[1] }
            .toSet()

        assertEquals(
            setOf(
                "applyCommonTabStyle",
                "applyLightThemeContrast",
                "applySettingsChrome",
                "dp",
                "isLightThemeActive",
                "createThemeBackground",
                "themeChipTextColor",
                "updateThemeChip",
                "sectionTabTextColor",
                "featureTabBackgroundColor",
                "applySegmentOptionState",
                "applySectionTabState"
            ),
            publicMethods
        )
    }

    @Test
    fun facadeConstructsBothDelegatesAndForwardsEveryStylingPathExactlyOnce() {
        val facade = readSource(facadeFile)
        val facadeCode = KotlinSourceContract.code(facade)

        assertContainsOnce(facadeCode, "SettingsControlStyler(context, profilePrefs)")
        assertContainsOnce(facadeCode, "SettingsHierarchyStyler(context, profilePrefs, controls)")
        assertOnlyStatements(facade, "applyCommonTabStyle", "hierarchy.applyCommonTabStyle(root)")
        assertOnlyStatements(facade, "applyLightThemeContrast", "hierarchy.applyLightThemeContrast(root)")
        assertOnlyStatements(
            facade,
            "applySettingsChrome",
            """
                controls.applySettingsChrome(
                    animatedBackground,
                    sidebarContainer,
                    sidebar,
                    sidebarSelection,
                    backButton
                )
            """.trimIndent()
        )
        assertOnlyStatements(
            facade,
            "createThemeBackground",
            "controls.createThemeBackground(active, lightTheme)"
        )
        assertOnlyStatements(
            facade,
            "themeChipTextColor",
            "return controls.themeChipTextColor(active, lightTheme)"
        )
        assertOnlyStatements(facade, "updateThemeChip", "controls.updateThemeChip(chip, theme, lightTheme)")
        assertOnlyStatements(
            facade,
            "sectionTabTextColor",
            "return controls.sectionTabTextColor(active)"
        )
        assertOnlyStatements(
            facade,
            "featureTabBackgroundColor",
            "return controls.featureTabBackgroundColor(active)"
        )
        assertOnlyStatements(
            facade,
            "applySegmentOptionState",
            "controls.applySegmentOptionState(option, selected, styleBackground)"
        )
        assertOnlyStatements(facade, "applySectionTabState", "controls.applySectionTabState(tab, active)")
    }

    @Test
    fun facadeAllowsLogicOnlyForDpAndLightThemeLookup() {
        val facade = readSource(facadeFile)
        assertOnlyStatements(
            facade,
            "dp",
            "(value * context.resources.displayMetrics.density).toInt()"
        )
        assertOnlyStatements(
            facade,
            "isLightThemeActive",
            "profilePrefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME) == \"Light\""
        )

        assertContainsOnce(facade, "private val controls = SettingsControlStyler(context, profilePrefs)")
        assertContainsOnce(
            facade,
            "private val hierarchy = SettingsHierarchyStyler(context, profilePrefs, controls)"
        )
        assertEquals(
            "Facade may only retain constructor dependencies and delegate wiring",
            4,
            Regex("\\bprivate\\s+val\\s+").findAll(KotlinSourceContract.code(facade)).count()
        )
        assertFalse("Facade must not add initializer logic", Regex("\\binit\\s*\\{").containsMatchIn(facade))
    }

    @Test
    fun facadeThemeForwardersPreserveExactDefaultsAndSignatures() {
        val facade = readSource(facadeFile)

        assertExactSignature(
            facade,
            "createThemeBackground",
            "fun createThemeBackground(active: Boolean, lightTheme: Boolean = isLightThemeActive())"
        )
        assertExactSignature(
            facade,
            "themeChipTextColor",
            "fun themeChipTextColor(active: Boolean, lightTheme: Boolean = isLightThemeActive()): Int"
        )
    }

    @Test
    fun facadeContainsNoExtractedStylingOrTraversalImplementation() {
        val facade = KotlinSourceContract.code(readSource(facadeFile))

        listOf(
            "GradientDrawable",
            "ColorStateList",
            "MaterialButton",
            "ViewGroup",
            "childCount",
            "getChildAt(",
            "roundedSurface(",
            "setTextColor(",
            "setBackgroundColor(",
            "backgroundTintList ="
        ).forEach { extractedSymbol -> assertFalse(extractedSymbol, facade.contains(extractedSymbol)) }
    }

    @Test
    fun recursiveTraversalExistsOnlyInHierarchyStyler() {
        val facade = KotlinSourceContract.code(readSource(facadeFile))
        val controls = KotlinSourceContract.code(readSource(controlsFile))
        val hierarchy = KotlinSourceContract.code(readSource(hierarchyFile))

        listOf("normalizeSettingsControls", "adjustLightThemeContrast").forEach { recursiveMethod ->
            assertTrue(recursiveMethod, hierarchy.contains("fun $recursiveMethod"))
            assertTrue(recursiveMethod, KotlinSourceContract.occurrences(hierarchy, "$recursiveMethod(") >= 2)
            assertFalse(recursiveMethod, facade.contains(recursiveMethod))
            assertFalse(recursiveMethod, controls.contains(recursiveMethod))
        }
        listOf("childCount", "getChildAt(", ".children").forEach { traversal ->
            assertTrue(traversal, hierarchy.contains(traversal))
            assertFalse(traversal, facade.contains(traversal))
            assertFalse(traversal, controls.contains(traversal))
        }
    }

    @Test
    fun drawableAndRecognizedControlStylingExistsOnlyInControlStyler() {
        val facade = KotlinSourceContract.code(readSource(facadeFile))
        val controls = KotlinSourceContract.code(readSource(controlsFile))
        val hierarchy = KotlinSourceContract.code(readSource(hierarchyFile))

        listOf("GradientDrawable", "ColorStateList", "MaterialButton").forEach { controlSymbol ->
            assertTrue(controlSymbol, controls.contains(controlSymbol))
            assertFalse(controlSymbol, facade.contains(controlSymbol))
            assertFalse(controlSymbol, hierarchy.contains(controlSymbol))
        }
        listOf("styleMaterialButton", "styleInlineTextControl", "styleSettingsSurface").forEach { method ->
            assertTrue(method, controls.contains("fun $method"))
            assertFalse(method, facade.contains("fun $method"))
            assertFalse(method, hierarchy.contains("fun $method"))
        }
    }

    @Test
    fun bothStylingPathsResolveLightPaletteOnlyThroughPalettePolicy() {
        val controls = KotlinSourceContract.code(readSource(controlsFile))
        val hierarchy = KotlinSourceContract.code(readSource(hierarchyFile))

        assertTrue(controls.contains("SettingsPalettePolicy.forTheme("))
        assertTrue(hierarchy.contains("SettingsPalettePolicy.forTheme("))
        listOf("0xFF252936", "0xFF626978", "0xFFC8D1DC", "0xFFB4C0CD", "0xFFAAB5C2")
            .forEach { lightColor ->
                assertFalse("ControlStyler duplicates $lightColor", controls.contains(lightColor))
                assertFalse("HierarchyStyler duplicates $lightColor", hierarchy.contains(lightColor))
            }
    }

    private fun readSource(file: File): String {
        assertTrue("Missing production source ${file.path}", file.isFile)
        return file.takeIf(File::isFile)?.readText().orEmpty()
    }

    private fun sourceFile(name: String) = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/$name"
    )

    private fun assertContainsOnce(source: String, expected: String) {
        assertEquals(expected, 1, KotlinSourceContract.occurrences(source, expected))
    }
}
