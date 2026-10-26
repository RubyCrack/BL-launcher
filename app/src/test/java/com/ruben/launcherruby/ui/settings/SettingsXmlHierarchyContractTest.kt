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
    fun advancedActionsKeepBindingsTypographyAndSafeHeights() {
        val pages = mapOf(
            "status" to listOf("btnShowDiagnosticAlerts"),
            "telemetry" to listOf("btnOpenTorque", "btnTelemetryAuto", "btnTelemetryAutoAi", "btnTelemetryIcar", "btnTelemetryTorque"),
            "logs" to listOf("switchAutoStartCanLog", "btnStartCanLog", "btnStopCanLog", "btnStartCombinedLog",
                "btnChooseCanLogFolder", "btnDefaultCanLogFolder", "btnCaptureOemLogcat"),
            "diagnostics" to listOf("btnTestMap", "btnApplyRadioMode", "btnExportDiagnostics", "btnPreviewPhoneCard"),
            "android_tweaks" to listOf("btnOpenAndroidSettings", "btnPreviousTweak", "btnUnavailableTweak",
                "btnCompleteTweak", "btnRestartTweaks", "btnShowRestoreTweaks")
        )
        for ((tab, ids) in pages) {
            val name = "tab_advanced_$tab.xml"
            assertTouchTargetHeights(name, *ids.toTypedArray())
            for (id in ids) {
                assertAttribute(name, id, "fontFamily", "@font/inter")
                assertAttribute(name, id, "includeFontPadding", "false")
            }
        }
    }

    @Test
    fun systemAndAdvancedPagesUseCanonicalHeadersAndResourceText() {
        val strings = elements(parseXml(File(resDirectory, "values/strings.xml")).getElementsByTagName("string"))
            .associate { it.getAttribute("name") to it.textContent }
        for ((layoutName, prefix) in mapOf(
            "tab_general_about" to "settings_system_info", "tab_general_update" to "settings_update",
            "tab_general_permisos" to "settings_permissions", "tab_general_radio" to "settings_radio",
            "tab_general_exit" to "settings_system_commands", "tab_advanced_status" to "settings_advanced_status",
            "tab_advanced_telemetry" to "settings_telemetry", "tab_advanced_logs" to "settings_logs",
            "tab_advanced_diagnostics" to "settings_diagnostics", "tab_advanced_android_tweaks" to "settings_android_tweaks"
        )) {
            val layout = File(resDirectory, "layout/$layoutName.xml")
            val views = elements(parseXml(layout).getElementsByTagName("*"))
            val title = views.first { it.tagName == "TextView" }
            val help = title.nextSibling.let { sibling ->
                generateSequence(sibling) { it.nextSibling }.filterIsInstance<Element>().first()
            }
            assertEquals("@style/Text.BL.Settings.PageTitle", title.getAttribute("style"))
            assertEquals("@style/Text.BL.Settings.Help", help.getAttribute("style"))
            assertEquals("@string/${prefix}_title", attribute(title, "text"))
            assertEquals("@string/${prefix}_help", attribute(help, "text"))
            for (view in listOf(title, help)) {
                assertEquals("@font/inter", attribute(view, "fontFamily"))
                assertEquals("false", attribute(view, "includeFontPadding"))
                assertFalse(view.hasAttributeNS(ANDROID_NAMESPACE, "textSize"))
                assertFalse(view.hasAttributeNS(ANDROID_NAMESPACE, "textColor"))
            }
            for (view in views) for (name in listOf("text", "hint", "contentDescription")) {
                val value = attribute(view, name) ?: continue
                assertTrue("${layout.name} literal $name: $value", value.startsWith("@string/") || value == "@null")
                if (value.startsWith("@string/")) {
                    assertTrue("Missing string $value", !strings[value.removePrefix("@string/")].isNullOrBlank())
                }
            }
        }
        assertControls("tab_general_radio.xml", "radioSettingsContainer", "txtNoRadioSettings")
        assertTouchTargetHeights("tab_general_permisos.xml", "btnUsageAccess", "btnUbicacion", "btnAudio",
            "btnNotificaciones", "btnImagenes", "btnBluetooth", "btnBattery", "btnOverlay",
            "btnGrantAllPermissions", "btnOpenNativeSettings")
    }

    @Test
    fun blockOneUsesCanonicalHeadersResourceTextAndSafeControls() {
        val strings = elements(parseXml(File(resDirectory, "values/strings.xml")).getElementsByTagName("string"))
            .associate { it.getAttribute("name") to it.textContent }
        for ((layoutName, prefix) in mapOf(
            "tab_appearance_theme_choices.xml" to "settings_theme_visual",
            "tab_connections_wifi.xml" to "settings_wifi",
            "tab_user_profile.xml" to "settings_user_profile"
        )) {
            val views = elements(parseXml(File(resDirectory, "layout/$layoutName")).getElementsByTagName("TextView"))
            val title = views[0]
            val help = views[1]
            assertEquals("@style/Text.BL.Settings.PageTitle", title.getAttribute("style"))
            assertEquals("@style/Text.BL.Settings.Help", help.getAttribute("style"))
            assertTrue(title.parentNode === help.parentNode)
            assertEquals("@string/${prefix}_title", attribute(title, "text"))
            assertEquals("@string/${prefix}_help", attribute(help, "text"))
            for (view in views) {
                assertEquals("$layoutName font", "@font/inter", attribute(view, "fontFamily"))
                assertEquals("$layoutName padding", "false", attribute(view, "includeFontPadding"))
            }
        }
        for (layoutName in listOf("tab_appearance_theme_choices.xml", "tab_connections_wifi.xml",
            "tab_user_profile.xml", "item_wifi_red.xml")) {
            val views = elements(parseXml(File(resDirectory, "layout/$layoutName")).getElementsByTagName("*"))
            for (view in views) for (name in listOf("text", "hint", "contentDescription")) {
                val value = attribute(view, name) ?: continue
                assertTrue("$layoutName literal $name: $value", value.startsWith("@string/") || value == "@null")
                if (value.startsWith("@string/")) {
                    assertTrue("Missing string: $value", !strings[value.removePrefix("@string/")].isNullOrBlank())
                }
            }
        }
        assertEffectiveControlHeights("tab_connections_wifi.xml", 56, "btnWifiOff", "btnWifiOn")
        assertEffectiveControlHeights("tab_user_profile.xml", 64,
            "btnSwitchProfile", "btnChooseProfile", "btnManageProfiles")
        val networkRow = parseXml(File(resDirectory, "layout/item_wifi_red.xml")).documentElement
        assertEquals(56, resolvedSize(networkRow, "layout_height", "minHeight"))
        for (id in listOf("txtWifiNombre", "txtWifiEstado")) {
            assertAttribute("item_wifi_red.xml", id, "fontFamily", "@font/inter")
            assertAttribute("item_wifi_red.xml", id, "includeFontPadding", "false")
        }
        val networkTitle = findTextElement("tab_connections_wifi.xml", "@string/settings_wifi_networks_title")
        assertEquals("@style/Text.BL.Settings.RowTitle", networkTitle.getAttribute("style"))
        assertEquals("match_parent", attribute(networkTitle, "layout_width"))
        assertEquals("0", attribute(networkTitle, "layout_weight"))
    }

    @Test
    fun diagnosticsResourceRowsKeepCompactLabelsAndSafeHeights() {
        val layout = File("src/main/res/layout/tab_advanced_diagnostics.xml")
        val rows = mapOf(
            "rowSystemMemoryValue" to "@string/settings_diagnostics_system_memory",
            "rowLauncherMemoryValue" to "@string/settings_diagnostics_launcher_memory",
            "rowLauncherCpuValue" to "@string/settings_diagnostics_app_cpu",
            "rowExternalAppsValue" to "@string/settings_diagnostics_visible_apps",
            "rowRenderLoadValue" to "@string/settings_diagnostics_render_load"
        )

        assertLayoutContains(layout, *rows.keys.toTypedArray())
        rows.forEach { (id, label) ->
            val row = semanticRowAncestor(findElement(layout, id))
                ?: error("tab_advanced_diagnostics.xml $id has no semantic row")
            assertEquals("$label must remain the row label", label, attribute(findTextElement(layout.name, label), "text"))
            val expectedHeight = if (id == "rowExternalAppsValue") 96 else 64
            assertEquals("$id must preserve its safe row height", expectedHeight, resolvedSize(row, "layout_height", "minHeight"))
        }

        assertIdsAppearInOrder(
            layout.name,
            "rowLauncherCpuValue",
            "rowExternalAppsValue",
            "rowRenderLoadValue"
        )

        val externalAppsValue = findElement(layout, "rowExternalAppsValue")
        val externalAppsRow = semanticRowAncestor(externalAppsValue)
            ?: error("tab_advanced_diagnostics.xml rowExternalAppsValue has no semantic row")
        assertEquals("@drawable/bg_toggle_container", attribute(externalAppsRow, "background"))
        assertEquals("false", attribute(externalAppsRow, "clickable"))
        assertEquals("16dp", attribute(externalAppsRow, "paddingHorizontal"))
        assertEquals("12dp", attribute(externalAppsRow, "paddingVertical"))
        assertEquals("420dp", attribute(externalAppsValue, "maxWidth"))
        assertEquals("14sp", attribute(externalAppsValue, "textSize"))
        assertEquals("@font/inter", attribute(externalAppsValue, "fontFamily"))
        assertEquals("bold", attribute(externalAppsValue, "textStyle"))
        assertEquals("end", attribute(externalAppsValue, "gravity"))
        assertEquals("false", attribute(externalAppsValue, "singleLine"))
    }

    @Test
    fun functionsUseCanonicalFeatureLayoutNames() {
        assertTrue(File("src/main/res/layout/tab_features_general.xml").isFile)
        assertTrue(File("src/main/res/layout/tab_display_unit.xml").isFile)
        assertFalse(File("src/main/res/layout/tab_feautres_general.xml").exists())
        assertFalse(File("src/main/res/layout/tab_feautres_driver.xml").exists())
        assertTrue(functionsSource.contains("R.layout.tab_features_general"))
        assertTrue(functionsSource.contains("R.layout.tab_display_unit"))
        assertFalse(File("src/main/res/layout/tab_features_driver.xml").exists())
    }

    @Test
    fun canonicalFeatureLayoutsKeepTheirBindingIds() {
        assertLayoutContains(
            File("src/main/res/layout/tab_features_general.xml"),
            "btnWidgetOff",
            "btnWidgetOn",
            "btnSeleccionarNavApp"
        )
        assertLayoutContains(File("src/main/res/layout/tab_display_unit.xml"), "btnKm", "btnMile")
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
        assertResponsiveDisplayControls("tab_features_general.xml", "btnWidgetOff", "btnWidgetOn")
        assertTouchTargets(
            "tab_features_general.xml",
            "btnSeleccionarNavApp", "btnSeleccionarPhoneApp", "btnSeleccionarSearchApp"
        )

        assertControls(
            "tab_general_about.xml",
            "rowDeviceNameValue", "rowAndroidValue", "rowSoftwareValue",
            "rowAppErrors", "rowAppErrorsValue"
        )
        assertTouchTargets("tab_general_about.xml", "rowAppErrors")

        assertControls(
            "tab_general_update.xml", "txtVersionInstalada", "btnCheckUpdate",
            "btnUpdateStableChannel", "btnUpdateBetaChannel", "txtUpdateChannelHint",
            "txtUpdateStatus", "txtUpdateReleaseHeader", "txtUpdateNotes", "btnUpdateAction"
        )
        assertTouchTargets("tab_general_update.xml", "btnCheckUpdate", "btnUpdateAction")
        assertTouchTargetHeights("tab_general_update.xml", "btnUpdateStableChannel", "btnUpdateBetaChannel")
        assertAttribute("tab_general_update.xml", "btnUpdateStableChannel", "minWidth", "48dp")
        assertAttribute("tab_general_update.xml", "btnUpdateBetaChannel", "minWidth", "48dp")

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
    fun functionsAndGeneralTabsPreserveVisualSemantics() {
        assertEffectiveControlHeights("tab_features_general.xml", 64, "btnWidgetOff", "btnWidgetOn")
        listOf(
            "tab_features_general.xml" to "Mostrar Widget de Android",
            "tab_features_general.xml" to "App de Navegación",
            "tab_features_general.xml" to "App de Teléfono",
            "tab_features_general.xml" to "App de Búsqueda"
        ).forEach { (layout, title) -> assertTextAttribute(layout, title, "includeFontPadding", "false") }
        mapOf(
            "tab_features_general.xml" to listOf("btnWidgetOff", "btnWidgetOn")
        ).forEach { (layout, ids) ->
            ids.forEach { assertAttribute(layout, it, "includeFontPadding", "false") }
        }

        listOf("@string/settings_system_device", "@string/settings_system_model", "@string/settings_system_firmware", "@string/settings_system_android", "@string/settings_system_app_version", "@string/settings_system_app_errors")
            .forEach { assertRowMargin("tab_general_about.xml", it, "12dp") }
        listOf("@string/settings_system_unused_apps", "@string/settings_system_android_settings", "@string/settings_system_exit", "@string/settings_system_reboot", "@string/settings_system_reset")
            .forEach { assertRowMargin("tab_general_exit.xml", it, "12dp") }
        assertAttribute("tab_general_exit.xml", "btnReset", "tag", "settings_danger_text")
        listOf("@string/settings_permission_usage_access", "@string/settings_permission_location", "@string/settings_permission_audio", "@string/settings_permission_notifications", "@string/settings_permission_images", "@string/settings_permission_bluetooth", "@string/settings_permission_battery", "@string/settings_permission_overlay")
            .forEach { assertRowMargin("tab_general_permisos.xml", it, "12dp") }
        assertRowMargin("tab_general_update.xml", "@string/settings_update_installed_placeholder", "16dp")

        listOf(
            "btnUsageAccess", "btnUbicacion", "btnAudio", "btnNotificaciones",
            "btnImagenes", "btnBluetooth", "btnBattery", "btnOverlay"
        ).forEach { assertAttribute("tab_general_permisos.xml", it, "background", "@drawable/bg_action_btn") }
        assertAttribute("tab_general_update.xml", "btnCheckUpdate", "background", "@drawable/bg_action_btn")
        listOf("btnGrantAllPermissions", "btnOpenNativeSettings").forEach {
            assertAttribute("tab_general_permisos.xml", it, "layout_width", "0dp")
            assertAttribute("tab_general_permisos.xml", it, "layout_weight", "1")
        }
        assertTouchTargetHeights("tab_general_permisos.xml", "btnGrantAllPermissions", "btnOpenNativeSettings")
    }

    @Test
    fun permissionBulkActionsKeepTheirSharedHorizontalContainer() {
        assertPublicIdsShareParentWithOrientation(
            "tab_general_permisos.xml",
            "btnGrantAllPermissions",
            "btnOpenNativeSettings",
            "horizontal"
        )
    }

    @Test
    fun displayControlsKeepIdsAndSafeTouchTargets() {
        assertResponsiveDisplayControls(
            "tab_display_brightness.xml",
            "btnBrilloManual", "btnBrilloAuto"
        )
        assertTouchTargetHeights("tab_display_brightness.xml", "seekBrillo")
        assertResponsiveDisplayControls(
            "tab_display_darkmode.xml",
            "btnLight", "btnDark", "btnAuto"
        )
        assertResponsiveDisplayControls("tab_display_screen.xml", "btnScreenOff", "btnScreenOn")
        assertResponsiveDisplayControls("tab_appearance_motion.xml",
            "btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom")
        assertDisplayControls(
            "tab_appearance_motion.xml",
            "infoMotionPresets", "infoMotionTouch", "infoMotionTransitions", "infoMotionAmbient",
            "infoMotionCanvas", "infoMotionMap",
            "switchMotionTouch", "switchMotionTransitions", "switchMotionAmbient",
            "switchMotionCanvas", "switchMotionMap", "switchReduceMotionDriving"
        )
        assertResponsiveDisplayControls(
            "tab_display_led.xml",
            "btnLedDynamic", "btnLedStatic"
        )
        assertTouchTargetHeights("tab_display_led.xml", "seekLedR", "seekLedG", "seekLedB")
        assertResponsiveDisplayControls(
            "tab_display_noche.xml",
            "btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff"
        )
        assertTouchTargetHeights("tab_display_noche.xml", "seekNocheInicio", "seekNocheFin")
        assertResponsiveDisplayControls(
            "tab_display_unit.xml",
            "btn12h", "btn24h", "btnKm", "btnMile", "btnCelsius", "btnFahrenheit"
        )
    }

    @Test
    fun appearanceModeScreenAndMotionPagesInflateOnlyTheirOwnRows() {
        val pages = mapOf(
            "tab_display_darkmode.xml" to ("Modo claro y oscuro" to listOf("rowAppearanceMode")),
            "tab_display_screen.xml" to ("Pantalla encendida" to listOf("rowKeepScreenOn")),
            "tab_appearance_motion.xml" to (
                "Efectos y movimiento" to listOf("rowMotionPresets", "layoutMotionCustom", "rowReduceMotionDriving")
            )
        )
        val allRows = pages.values.flatMap { it.second }
        pages.forEach { (layoutName, page) ->
            val (title, rows) = page
            assertAttribute(layoutName, "txtAppearanceSectionTitle", "text", title)
            val ids = elements(parseXml(File(resDirectory, "layout/$layoutName")).getElementsByTagName("*"))
                .map { it.getAttribute(ANDROID_ID).removePrefix("@+id/") }
            allRows.forEach { id ->
                assertEquals("$layoutName must own only its controls: $id", id in rows, id in ids)
            }
        }
    }

    @Test
    fun displayRefactorPreservesVisualSemantics() {
        assertAttribute("tab_display_darkmode.xml", "btnLight", "background", "@drawable/bg_segment_item_left")
        assertAttribute("tab_display_darkmode.xml", "btnAuto", "background", "@drawable/bg_segment_item_right")
        assertAttribute("tab_appearance_motion.xml", "btnMotionOff", "background", "@drawable/bg_segment_item_left")
        assertAttribute("tab_appearance_motion.xml", "btnMotionCustom", "background", "@drawable/bg_segment_item_right")
        assertAttribute("tab_appearance_motion.xml", "infoMotionPresets", "alpha", "0.55")
        assertAttribute("tab_appearance_motion.xml", "infoMotionPresets", "layout_marginEnd", "6dp")
        listOf(
            "infoMotionTouch", "infoMotionTransitions", "infoMotionAmbient",
            "infoMotionCanvas", "infoMotionMap"
        ).forEach { id ->
            assertAttribute("tab_appearance_motion.xml", id, "layout_width", "@dimen/settings_info_touch_size")
            assertAttribute("tab_appearance_motion.xml", id, "layout_height", "@dimen/settings_info_touch_size")
            assertAttribute("tab_appearance_motion.xml", id, "padding", "13dp")
        }

        assertModeBlockMargin("tab_display_brightness.xml", "Modo de Brillo", "24dp")
        assertModeBlockMargin("tab_display_darkmode.xml", "Apariencia", "24dp")
        assertModeBlockMargin("tab_display_screen.xml", "Mantener Pantalla Encendida", "24dp")
        assertAttribute("tab_appearance_motion.xml", "rowMotionPresets", "layout_marginBottom", "12dp")
        assertRowMargin("tab_appearance_motion.xml", "Reducir al conducir", "12dp")
        assertModeBlockMargin("tab_display_noche.xml", "Modo Noche", "24dp")
        assertModeBlockMargin("tab_display_unit.xml", "Formato de Hora", "12dp")
        assertModeBlockMargin("tab_display_unit.xml", "Velocidad", "12dp")
        assertModeBlockMargin("tab_display_unit.xml", "Temperatura", "12dp")
        listOf(
            "tab_display_brightness.xml" to "Modo de Brillo",
            "tab_display_darkmode.xml" to "Apariencia",
            "tab_display_screen.xml" to "Mantener Pantalla Encendida",
            "tab_appearance_motion.xml" to "Movimiento y Animaciones",
            "tab_appearance_motion.xml" to "Reducir al conducir",
            "tab_display_led.xml" to "Modo LED",
            "tab_display_noche.xml" to "Modo Noche",
            "tab_display_unit.xml" to "Formato de Hora",
            "tab_display_unit.xml" to "Velocidad",
            "tab_display_unit.xml" to "Temperatura"
        ).forEach { (layout, title) -> assertTextAttribute(layout, title, "includeFontPadding", "false") }

        val segmentOptions = mapOf(
            "tab_display_brightness.xml" to listOf("btnBrilloManual", "btnBrilloAuto"),
            "tab_display_darkmode.xml" to listOf("btnLight", "btnDark", "btnAuto"),
            "tab_display_screen.xml" to listOf("btnScreenOff", "btnScreenOn"),
            "tab_appearance_motion.xml" to listOf(
                "btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom"
            ),
            "tab_display_led.xml" to listOf("btnLedDynamic", "btnLedStatic"),
            "tab_display_noche.xml" to listOf("btnNocheAuto", "btnNocheGps", "btnNocheOn", "btnNocheOff"),
            "tab_display_unit.xml" to listOf("btn12h", "btn24h", "btnKm", "btnMile", "btnCelsius", "btnFahrenheit")
        )
        segmentOptions.forEach { (layout, ids) ->
            ids.forEach { assertAttribute(layout, it, "includeFontPadding", "false") }
        }
        listOf("btnMotionOff", "btnMotionLow", "btnMotionMedium", "btnMotionHigh", "btnMotionCustom")
            .forEach { assertAttribute("tab_appearance_motion.xml", it, "textSize", "14sp") }
        listOf(
            "tab_display_brightness.xml",
            "tab_display_darkmode.xml",
            "tab_display_screen.xml",
            "tab_appearance_motion.xml",
            "tab_display_led.xml",
            "tab_display_noche.xml",
            "tab_display_unit.xml"
        ).forEach {
            assertSegmentedControlHeights(it, "64dp")
        }
    }

    @Test
    fun displayPagesSharePageTitleStyleAndScreenPaddingWithoutDirectFontPaddingOverride() {
        assertEquals("wrap_content", styleItem("Text.BL.Settings.PageTitle", "android:layout_width"))
        assertEquals("wrap_content", styleItem("Text.BL.Settings.PageTitle", "android:layout_height"))
        assertEquals("@font/inter", styleItem("Text.BL.Settings.PageTitle", "android:fontFamily"))
        assertEquals("#FFFFFF", styleItem("Text.BL.Settings.PageTitle", "android:textColor"))
        assertEquals("22sp", styleItem("Text.BL.Settings.PageTitle", "android:textSize"))
        assertEquals("bold", styleItem("Text.BL.Settings.PageTitle", "android:textStyle"))
        assertEquals("false", styleItem("Text.BL.Settings.PageTitle", "android:includeFontPadding"))
        assertEquals("24dp", styleItem("Text.BL.Settings.PageTitle", "android:layout_marginBottom"))

        listOf(
            "tab_display_brightness.xml",
            "tab_display_darkmode.xml",
            "tab_display_screen.xml",
            "tab_appearance_motion.xml",
            "tab_display_led.xml",
            "tab_display_noche.xml",
            "tab_display_unit.xml"
        ).forEach { layoutName ->
            val layoutFile = File(resDirectory, "layout/$layoutName")
            val source = layoutFile.readText()
            val content = elements(parseXml(layoutFile).documentElement.getElementsByTagName("LinearLayout")).first()
            val pageTitle = elements(content.getElementsByTagName("TextView")).first()

            assertEquals("20dp", attribute(content, "paddingStart"))
            assertEquals("20dp", attribute(content, "paddingEnd"))
            assertEquals("16dp", attribute(content, "paddingTop"))
            assertEquals("28dp", attribute(content, "paddingBottom"))
            assertEquals("@style/Text.BL.Settings.PageTitle", pageTitle.getAttribute("style"))
            assertFalse(source.contains("android:padding=\"16dp\""))
            assertFalse(source.contains("android:includeFontPadding=\"true\""))
        }
    }

    @Test
    fun permissionBulkButtonsLeaveBackgroundTintToTheStyler() {
        listOf("btnGrantAllPermissions", "btnOpenNativeSettings").forEach { id ->
            val button = findElement(File(resDirectory, "layout/tab_general_permisos.xml"), id)
            assertFalse(
                "tab_general_permisos.xml $id must not hardcode backgroundTint",
                button.hasAttributeNS(ANDROID_NAMESPACE, "backgroundTint")
            )
        }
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

    private fun assertResponsiveDisplayControls(layoutName: String, vararg ids: String) {
        val layout = File(resDirectory, "layout/$layoutName")
        assertLayoutContains(layout, *ids)
        ids.forEach { id ->
            val control = findElement(layout, id)
            assertEquals("0dp", attribute(control, "layout_width"))
            assertEquals("1", attribute(control, "layout_weight"))
            assertEquals(48, resolveDimension(attribute(control, "minWidth")))
            assertEquals(64, resolvedSize(control, "layout_height", "minHeight"))
        }
        // Actual widths are verified at 540dp with normal/large text by SettingsSectionAuditTest.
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

    private fun assertPublicIdsShareParentWithOrientation(
        layoutName: String,
        firstId: String,
        secondId: String,
        expectedOrientation: String
    ) {
        val layout = File(resDirectory, "layout/$layoutName")
        val root = parseXml(layout).documentElement
        val first = findElement(root, firstId)
        val second = findElement(root, secondId)
        assertTrue("$layoutName $firstId and $secondId must share a parent", first.parentNode === second.parentNode)
        val parent = first.parentNode as? Element
            ?: throw AssertionError("$layoutName $firstId parent must be an XML element")
        assertEquals(
            "$layoutName bulk-action parent must preserve its orientation",
            expectedOrientation,
            attribute(parent, "orientation")
        )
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

    private fun assertModeBlockMargin(layoutName: String, title: String, expected: String) {
        val block = findTextElement(layoutName, title).parentNode as Element
        assertEquals("@style/Widget.BL.Settings.Row", block.getAttribute("style"))
        assertEquals("vertical", attribute(block, "orientation"))
        assertEquals(expected, attribute(block, "layout_marginBottom"))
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

    @Test
    fun horizontalSectionTabsUseLocalizedStringsAndContentDescriptions() {
        val strings = elements(parseXml(File(resDirectory, "values/strings.xml")).getElementsByTagName("string"))
            .associate { it.getAttribute("name") to it.textContent }

        val sectionLayouts = listOf(
            "section_appearance.xml",
            "section_functions.xml",
            "section_connections.xml",
            "section_system.xml",
            "section_advanced.xml"
        )

        for (layoutName in sectionLayouts) {
            val file = File(resDirectory, "layout/$layoutName")
            val views = elements(parseXml(file).getElementsByTagName("TextView"))
            for (view in views) {
                val text = attribute(view, "text") ?: continue
                assertTrue("$layoutName text must be a localized string: $text", text.startsWith("@string/section_tab_"))
                val key = text.removePrefix("@string/")
                assertTrue("Missing string for key: $key", strings.containsKey(key))

                val desc = attribute(view, "contentDescription")
                assertTrue(
                    "$layoutName TextView must have contentDescription: ${view.getAttribute(ANDROID_ID)}",
                    desc != null && desc.startsWith("@string/section_tab_")
                )
            }
        }
    }

    @Test
    fun interactiveSwitchesHaveAccessibilityLabelsAndDescriptions() {
        val switchesWithLabels = listOf(
            Triple("tab_features_automation.xml", "switchAutoLaunchApps", "txtAutoStartTitle"),
            Triple("tab_features_automation.xml", "switchThermalWatchdog", "txtThermalWatchdogTitle"),
            Triple("tab_appearance_dashboard_effects.xml", "switchNeonGlow", "txtNeonGlowTitle"),
            Triple("tab_appearance_dashboard_effects.xml", "switchMetalGlow", "txtMetalGlowTitle"),
            Triple("tab_appearance_dashboard_effects.xml", "switchThermalGlow", "txtThermalGlowTitle")
        )

        for ((layoutName, switchId, labelId) in switchesWithLabels) {
            val file = File(resDirectory, "layout/$layoutName")
            val switchEl = findElement(file, switchId)
            val desc = attribute(switchEl, "contentDescription")
            val labelFor = attribute(switchEl, "labelFor")

            assertTrue("$layoutName $switchId must have contentDescription", !desc.isNullOrBlank() && desc.startsWith("@string/"))
            assertEquals("$layoutName $switchId labelFor must point to @id/$labelId", "@id/$labelId", labelFor)
        }
    }

    private companion object {
        const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
        const val ANDROID_ID = "android:id"
    }
}
