package com.ruben.launcherruby.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.NodeList

class SettingsXmlHierarchyContractTest {
    private val resDirectory = File("src/main/res")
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

    private fun assertDisplayControls(layoutName: String, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        assertLayoutContains(layout, *ids)
        ids.forEach { assertTouchTargetAtLeast(layout, it, 48) }
    }

    private fun assertTouchTargetAtLeast(layout: File, id: String, minimumDp: Int) {
        val target = elements(parseXml(layout).getElementsByTagName("*")).asSequence()
            .filterIsInstance<Element>()
            .singleOrNull { it.getAttribute(ANDROID_ID) == "@+id/$id" }

        requireNotNull(target) { "${layout.name} is missing $id" }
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

    private fun styleItem(styleName: String, itemName: String): String? {
        val style = valuesFiles().asSequence()
            .flatMap { elements(parseXml(it).getElementsByTagName("style")).asSequence() }
            .filterIsInstance<Element>()
            .firstOrNull { it.getAttribute("name") == styleName }
            ?: return null
        return elements(style.getElementsByTagName("item")).asSequence()
            .filterIsInstance<Element>()
            .firstOrNull { it.getAttribute("name") == itemName }
            ?.textContent
            ?.trim()
    }

    private fun dimenValue(name: String): Int? = valuesFiles().asSequence()
        .flatMap { elements(parseXml(it).getElementsByTagName("dimen")).asSequence() }
        .filterIsInstance<Element>()
        .firstOrNull { it.getAttribute("name") == name }
        ?.textContent
        ?.trim()
        ?.removeSuffix("dp")
        ?.toIntOrNull()

    private fun valuesFiles(): List<File> = resDirectory.listFiles()
        .orEmpty()
        .filter { it.isDirectory && it.name.startsWith("values") }
        .flatMap { it.listFiles { file -> file.extension == "xml" }.orEmpty().toList() }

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
