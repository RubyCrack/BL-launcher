package com.ruben.launcherruby.ui.settings

import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.NodeList

class SettingsXmlHierarchyContractTest {
    private var resDirectory = File("src/main/res")
    private val functionsSource = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsFunctionsSectionController.kt"
    ).readText()

    @Test
    fun functionsUseCanonicalFeatureLayoutNames() {
        assertTrue(File("src/main/res/layout/tab_features_general.xml").isFile)
        assertTrue(File("src/main/res/layout/tab_features_driver.xml").isFile)
        assertFalse(File("src/main/res/layout/tab_feautres_general.xml").exists())
        assertFalse(File("src/main/res/layout/tab_feautres_driver.xml").exists())
        assertTrue(functionsSource.contains("R.layout.tab_features_general"))
        assertTrue(functionsSource.contains("R.layout.tab_features_driver"))
    }

    @Test
    fun canonicalFeatureLayoutsKeepTheirBindingIds() {
        assertLayoutContains(
            File("src/main/res/layout/tab_features_general.xml"),
            "btnWidgetOff",
            "btnWidgetOn",
            "btnSeleccionarNavApp"
        )
        assertLayoutContains(
            File("src/main/res/layout/tab_features_driver.xml"),
            "btnDriverOff",
            "btnDriverOn"
        )
    }

    @Test
    fun displayControlsKeepIdsAndSafeTouchTargets() {
        assertDisplayControls(
            "tab_display_brightness.xml",
            "btnBrilloManual", "btnBrilloAuto", "seekBrillo"
        )
        assertDisplayControls(
            "tab_display_darkmode.xml",
            "btnLight", "btnDark", "btnAuto", "btnScreenOff", "btnScreenOn",
            "btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom",
            "infoMotionPresets", "infoMotionTouch", "infoMotionTransitions", "infoMotionAmbient",
            "infoMotionGlow", "infoMotionFft", "infoMotionCanvas", "infoMotionMap",
            "switchMotionTouch", "switchMotionTransitions", "switchMotionAmbient", "switchMotionGlow",
            "switchMotionFft", "switchMotionCanvas", "switchMotionMap", "switchReduceMotionDriving"
        )
        assertDisplayControls(
            "tab_display_led.xml",
            "btnLedDynamic", "btnLedStatic", "seekLedR", "seekLedG", "seekLedB"
        )
        assertDisplayControls(
            "tab_display_noche.xml",
            "btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff",
            "seekNocheInicio", "seekNocheFin"
        )
        assertDisplayControls(
            "tab_display_unit.xml",
            "btn12h", "btn24h", "btnKm", "btnMile", "btnCelsius", "btnFahrenheit"
        )
    }

    @Test
    fun displayRefactorPreservesVisualSemantics() {
        assertAttribute("tab_display_darkmode.xml", "btnLight", "background", "@drawable/bg_segment_item_left")
        assertAttribute("tab_display_darkmode.xml", "btnAuto", "background", "@drawable/bg_segment_item_right")
        assertAttribute("tab_display_darkmode.xml", "btnMotionOff", "background", "@drawable/bg_segment_item_left")
        assertAttribute("tab_display_darkmode.xml", "btnMotionCustom", "background", "@drawable/bg_segment_item_right")
        assertAttribute("tab_display_darkmode.xml", "infoMotionPresets", "alpha", "0.55")
        assertAttribute("tab_display_darkmode.xml", "infoMotionPresets", "layout_marginEnd", "6dp")

        assertRowMargin("tab_display_brightness.xml", "Modo de Brillo", "24dp")
        assertRowMargin("tab_display_darkmode.xml", "Modo Oscuro", "24dp")
        assertRowMargin("tab_display_darkmode.xml", "Mantener Pantalla Encendida", "24dp")
        assertRowMargin("tab_display_darkmode.xml", "Movimiento y Animaciones", "12dp")
        assertRowMargin("tab_display_darkmode.xml", "Reducir al conducir", "12dp")
        assertRowMargin("tab_display_noche.xml", "Modo Noche", "24dp")
        assertRowMargin("tab_display_unit.xml", "Formato de Hora", "12dp")
        assertRowMargin("tab_display_unit.xml", "Distancia", "12dp")
        assertRowMargin("tab_display_unit.xml", "Temperatura", "12dp")
        listOf(
            "tab_display_brightness.xml" to "Modo de Brillo",
            "tab_display_darkmode.xml" to "Modo Oscuro",
            "tab_display_darkmode.xml" to "Mantener Pantalla Encendida",
            "tab_display_darkmode.xml" to "Movimiento y Animaciones",
            "tab_display_darkmode.xml" to "Reducir al conducir",
            "tab_display_led.xml" to "Modo LED",
            "tab_display_noche.xml" to "Modo Noche",
            "tab_display_unit.xml" to "Formato de Hora",
            "tab_display_unit.xml" to "Distancia",
            "tab_display_unit.xml" to "Temperatura"
        ).forEach { (layout, title) -> assertTextAttribute(layout, title, "includeFontPadding", "true") }

        val segmentOptions = mapOf(
            "tab_display_brightness.xml" to listOf("btnBrilloManual", "btnBrilloAuto"),
            "tab_display_darkmode.xml" to listOf(
                "btnLight", "btnDark", "btnAuto", "btnScreenOff", "btnScreenOn",
                "btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom"
            ),
            "tab_display_led.xml" to listOf("btnLedDynamic", "btnLedStatic"),
            "tab_display_noche.xml" to listOf("btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff"),
            "tab_display_unit.xml" to listOf("btn12h", "btn24h", "btnKm", "btnMile", "btnCelsius", "btnFahrenheit")
        )
        segmentOptions.forEach { (layout, ids) ->
            ids.forEach { assertAttribute(layout, it, "includeFontPadding", "true") }
        }
        listOf("btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom")
            .forEach { assertAttribute("tab_display_darkmode.xml", it, "textSize", "14sp") }
        listOf(
            "tab_display_brightness.xml",
            "tab_display_darkmode.xml",
            "tab_display_led.xml",
            "tab_display_noche.xml",
            "tab_display_unit.xml"
        ).forEach { assertSegmentedControlHeights(it, "50dp") }
    }

    @Test
    fun touchGeometryResolverUsesUnqualifiedResourcesAndStyleInheritance() {
        val fixture = Files.createTempDirectory("settings-xml-contract").toFile()
        val originalResDirectory = resDirectory
        try {
            File(fixture, "values").mkdirs()
            File(fixture, "values-night").mkdirs()
            File(fixture, "values/dimens.xml").writeText(
                "<resources><dimen name=\"touch_size\">48dp</dimen></resources>"
            )
            File(fixture, "values-night/dimens.xml").writeText(
                "<resources><dimen name=\"touch_size\">32dp</dimen></resources>"
            )
            File(fixture, "values/styles.xml").writeText(
                """
                <resources>
                    <style name="Widget.Base"><item name="android:minHeight">@dimen/touch_size</item></style>
                    <style name="Widget.ExplicitChild" parent="Widget.Base" />
                    <style name="Widget.DottedChild"><item name="android:minWidth">48dp</item></style>
                    <style name="Widget.DottedChild.Grandchild" />
                </resources>
                """.trimIndent()
            )
            resDirectory = fixture

            assertEquals(48, dimenValue("touch_size"))
            assertEquals("@dimen/touch_size", styleItem("Widget.ExplicitChild", "android:minHeight"))
            assertEquals("48dp", styleItem("Widget.DottedChild.Grandchild", "android:minWidth"))
        } finally {
            resDirectory = originalResDirectory
            fixture.deleteRecursively()
        }
    }

    @Test
    fun rowMarginFindsSemanticAncestorBeyondAnonymousWrappers() {
        val fixture = Files.createTempDirectory("settings-row-contract").toFile()
        val originalResDirectory = resDirectory
        try {
            File(fixture, "layout").mkdirs()
            File(fixture, "layout/semantic_row.xml").writeText(
                """
                <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:orientation="horizontal"
                    android:background="@drawable/bg_toggle_container"
                    android:layout_marginBottom="12dp">
                    <LinearLayout android:layout_width="wrap_content" android:layout_height="wrap_content">
                        <TextView android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="Wrapped title" />
                    </LinearLayout>
                </LinearLayout>
                """.trimIndent()
            )
            resDirectory = fixture

            assertRowMargin("semantic_row.xml", "Wrapped title", "12dp")
        } finally {
            resDirectory = originalResDirectory
            fixture.deleteRecursively()
        }
    }

    private fun assertDisplayControls(layoutName: String, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        assertLayoutContains(layout, *ids)
        ids.forEach { assertTouchTargetAtLeast(layout, it, 48) }
    }

    private fun assertAttribute(layoutName: String, id: String, name: String, expected: String) {
        val element = findElement(File(resDirectory, "layout/$layoutName"), id)
        assertEquals("$layoutName $id must preserve $name", expected, attribute(element, name))
    }

    private fun assertRowMargin(layoutName: String, title: String, expected: String) {
        val titleView = findTextElement(layoutName, title)
        val row = semanticRowAncestor(titleView)
            ?: error("$layoutName $title has no semantic row ancestor")
        assertEquals("$layoutName $title must preserve its row margin", expected, attribute(row, "layout_marginBottom"))
    }

    private fun assertSegmentedControlHeights(layoutName: String, expected: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        val segmentedControls = elements(parseXml(layout).getElementsByTagName("LinearLayout"))
            .filter { it.getAttribute("style") == "@style/Widget.BL.Settings.SegmentedControl" }
        assertTrue("$layoutName must contain a segmented control", segmentedControls.isNotEmpty())
        segmentedControls.forEach { control ->
            assertEquals("$layoutName segmented control must preserve height", expected, attribute(control, "layout_height"))
        }
    }

    private fun assertTextAttribute(layoutName: String, text: String, name: String, expected: String) {
        assertEquals("$layoutName $text must preserve $name", expected, attribute(findTextElement(layoutName, text), name))
    }

    private fun assertTouchTargetAtLeast(layout: File, id: String, minimumDp: Int) {
        val target = findElement(layout, id)
        val width = resolvedSize(target, "layout_width", "minWidth")
        val height = resolvedSize(target, "layout_height", "minHeight")
        assertTrue(
            "${layout.name} $id must be at least ${minimumDp}dp wide (was $width)",
            width != null && width >= minimumDp
        )
        assertTrue(
            "${layout.name} $id must be at least ${minimumDp}dp high (was $height)",
            height != null && height >= minimumDp
        )
    }

    private fun resolvedSize(element: Element, layoutAttribute: String, minAttribute: String): Int? {
        return listOfNotNull(
            resolveDimension(attribute(element, layoutAttribute), element.parentNode as? Element, layoutAttribute),
            resolveDimension(attribute(element, minAttribute), null, layoutAttribute)
        ).maxOrNull()
    }

    private fun resolveDimension(value: String?, parent: Element?, layoutAttribute: String): Int? = when {
        value == null -> null
        value.endsWith("dp") -> value.removeSuffix("dp").toIntOrNull()
        value.startsWith("@dimen/") -> dimenValue(value.removePrefix("@dimen/"))
        value == "match_parent" && parent != null -> resolvedSize(parent, layoutAttribute, minAttributeFor(layoutAttribute))
        else -> null
    }

    private fun attribute(element: Element, name: String): String? {
        element.getAttributeNS(ANDROID_NAMESPACE, name).takeIf { it.isNotBlank() }?.let { return it }
        val style = element.getAttribute("style").removePrefix("@style/").takeIf { it.isNotBlank() } ?: return null
        return styleItem(style, "android:$name")
    }

    private fun findElement(layout: File, id: String): Element {
        return elements(parseXml(layout).getElementsByTagName("*")).singleOrNull {
            it.getAttribute(ANDROID_ID) == "@+id/$id"
        } ?: error("${layout.name} is missing $id")
    }

    private fun findTextElement(layoutName: String, text: String): Element {
        val layout = File(resDirectory, "layout/$layoutName")
        return elements(parseXml(layout).getElementsByTagName("*")).singleOrNull {
            it.getAttributeNS(ANDROID_NAMESPACE, "text") == text
        } ?: error("$layoutName is missing row title $text")
    }

    private fun semanticRowAncestor(element: Element): Element? {
        var current = element.parentNode as? Element
        while (current != null) {
            if (
                attribute(current, "orientation") == "horizontal" &&
                attribute(current, "background") == "@drawable/bg_toggle_container"
            ) {
                return current
            }
            current = current.parentNode as? Element
        }
        return null
    }

    private fun styleItem(styleName: String, itemName: String): String? {
        return styleItem(styleName, itemName, mutableSetOf())
    }

    private fun styleItem(styleName: String, itemName: String, visited: MutableSet<String>): String? {
        val normalizedStyleName = styleName.removePrefix("@style/")
        if (!visited.add(normalizedStyleName)) return null
        val style = valuesFiles().asSequence()
            .flatMap { elements(parseXml(it).getElementsByTagName("style")).asSequence() }
            .filterIsInstance<Element>()
            .firstOrNull { it.getAttribute("name") == normalizedStyleName }
            ?: return null
        elements(style.getElementsByTagName("item")).asSequence()
            .filterIsInstance<Element>()
            .firstOrNull { it.getAttribute("name") == itemName }
            ?.textContent
            ?.trim()
            ?.let { return it }

        val parent = when {
            style.hasAttribute("parent") -> style.getAttribute("parent").trim().removePrefix("@style/")
                .takeIf { it.isNotEmpty() }
            '.' in normalizedStyleName -> normalizedStyleName.substringBeforeLast('.')
            else -> null
        }
        return parent?.let { styleItem(it, itemName, visited) }
    }

    private fun dimenValue(name: String): Int? = valuesFiles().asSequence()
        .flatMap { elements(parseXml(it).getElementsByTagName("dimen")).asSequence() }
        .filterIsInstance<Element>()
        .firstOrNull { it.getAttribute("name") == name }
        ?.textContent
        ?.trim()
        ?.removeSuffix("dp")
        ?.toIntOrNull()

    private fun valuesFiles(): List<File> = File(resDirectory, "values")
        .listFiles { file -> file.extension == "xml" }
        .orEmpty()
        .sortedBy { it.name }

    private fun parseXml(file: File) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(file)

    private fun elements(nodes: NodeList): List<Element> = (0 until nodes.length)
        .mapNotNull { nodes.item(it) as? Element }

    private fun minAttributeFor(layoutAttribute: String) = when (layoutAttribute) {
        "layout_width" -> "minWidth"
        "layout_height" -> "minHeight"
        else -> error("Unsupported layout attribute: $layoutAttribute")
    }

    private fun assertLayoutContains(layout: File, vararg ids: String) {
        val layoutIds = elements(parseXml(layout).getElementsByTagName("*"))
            .map { it.getAttribute(ANDROID_ID) }
        ids.forEach { id ->
            assertTrue("${layout.name} is missing $id", "@+id/$id" in layoutIds)
        }
    }

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
        const val ANDROID_ID = "android:id"
    }
}
