# Settings Information Architecture Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Reorganize Settings into six Spanish, task-oriented categories while preserving every preference and separating diagnostics into Avanzado.

**Architecture:** Add a pure navigation policy that owns canonical and legacy routes, then make `SettingsActivity` a route coordinator over the existing specialized controllers. Reuse the Music row styles across touched layouts, split the monolithic Health surface into focused advanced tabs, and keep all CAN, GPS, music and profile behavior unchanged.

**Tech Stack:** Kotlin, Android Views/XML, ViewBinding, SharedPreferences/ProfilePrefsManager, Kotlin coroutines/StateFlow, JUnit 4.

---

### Task 1: Canonical Settings routes

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsNavigationPolicy.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsNavigationPolicyTest.kt`

- [ ] **Step 1: Write failing route tests**

Cover the default route, every canonical section, representative legacy routes and unknown fallback:

```kotlin
@Test fun legacyGpsMovesToFunctionsLocation() {
    assertEquals(
        SettingsRoute(SettingsSection.FUNCTIONS, "location"),
        SettingsNavigationPolicy.restore("display", "gps")
    )
}

@Test fun legacyHealthMovesToAdvancedStatus() {
    assertEquals(
        SettingsRoute(SettingsSection.ADVANCED, "status"),
        SettingsNavigationPolicy.restore("general", "health")
    )
}

@Test fun unknownRouteFallsBackToAppearanceHome() {
    assertEquals(SettingsNavigationPolicy.DEFAULT, SettingsNavigationPolicy.restore("x", "y"))
}
```

- [ ] **Step 2: Run the focused tests and verify failure**

Run: `sh ./gradlew :app:testDebugUnitTest --tests '*SettingsNavigationPolicyTest'`

Expected: FAIL because the policy types do not exist.

- [ ] **Step 3: Implement the pure route policy**

Define `SettingsSection` values `appearance`, `functions`, `connections`, `user`, `system`, `advanced`; define `SettingsRoute`; validate canonical tabs; and translate old `theme`, `display`, `features`, `general`, `connections`, and `user` keys. Keep the mapping explicit:

```kotlin
object SettingsNavigationPolicy {
    val DEFAULT = SettingsRoute(SettingsSection.APPEARANCE, "home")

    fun restore(section: String?, tab: String?): SettingsRoute = when (section) {
        "display" -> when (tab) {
            "gps" -> SettingsRoute(SettingsSection.FUNCTIONS, "location")
            "unit" -> SettingsRoute(SettingsSection.FUNCTIONS, "driving")
            "led" -> SettingsRoute(SettingsSection.APPEARANCE, "lighting")
            "brightness", "noche" -> SettingsRoute(SettingsSection.APPEARANCE, "display")
            else -> SettingsRoute(SettingsSection.APPEARANCE, "theme")
        }
        "general" -> when (tab) {
            "health" -> SettingsRoute(SettingsSection.ADVANCED, "status")
            "radio" -> SettingsRoute(SettingsSection.CONNECTIONS, "radio")
            "update", "permisos", "exit" -> SettingsRoute(SettingsSection.SYSTEM, tab)
            else -> SettingsRoute(SettingsSection.SYSTEM, "about")
        }
        else -> canonicalOrLegacy(section, tab)
    }
}
```

- [ ] **Step 4: Run focused tests and verify pass**

Run: `sh ./gradlew :app:testDebugUnitTest --tests '*SettingsNavigationPolicyTest'`

Expected: PASS.

### Task 2: Spanish six-category shell

**Files:**
- Modify: `app/src/main/res/layout/activity_settings.xml`
- Create: `app/src/main/res/layout/section_appearance.xml`
- Create: `app/src/main/res/layout/section_functions.xml`
- Create: `app/src/main/res/layout/section_system.xml`
- Create: `app/src/main/res/layout/section_advanced.xml`
- Modify: `app/src/main/res/layout/section_connections.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Modify: `app/src/main/res/values/strings.xml`

- [ ] **Step 1: Replace sidebar labels and routes**

Use `Apariencia`, `Funciones`, `Conexiones`, `Usuario`, `Sistema`, and `Avanzado`. Keep six 48dp-or-larger targets and the existing animated selection pill. Remove the Cellular tab.

- [ ] **Step 2: Add consistent horizontal tab hosts**

Each section XML uses one `HorizontalScrollView` and a `FrameLayout`; labels are Spanish and targets have at least 48dp height:

```xml
<HorizontalScrollView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:scrollbars="none">
    <LinearLayout
        android:id="@+id/tabs"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:orientation="horizontal" />
</HorizontalScrollView>
```

- [ ] **Step 3: Route creation and saved-state restoration through the policy**

Replace `ultimaSeccion`/`ultimoTab` string branching with `SettingsRoute`. Save canonical keys, restore via `SettingsNavigationPolicy.restore`, and default to `Apariencia > Inicio`.

- [ ] **Step 4: Compile the shell**

Run: `sh ./gradlew :app:assembleDebug`

Expected: BUILD SUCCESSFUL with all new ViewBinding classes generated.

### Task 3: Apariencia

**Files:**
- Modify: `app/src/main/res/layout/tab_features_dashboard.xml`
- Modify: `app/src/main/res/layout/tab_display_darkmode.xml`
- Modify: `app/src/main/res/layout/tab_display_brightness.xml`
- Create: `app/src/main/res/layout/tab_appearance_backgrounds.xml`
- Create: `app/src/main/res/layout/tab_appearance_effects.xml`
- Modify: `app/src/main/res/layout/tab_display_led.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

- [ ] **Step 1: Move controls into Inicio, Tema, Pantalla, Fondos, Efectos and Iluminacion**

Preserve every existing view ID and preference key. Combine wallpaper and splash in `tab_appearance_backgrounds.xml`; move motion customization and WOW controls to `tab_appearance_effects.xml`. Use the Music row styles for simple decisions.

- [ ] **Step 2: Split controller binding methods by the new visual ownership**

Expose focused methods such as `bindTheme`, `bindDisplay`, `bindBackgrounds`, `bindEffects`, and `bindLighting`; these methods continue reading/writing the same `ProfilePrefsManager` keys.

- [ ] **Step 3: Compile and inspect binding errors**

Run: `sh ./gradlew :app:assembleDebug`

Expected: BUILD SUCCESSFUL and no missing IDs.

### Task 4: Funciones and Auto Return consolidation

**Files:**
- Modify: `app/src/main/res/layout/tab_feautres_general.xml`
- Modify: `app/src/main/res/layout/tab_features_music.xml`
- Modify: `app/src/main/res/layout/tab_features_automation.xml`
- Modify: `app/src/main/res/layout/tab_feautres_driver.xml`
- Modify: `app/src/main/res/layout/tab_display_unit.xml`
- Modify: `app/src/main/res/layout/tab_display_gps.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsFeaturesController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/AutoReturnSettingPolicyTest.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/AutoReturnSettingPolicy.kt`

- [ ] **Step 1: Write failing Auto Return policy tests**

```kotlin
@Test fun supportedModesRoundTripWithoutChangingOneMinute() {
    assertEquals("1m", AutoReturnSettingPolicy.normalize("1m"))
    assertEquals("30s", AutoReturnSettingPolicy.normalize("30s"))
    assertEquals("never", AutoReturnSettingPolicy.normalize("never"))
}
```

- [ ] **Step 2: Run tests and verify failure**

Run: `sh ./gradlew :app:testDebugUnitTest --tests '*AutoReturnSettingPolicyTest'`

Expected: FAIL because the policy does not exist.

- [ ] **Step 3: Add the policy and one three-state selector**

Remove the duplicate Auto Return controls from Applications. Replace `switchReturnHome` with `btnReturnNever`, `btnReturn30s`, and `btnReturn1m` in Automation. Persist only the selected canonical string and never convert `1m` implicitly.

- [ ] **Step 4: Re-home existing controls**

Applications receives widget and default apps; Music keeps all music controls; Automation receives Auto Return, smart app start and thermal watchdog; Driving receives driver assist, speed-adaptive HMI and units; Location reuses the GPS screen.

- [ ] **Step 5: Run focused and full unit tests**

Run: `sh ./gradlew :app:testDebugUnitTest`

Expected: BUILD SUCCESSFUL.

### Task 5: Conexiones, Usuario and Sistema

**Files:**
- Modify: `app/src/main/res/layout/section_connections.xml`
- Modify: `app/src/main/res/layout/tab_connections_wifi.xml`
- Modify: `app/src/main/res/layout/tab_general_radio.xml`
- Modify: `app/src/main/res/layout/tab_user_profile.xml`
- Modify: `app/src/main/res/layout/tab_general_permisos.xml`
- Modify: `app/src/main/res/layout/tab_general_update.xml`
- Modify: `app/src/main/res/layout/tab_general_about.xml`
- Modify: `app/src/main/res/layout/tab_general_exit.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`

- [ ] **Step 1: Translate and normalize rows**

Move Radio under Connections; keep User as one focused screen; map Permissions, Update, Information and Actions under System. Replace English labels and emoji labels with Spanish text and existing vector icons where applicable.

- [ ] **Step 2: Preserve unavailable and destructive states**

Radio remains a calm unavailable state when no OEM activity resolves. Reboot and reset retain their confirmation dialogs; no action executes when merely opening a tab.

- [ ] **Step 3: Compile**

Run: `sh ./gradlew :app:assembleDebug`

Expected: BUILD SUCCESSFUL.

### Task 6: Split Avanzado

**Files:**
- Create: `app/src/main/res/layout/tab_advanced_status.xml`
- Create: `app/src/main/res/layout/tab_advanced_telemetry.xml`
- Create: `app/src/main/res/layout/tab_advanced_logs.xml`
- Create: `app/src/main/res/layout/tab_advanced_diagnostics.xml`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsCanLogController.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/activities/SettingsActivity.kt`
- Delete: `app/src/main/res/layout/tab_general_health.xml`

- [ ] **Step 1: Split Health XML by responsibility**

Status receives profile/app/system/storage/permissions/alerts. Telemetry receives source selection and vehicle sources. Logs receives CAN/FPS state, auto-start, destination and export controls. Diagnostics receives Maps, Weather, thermal, GPS, Bluetooth, memory, radio mode and test actions.

- [ ] **Step 2: Split controller APIs**

Create `bindStatus`, `bindTelemetry`, and `bindDiagnostics`, plus a generic live collector:

```kotlin
fun startLiveUpdates(onHealth: (LauncherEventBus.HealthState) -> Unit): Job =
    activity.lifecycleScope.launch {
        LauncherEventBus.health
            .sample(HEALTH_BIND_THROTTLE_MS)
            .flowWithLifecycle(activity.lifecycle, Lifecycle.State.STARTED)
            .collect(onHealth)
    }
```

Change `SettingsCanLogController` to accept `TabAdvancedLogsBinding`. Preserve CAN/FPS mutual exclusion, export permissions and explicit user start/stop.

- [ ] **Step 3: Verify tab lifecycle**

Ensure leaving any Advanced tab cancels only its UI collectors. It must not stop a recording session started by the user.

- [ ] **Step 4: Run unit tests and compile**

Run: `sh ./gradlew :app:testDebugUnitTest :app:assembleDebug`

Expected: BUILD SUCCESSFUL.

### Task 7: Spanish and visual consistency audit

**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Modify: all touched Settings layouts
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsUiStyler.kt`

- [ ] **Step 1: Scan visible Settings text**

Run: `rg -n 'android:text="[A-Za-z]|\.text = "[A-Za-z]' app/src/main/res/layout/{activity_settings,section_*,tab_*}.xml app/src/main/java/com/ruben/launcherruby/ui/settings`

Expected: only product names, protocol names and intentionally retained technical values such as Wi-Fi, GPS, CAN, FPS, Android, Spotify and Deezer.

- [ ] **Step 2: Normalize touched rows and contrast**

Use existing Settings row styles, 48dp minimum controls, 14sp minimum active text, Spanish content descriptions and theme-aware selected states. Do not add nested cards, blur or continuous animations.

- [ ] **Step 3: Run static checks and build**

Run: `sh ./gradlew :app:lintDebug :app:assembleDebug`

Expected: no new Settings errors and BUILD SUCCESSFUL.

### Task 8: Final regression verification

**Files:**
- Test only.

- [ ] **Step 1: Run all local verification**

Run: `sh ./gradlew :app:testDebugUnitTest :app:assembleDebug --rerun-tasks`

Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Verify navigation and preferences manually**

Check 1024x600 and 1280x720, Light and a dark theme, PAPA and RUBEN, every sidebar route, tab scroll, Auto Return `Nunca/30 s/1 min`, CAN/FPS state, Wi-Fi lifecycle, profile actions, and destructive confirmations.

- [ ] **Step 3: Inspect the final diff**

Run: `git diff --check`

Expected: no whitespace errors; no unrelated files changed.
