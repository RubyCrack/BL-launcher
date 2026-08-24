package com.ruben.launcherruby.ui.settings

import java.io.File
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
        assertDirectDelegation(facade, "applyCommonTabStyle", "hierarchy.applyCommonTabStyle(root)")
        assertDirectDelegation(facade, "applyLightThemeContrast", "hierarchy.applyLightThemeContrast(root)")
        assertDirectDelegation(facade, "applySettingsChrome", "controls.applySettingsChrome(")
        assertDirectDelegation(facade, "createThemeBackground", "controls.createThemeBackground(active, lightTheme)")
        assertDirectDelegation(facade, "themeChipTextColor", "controls.themeChipTextColor(active, lightTheme)")
        assertDirectDelegation(facade, "updateThemeChip", "controls.updateThemeChip(chip, theme, lightTheme)")
        assertDirectDelegation(facade, "sectionTabTextColor", "controls.sectionTabTextColor(active)")
        assertDirectDelegation(facade, "featureTabBackgroundColor", "controls.featureTabBackgroundColor(active)")
        assertDirectDelegation(facade, "applySegmentOptionState", "controls.applySegmentOptionState(")
        assertDirectDelegation(facade, "applySectionTabState", "controls.applySectionTabState(tab, active)")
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

    @Test
    fun sectionTabStatePreservesActivitySemanticsAndOrderingExactly() {
        val controls = readSource(controlsFile)
        val actual = KotlinSourceContract.directMethodStatements(controls, "applySectionTabState")
        val expected = """
            tab.isSelected = active
            tab.alpha = 1f
            tab.paint.isFakeBoldText = active
            tab.setTextColor(sectionTabTextColor(active))
            tab.backgroundTintList = ColorStateList.valueOf(featureTabBackgroundColor(active))
            tab.invalidate()
        """.trimIndent()

        assertEquals(
            KotlinSourceContract.functionalTokens(expected),
            KotlinSourceContract.functionalTokens(actual)
        )
    }

    private fun assertDirectDelegation(source: String, method: String, delegation: String) {
        val body = KotlinSourceContract.directMethodStatements(source, method)
        assertEquals(1, KotlinSourceContract.occurrences(body, delegation))
        assertEquals(1, KotlinSourceContract.occurrences(source, delegation))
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
