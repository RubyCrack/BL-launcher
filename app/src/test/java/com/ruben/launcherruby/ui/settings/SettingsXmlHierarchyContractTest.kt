package com.ruben.launcherruby.ui.settings

import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.ceil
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
    fun functionsAndGeneralTabsKeepControllerOwnedViewsAndSafeTouchTargets() {
        assertControls(
            "tab_features_general.xml",
            "btnWidgetOff", "btnWidgetOn",
            "imgNavApp", "txtNavAppSeleccionada", "btnSeleccionarNavApp",
            "imgPhoneApp", "txtPhoneAppSeleccionada", "btnSeleccionarPhoneApp",
            "imgSearchApp", "txtSearchAppSeleccionada", "btnSeleccionarSearchApp"
        )
        assertIdsAppearInOrder(
            "tab_features_general.xml",
            "imgNavApp", "txtNavAppSeleccionada", "btnSeleccionarNavApp",
            "imgPhoneApp", "txtPhoneAppSeleccionada", "btnSeleccionarPhoneApp",
            "imgSearchApp", "txtSearchAppSeleccionada", "btnSeleccionarSearchApp"
        )
        assertTouchTargets(
            "tab_features_general.xml",
            "btnWidgetOff", "btnWidgetOn",
            "btnSeleccionarNavApp", "btnSeleccionarPhoneApp", "btnSeleccionarSearchApp"
        )

        assertControls("tab_features_driver.xml", "btnDriverOff", "btnDriverOn")
        assertIdsAppearInOrder("tab_features_driver.xml", "btnDriverOff", "btnDriverOn")
        assertTouchTargets("tab_features_driver.xml", "btnDriverOff", "btnDriverOn")

        assertControls(
            "tab_general_about.xml",
            "rowDeviceNameValue", "rowAndroidValue", "rowSoftwareValue",
            "rowAppErrors", "rowAppErrorsValue"
        )
        assertTouchTargets("tab_general_about.xml", "rowAppErrors")

        assertControls("tab_general_update.xml", "txtVersionInstalada", "btnCheckUpdate")
        assertTouchTargets("tab_general_update.xml", "btnCheckUpdate")

        assertControls(
            "tab_general_exit.xml",
            "rowMemoryInactivity", "memoryInactivityValue", "btnAndroidSettings", "btnExit", "btnReboot", "btnReset"
        )
        assertIdsAppearInOrder(
            "tab_general_exit.xml",
            "rowMemoryInactivity", "btnAndroidSettings", "btnExit", "btnReboot", "btnReset"
        )
        assertTouchTargets(
            "tab_general_exit.xml",
            "rowMemoryInactivity", "btnAndroidSettings", "btnExit", "btnReboot", "btnReset"
        )

        assertControls(
            "tab_general_permisos.xml",
            "rowUsageAccess", "estadoUsageAccess", "btnUsageAccess",
            "rowUbicacion", "estadoUbicacion", "btnUbicacion",
            "rowAudio", "estadoAudio", "btnAudio",
            "rowNotificaciones", "estadoNotificaciones", "btnNotificaciones",
            "rowImagenes", "estadoImagenes", "btnImagenes",
            "rowBluetooth", "estadoBluetooth", "btnBluetooth",
            "rowBattery", "estadoBattery", "btnBattery",
            "rowOverlay", "estadoOverlay", "btnOverlay",
            "btnGrantAllPermissions", "btnOpenNativeSettings"
        )
        assertIdsAppearInOrder(
            "tab_general_permisos.xml",
            "rowUsageAccess", "rowUbicacion", "rowAudio", "rowNotificaciones", "rowImagenes",
            "rowBluetooth", "rowBattery", "rowOverlay", "btnGrantAllPermissions", "btnOpenNativeSettings"
        )
        assertTouchTargets(
            "tab_general_permisos.xml",
            "rowUsageAccess", "btnUsageAccess", "rowUbicacion", "btnUbicacion", "rowAudio", "btnAudio",
            "rowNotificaciones", "btnNotificaciones", "rowImagenes", "btnImagenes", "rowBluetooth", "btnBluetooth",
            "rowBattery", "btnBattery", "rowOverlay", "btnOverlay"
        )
    }

    @Test
    fun bulkPermissionActionsFitTheMinimumSupportedSettingsWidth() {
        assertWeightedPairFitsSupportedSettingsWidth(
            "tab_general_permisos.xml",
            "btnGrantAllPermissions",
            "btnOpenNativeSettings"
        )
    }

    @Test
    fun functionsAndGeneralTabsPreserveVisualSemantics() {
        assertEffectiveControlHeights("tab_features_general.xml", 50, "btnWidgetOff", "btnWidgetOn")
        assertEffectiveControlHeights("tab_features_driver.xml", 50, "btnDriverOff", "btnDriverOn")
        listOf(
            "tab_features_general.xml" to "Mostrar Widget de Android",
            "tab_features_general.xml" to "App de Navegación",
            "tab_features_general.xml" to "App de Teléfono",
            "tab_features_general.xml" to "App de Búsqueda",
            "tab_features_driver.xml" to "Asistente de Conductor"
        ).forEach { (layout, title) -> assertTextAttribute(layout, title, "includeFontPadding", "true") }
        mapOf(
            "tab_features_general.xml" to listOf("btnWidgetOff", "btnWidgetOn"),
            "tab_features_driver.xml" to listOf("btnDriverOff", "btnDriverOn")
        ).forEach { (layout, ids) ->
            ids.forEach { assertAttribute(layout, it, "includeFontPadding", "true") }
        }

        listOf("Dispositivo", "Modelo", "Firmware", "Android", "Versión de la app", "Errores de la app")
            .forEach { assertRowMargin("tab_general_about.xml", it, "12dp") }
        listOf("Aplicaciones sin usar", "Ajustes de Android", "Salir del launcher", "Reiniciar dispositivo", "Restablecer ajustes")
            .forEach { assertRowMargin("tab_general_exit.xml", it, "12dp") }
        listOf("Acceso de uso", "Ubicación", "🎙️ Micrófono", "🔔 Notificaciones", "🖼️ Imágenes")
            .forEach { assertRowMargin("tab_general_permisos.xml", it, "12dp") }
        listOf("Bluetooth", "Batería", "Superposición")
            .forEach { assertRowMargin("tab_general_permisos.xml", it, "16dp") }
        assertRowMargin("tab_general_update.xml", "Versión instalada: —", "12dp")

        listOf(
            "btnUsageAccess", "btnUbicacion", "btnAudio", "btnNotificaciones",
            "btnImagenes", "btnBluetooth", "btnBattery", "btnOverlay"
        ).forEach { assertAttribute("tab_general_permisos.xml", it, "background", "@drawable/bg_toggle_container") }
        assertAttribute("tab_general_update.xml", "btnCheckUpdate", "background", "@drawable/bg_toggle_container")
    }

    @Test
    fun displayControlsKeepIdsAndSafeTouchTargets() {
        assertDisplayControls(
            "tab_display_brightness.xml",
            "btnBrilloManual", "btnBrilloAuto"
        )
        assertTouchTargetHeights("tab_display_brightness.xml", "seekBrillo")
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
            "btnLedDynamic", "btnLedStatic"
        )
        assertTouchTargetHeights("tab_display_led.xml", "seekLedR", "seekLedG", "seekLedB")
        assertDisplayControls(
            "tab_display_noche.xml",
            "btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff"
        )
        assertTouchTargetHeights("tab_display_noche.xml", "seekNocheInicio", "seekNocheFin")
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
        listOf(
            "infoMotionTouch", "infoMotionTransitions", "infoMotionAmbient", "infoMotionGlow",
            "infoMotionFft", "infoMotionCanvas", "infoMotionMap"
        ).forEach { id ->
            assertAttribute("tab_display_darkmode.xml", id, "layout_width", "@dimen/settings_info_touch_size")
            assertAttribute("tab_display_darkmode.xml", id, "layout_height", "@dimen/settings_info_touch_size")
            assertAttribute("tab_display_darkmode.xml", id, "padding", "13dp")
        }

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

    @Test
    fun touchGeometryRejectsFixedAndConstrainedMatchParentSizes() {
        val fixture = Files.createTempDirectory("settings-touch-contract").toFile()
        val originalResDirectory = resDirectory
        try {
            File(fixture, "layout").mkdirs()
            File(fixture, "layout/touch_sizes.xml").writeText(
                """
                <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:orientation="vertical">
                    <View android:id="@+id/fixedTooSmall" android:layout_width="40dp" android:layout_height="40dp" android:minWidth="48dp" android:minHeight="48dp" />
                    <LinearLayout android:layout_width="50dp" android:layout_height="50dp">
                        <View android:id="@+id/matchParentSafe" android:layout_width="match_parent" android:layout_height="match_parent" android:minWidth="48dp" android:minHeight="48dp" />
                        <View android:id="@+id/wrapContentSafe" android:layout_width="wrap_content" android:layout_height="wrap_content" android:minWidth="48dp" android:minHeight="48dp" />
                    </LinearLayout>
                    <LinearLayout android:layout_width="40dp" android:layout_height="40dp">
                        <View android:id="@+id/matchParentTooSmall" android:layout_width="match_parent" android:layout_height="match_parent" android:minWidth="48dp" android:minHeight="48dp" />
                        <View android:id="@+id/wrapContentTooSmall" android:layout_width="wrap_content" android:layout_height="wrap_content" android:minWidth="48dp" android:minHeight="48dp" />
                    </LinearLayout>
                    <LinearLayout android:layout_width="80dp" android:layout_height="48dp" android:orientation="horizontal">
                        <View android:id="@+id/weightedZeroWidthTooSmall" android:layout_width="0dp" android:layout_height="48dp" android:layout_weight="1" android:minWidth="48dp" android:minHeight="48dp" />
                    </LinearLayout>
                    <LinearLayout android:layout_width="80dp" android:layout_height="48dp" android:orientation="horizontal">
                        <View android:id="@+id/weightedBaseTooSmall" android:layout_width="48dp" android:layout_height="48dp" android:layout_weight="1" android:minWidth="48dp" android:minHeight="48dp" />
                        <View android:id="@+id/weightedBaseSibling" android:layout_width="48dp" android:layout_height="48dp" android:layout_weight="1" android:minWidth="48dp" android:minHeight="48dp" />
                    </LinearLayout>
                </LinearLayout>
                """.trimIndent()
            )
            resDirectory = fixture
            val layout = File(resDirectory, "layout/touch_sizes.xml")

            assertTouchTargetAtLeast(layout, "matchParentSafe", 48)
            assertTouchTargetAtLeast(layout, "wrapContentSafe", 48)
            assertTouchTargetIsRejected(layout, "fixedTooSmall")
            assertTouchTargetIsRejected(layout, "matchParentTooSmall")
            assertTouchTargetIsRejected(layout, "wrapContentTooSmall")
            assertTouchTargetIsRejected(layout, "weightedZeroWidthTooSmall")
            assertTouchTargetIsRejected(layout, "weightedBaseTooSmall")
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

    private fun assertTouchTargetHeights(layoutName: String, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        assertLayoutContains(layout, *ids)
        ids.forEach { id ->
            val height = resolvedSize(findElement(layout, id), "layout_height", "minHeight")
            assertTrue(
                "${layout.name} $id must be at least 48dp high (was $height)",
                height != null && height >= 48
            )
        }
    }

    private fun assertControls(layoutName: String, vararg ids: String) {
        assertLayoutContains(File(resDirectory, "layout/$layoutName"), *ids)
    }

    private fun assertTouchTargets(layoutName: String, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        ids.forEach { assertTouchTargetAtLeast(layout, it, 48) }
    }

    private fun assertEffectiveControlHeights(layoutName: String, expectedDp: Int, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        ids.forEach { id ->
            val height = resolvedSize(findElement(layout, id), "layout_height", "minHeight")
            assertEquals("$layoutName $id must preserve its effective height", expectedDp, height)
        }
    }

    private fun assertWeightedPairFitsSupportedSettingsWidth(layoutName: String, firstId: String, secondId: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        val root = parseXml(layout).documentElement
        val first = findElement(root, firstId)
        val second = findElement(root, secondId)
        assertTrue("$layoutName bulk actions must share a row", first.parentNode === second.parentNode)
        val row = first.parentNode as Element
        assertEquals("$layoutName bulk row must stay horizontal", "horizontal", attribute(row, "orientation"))
        assertEquals("$layoutName bulk row must fill the tab width", "match_parent", attribute(row, "layout_width"))

        val tabContent = elements(root.childNodes).single { it.tagName == "LinearLayout" }
        val availableWidth = minimumSettingsSystemContentWidth() - horizontalPadding(tabContent)
        val actions = listOf(first, second).map { action ->
            val baseWidth = resolveDimension(attribute(action, "layout_width"))
                ?: error("$layoutName ${action.getAttribute(ANDROID_ID)} has no fixed width base")
            val weight = attribute(action, "layout_weight")?.toDoubleOrNull()
                ?: error("$layoutName ${action.getAttribute(ANDROID_ID)} has no layout weight")
            WeightedAction(baseWidth, weight, horizontalMargins(action))
        }
        val remainingWidth = availableWidth - actions.sumOf { it.baseWidth + it.margins }
        assertTrue("$layoutName supported Settings width must leave weighted space", remainingWidth >= 0)

        val totalWeight = actions.sumOf { it.weight }
        assertTrue("$layoutName bulk actions must have positive weights", totalWeight > 0)
        assertEquals("$layoutName bulk actions must retain equal weights", actions[0].weight, actions[1].weight, 0.0)
        val allocations = actions.map { action ->
            action.baseWidth + (remainingWidth * action.weight / totalWeight).toInt()
        }
        assertTrue("$layoutName bulk actions must split supported width evenly", allocations.maxOrNull()!! - allocations.minOrNull()!! <= 1)
        allocations.forEach { width ->
            assertTrue("$layoutName bulk action must be at least 48dp at the supported width (was $width)", width >= 48)
        }
    }

    private fun assertIdsAppearInOrder(layoutName: String, vararg ids: String) {
        val layoutIds = elements(parseXml(File(resDirectory, "layout/$layoutName")).getElementsByTagName("*"))
            .map { it.getAttribute(ANDROID_ID).removePrefix("@+id/") }
        val positions = ids.map { id ->
            layoutIds.indexOf(id).also { position ->
                assertTrue("$layoutName is missing $id", position >= 0)
            }
        }
        assertEquals("$layoutName must preserve its functional order", positions.sorted(), positions)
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

    private fun assertTouchTargetIsRejected(layout: File, id: String) {
        var rejected = false
        try {
            assertTouchTargetAtLeast(layout, id, 48)
        } catch (_: AssertionError) {
            rejected = true
        }
        assertTrue("${layout.name} $id must reject an unsafe target", rejected)
    }

    private fun resolvedSize(element: Element, layoutAttribute: String, minAttribute: String): Int? {
        val layoutValue = attribute(element, layoutAttribute)
        val minimum = resolveDimension(attribute(element, minAttribute))
        return when {
            weightControlsDimension(element, layoutAttribute) -> null
            layoutValue == "match_parent" -> {
                val parentSize = (element.parentNode as? Element)?.let {
                    resolvedSize(it, layoutAttribute, minAttribute)
                }
                parentSize ?: minimum
            }
            layoutValue == "wrap_content" || layoutValue == null -> {
                constrainedMinimum(element, layoutAttribute, minAttribute, minimum)
            }
            else -> resolveDimension(layoutValue)
        }
    }

    private fun minimumSettingsSystemContentWidth(): Int {
        val activityLayout = parseXml(File(resDirectory, "layout/activity_settings.xml"))
        val sidebar = findElement(activityLayout.documentElement, "sidebarContainer")
        val settingsContent = findElement(activityLayout.documentElement, "contenidoSettings")
        val sidebarWidth = ceil(
            MIN_SUPPORTED_SETTINGS_SCREEN_WIDTH_DP * appAttribute(sidebar, "layout_constraintWidth_percent")!!.toDouble()
        ).toInt()
        val contentWidth = MIN_SUPPORTED_SETTINGS_SCREEN_WIDTH_DP - sidebarWidth -
            (resolveDimension(attribute(sidebar, "layout_marginStart")) ?: 0) -
            2 * (resolveDimension(attribute(settingsContent, "layout_margin")) ?: 0)
        val systemRoot = parseXml(File(resDirectory, "layout/section_system.xml")).documentElement
        return contentWidth - horizontalPadding(systemRoot)
    }

    private fun horizontalPadding(element: Element): Int {
        val all = resolveDimension(attribute(element, "padding")) ?: 0
        val start = resolveDimension(attribute(element, "paddingStart")) ?: all
        val end = resolveDimension(attribute(element, "paddingEnd")) ?: all
        return start + end
    }

    private fun horizontalMargins(element: Element): Int {
        val all = resolveDimension(attribute(element, "layout_margin")) ?: 0
        val start = resolveDimension(attribute(element, "layout_marginStart")) ?: all
        val end = resolveDimension(attribute(element, "layout_marginEnd")) ?: all
        return start + end
    }

    private fun constrainedMinimum(
        element: Element,
        layoutAttribute: String,
        minAttribute: String,
        minimum: Int?
    ): Int? {
        val parentSize = (element.parentNode as? Element)?.let {
            resolvedSize(it, layoutAttribute, minAttribute)
        }
        return when {
            minimum == null -> null
            parentSize == null -> minimum
            else -> minOf(minimum, parentSize)
        }
    }

    private fun hasLayoutWeight(element: Element): Boolean = attribute(element, "layout_weight")
        ?.toFloatOrNull()
        ?.let { it > 0f }
        ?: false

    private fun weightControlsDimension(element: Element, layoutAttribute: String): Boolean {
        val parent = element.parentNode as? Element ?: return false
        return hasLayoutWeight(element) && when (attribute(parent, "orientation")) {
            "horizontal" -> layoutAttribute == "layout_width"
            "vertical" -> layoutAttribute == "layout_height"
            else -> false
        }
    }

    private fun resolveDimension(value: String?): Int? = when {
        value == null -> null
        value.endsWith("dp") -> value.removeSuffix("dp").toIntOrNull()
        value.startsWith("@dimen/") -> dimenValue(value.removePrefix("@dimen/"))
        else -> null
    }

    private fun attribute(element: Element, name: String): String? {
        element.getAttributeNS(ANDROID_NAMESPACE, name).takeIf { it.isNotBlank() }?.let { return it }
        val style = element.getAttribute("style").removePrefix("@style/").takeIf { it.isNotBlank() } ?: return null
        return styleItem(style, "android:$name")
    }

    private fun appAttribute(element: Element, name: String): String? =
        element.getAttributeNS(APP_NAMESPACE, name).takeIf { it.isNotBlank() }

    private fun findElement(layout: File, id: String): Element {
        return findElement(parseXml(layout).documentElement, id)
    }

    private fun findElement(root: Element, id: String): Element {
        return elements(root.ownerDocument.getElementsByTagName("*")).singleOrNull {
            it.getAttribute(ANDROID_ID) == "@+id/$id"
        } ?: error("${root.tagName} is missing $id")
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

    private fun assertLayoutContains(layout: File, vararg ids: String) {
        val layoutIds = elements(parseXml(layout).getElementsByTagName("*"))
            .map { it.getAttribute(ANDROID_ID) }
        ids.forEach { id ->
            assertTrue("${layout.name} is missing $id", "@+id/$id" in layoutIds)
        }
    }

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
        const val APP_NAMESPACE = "http://schemas.android.com/apk/res-auto"
        const val ANDROID_ID = "android:id"
        const val MIN_SUPPORTED_SETTINGS_SCREEN_WIDTH_DP = 1024
    }

    private data class WeightedAction(
        val baseWidth: Int,
        val weight: Double,
        val margins: Int
    )
}
