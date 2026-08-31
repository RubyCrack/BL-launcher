# Settings External App Memory Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show the three external applications with the highest visible PSS in `Settings > Advanced > Diagnostics`, with honest partial-visibility states and no process-control actions.

**Architecture:** A pure ranker resolves unambiguous packages, aggregates process PSS, and returns a deterministic top three. A bounded Android backend gathers visible PIDs and memory in one batch, while a six-second session cache feeds the existing two-second Settings resource sampler. The existing formatter and XML render one compact multiline card.

**Tech Stack:** Kotlin, Android API 28, `ActivityManager`, `PackageManager`, ViewBinding/XML, coroutines, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-08-31-settings-external-app-memory-design.md`

## Global Constraints

- Minimum supported platform remains Android 9/API 28.
- Rank visible PSS, not recent usage, CPU, battery, network, or GPU.
- Inspect at most 24 foreign processes in one `getProcessMemoryInfo` batch.
- Refresh external data every 6 seconds only while Diagnostics is visible and `STARTED`.
- Preserve the existing two-second phase-1 update cadence.
- Label every successful ranking `DATOS PARCIALES`.
- Add no permission, dependency, shell command, process termination, persistence, chart, animation, or APK.
- Preserve the existing Settings card language, typography, contrast, and safe sizing.

---

### Task 1: Pure External Process Ranking

**Files:**
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemory.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemoryRankerTest.kt`

**Interfaces:**
- Produces `SettingsProcessMemorySample(processName, packageNames, pssKb)`.
- Produces `SettingsExternalAppMemoryEntry(packageName, label, pssKb)`.
- Produces `SettingsExternalAppMemoryRanker.rank(samples, launcherPackageName, labelsByPackage, limit)`.

- [ ] **Step 1: Write failing ranking tests**

Cover launcher exclusion, process-name package resolution, single-package fallback, ambiguous shared-process rejection, multi-process aggregation, non-positive PSS rejection, deterministic ties, and the three-item limit.

```kotlin
@Test fun aggregatesProcessesAndReturnsThreeLargestExternalApps() {
    val result = SettingsExternalAppMemoryRanker.rank(
        samples = listOf(
            SettingsProcessMemorySample("com.spotify.music", listOf("com.spotify.music"), 90_000L),
            SettingsProcessMemorySample("com.spotify.music:service", listOf("com.spotify.music"), 30_000L),
            SettingsProcessMemorySample("com.google.android.apps.maps", listOf("com.google.android.apps.maps"), 100_000L),
            SettingsProcessMemorySample("org.prowl.torque", listOf("org.prowl.torque"), 80_000L),
            SettingsProcessMemorySample("com.fourth", listOf("com.fourth"), 70_000L)
        ),
        launcherPackageName = "com.ruben.launcherruby",
        labelsByPackage = mapOf("com.spotify.music" to "Spotify")
    )
    assertEquals(listOf("com.spotify.music", "com.google.android.apps.maps", "org.prowl.torque"), result.map { it.packageName })
    assertEquals(120_000L, result.first().pssKb)
}

@Test fun ignoresAmbiguousSharedProcess() {
    val result = SettingsExternalAppMemoryRanker.rank(
        listOf(SettingsProcessMemorySample("shared", listOf("one.app", "two.app"), 90_000L)),
        launcherPackageName = "launcher",
        labelsByPackage = emptyMap()
    )
    assertTrue(result.isEmpty())
}
```

- [ ] **Step 2: Verify RED**

Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsExternalAppMemoryRankerTest --console=plain`.

Expected: compilation failure because the model does not exist.

- [ ] **Step 3: Implement the minimal ranker**

Resolve `processName.substringBefore(':')` only when it appears in `packageNames`; otherwise accept only `packageNames.singleOrNull()`. Aggregate valid PSS by package, exclude the launcher, sort by descending PSS then package name, take `limit.coerceAtLeast(0)`, and use package name for a missing label.

- [ ] **Step 4: Verify GREEN and commit**

Run the command from Step 2, then commit production and test files as `feat: rank visible external app memory`.

---

### Task 2: Bounded Android Process Reader

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemory.kt`
- Create: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemoryReader.kt`
- Test: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemoryReaderTest.kt`

**Interfaces:**
- Consumes the Task 1 ranker.
- Produces `SettingsVisibleProcess(pid, processName, packageNames)`.
- Produces `SettingsExternalAppMemoryStatus.PARTIAL`, `.NO_VISIBLE_PROCESSES`, and `.UNAVAILABLE`.
- Produces `SettingsExternalAppMemorySnapshot(status, apps)`.
- Produces `SettingsExternalAppMemoryBackend`, `SettingsExternalAppMemoryReader.read()`, and `AndroidSettingsExternalAppMemoryBackend(context)`.

- [ ] **Step 1: Write failing reader tests**

Use a fake backend recording requested PIDs. Verify one ordered batch capped at 24, own-process exclusion, labels only for ranked packages, `PARTIAL` for results, `NO_VISIBLE_PROCESSES` for empty/zero samples, and `UNAVAILABLE` for null discovery or memory output.

```kotlin
@Test fun readsOneBoundedBatchAndReturnsPartialTopThree() {
    val backend = FakeBackend(
        processes = (1..30).map { SettingsVisibleProcess(it, "app.$it", listOf("app.$it")) },
        pssKb = (1..24).map { it * 1_000L }
    )
    val snapshot = SettingsExternalAppMemoryReader(backend).read()
    assertEquals((1..24).toList(), backend.requestedPids)
    assertEquals(SettingsExternalAppMemoryStatus.PARTIAL, snapshot.status)
    assertEquals(listOf("app.24", "app.23", "app.22"), snapshot.apps.map { it.packageName })
}
```

- [ ] **Step 2: Verify RED**

Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsExternalAppMemoryReaderTest --console=plain`.

Expected: compilation failure because reader interfaces and statuses do not exist.

- [ ] **Step 3: Implement reader orchestration and Android backend**

Filter positive PIDs with a foreign package, preserve order, take `MAX_VISIBLE_PROCESSES = 24`, perform one PSS read, discard missing/non-positive samples, rank, and map statuses exactly. The Android backend maps `runningAppProcesses`, calls `getProcessMemoryInfo` once, resolves labels with `PackageManager`, caches labels for the session, and returns null on security/OEM failure.

- [ ] **Step 4: Verify GREEN and commit**

Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests 'com.ruben.launcherruby.ui.settings.SettingsExternalAppMemory*Test' --console=plain`, then commit as `feat: read visible app memory on android 9`.

---

### Task 3: Six-Second Session Cache and Resource Integration

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemory.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSampler.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceSnapshot.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceSamplerTest.kt`
- Create: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsExternalAppMemorySamplerTest.kt`

**Interfaces:**
- Consumes `SettingsExternalAppMemoryReader.read()`.
- Produces `SettingsExternalAppMemorySampler.sample(nowElapsedMs)` with `REFRESH_INTERVAL_MS = 6000L`.
- Extends `SettingsResourceSnapshot` with `externalApps`.

- [ ] **Step 1: Write failing cache tests**

```kotlin
@Test fun refreshesAtSixSecondsAndReusesTheCacheBetweenReads() {
    val reader = QueueExternalReader(partial("one"), partial("two"))
    val sampler = SettingsExternalAppMemorySampler(reader)
    assertEquals("one", sampler.sample(1_000L).apps.single().packageName)
    assertEquals("one", sampler.sample(6_999L).apps.single().packageName)
    assertEquals("two", sampler.sample(7_000L).apps.single().packageName)
    assertEquals(2, reader.readCount)
}
```

Also verify elapsed-time rollback forces a read and cached `UNAVAILABLE` respects the interval.

- [ ] **Step 2: Verify RED**

Run `ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest --tests com.ruben.launcherruby.ui.settings.SettingsExternalAppMemorySamplerTest --console=plain`.

Expected: compilation failure because the cache does not exist.

- [ ] **Step 3: Implement the cache and verify GREEN**

Read immediately without a cache, after at least 6000ms, or after elapsed-time rollback. Otherwise return the immutable cached snapshot. Rerun Step 2 and expect PASS.

- [ ] **Step 4: Write the failing resource composition test**

Inject the external sampler into `SettingsResourceSampler`; assert its snapshot is carried without changing memory, CPU warm-up, or frame data.

- [ ] **Step 5: Verify RED, integrate minimally, and verify GREEN**

Run `SettingsResourceSamplerTest`, add `externalApps` to `SettingsResourceSnapshot`, and wire the Android constructor to one session-scoped `AndroidSettingsExternalAppMemoryBackend`. Rerun all `Settings*Resource*Test` and `SettingsExternalAppMemory*Test` suites.

- [ ] **Step 6: Commit**

Commit the model, sampler, and tests as `feat: sample visible apps in settings diagnostics`.

---

### Task 4: Diagnostics Presentation and Full Verification

**Files:**
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatter.kt`
- Modify: `app/src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt`
- Modify: `app/src/main/res/layout/tab_general_health.xml`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsResourceFormatterTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsHealthIntegrationContractTest.kt`
- Modify: `app/src/test/java/com/ruben/launcherruby/ui/settings/SettingsXmlHierarchyContractTest.kt`

**Interfaces:**
- Consumes `SettingsResourceSnapshot.externalApps`.
- Extends `SettingsResourceText` with `externalApps`.
- Produces binding `rowExternalAppsValue`.

- [ ] **Step 1: Write failing formatter tests**

```kotlin
@Test fun visibleAppsFormatAsCompactLinesWithPartialStatus() {
    val external = SettingsExternalAppMemorySnapshot(
        SettingsExternalAppMemoryStatus.PARTIAL,
        listOf(
            SettingsExternalAppMemoryEntry("spotify", "Spotify", 214L * 1_024L),
            SettingsExternalAppMemoryEntry("maps", "Google Maps", 176L * 1_024L)
        )
    )
    val text = SettingsResourceFormatter.format(completeSnapshot().copy(externalApps = external), Locale.US)
    assertEquals("Spotify · 214 MB\nGoogle Maps · 176 MB\nDATOS PARCIALES", text.externalApps)
}
```

Add exact tests for `SIN PROCESOS VISIBLES` and `NO DISPONIBLE`.

- [ ] **Step 2: Verify RED, implement formatter, and verify GREEN**

Run `SettingsResourceFormatterTest`; add KiB-to-MiB conversion, at most three lines, and exact status text; rerun and expect PASS.

- [ ] **Step 3: Write failing XML and integration contracts**

Require labels `RAM total del sistema`, `RAM de BL-LAUNCHER`, and `Aplicaciones visibles`; require `rowExternalAppsValue`, a minimum 96dp non-clickable card ordered between CPU and render, plus `binding.rowExternalAppsValue.text = text.externalApps`.

- [ ] **Step 4: Verify RED, implement the card, and verify GREEN**

Run `SettingsHealthIntegrationContractTest` and `SettingsXmlHierarchyContractTest`. Rename the memory labels and add the card using `bg_toggle_container`, 16dp horizontal/12dp vertical padding, 96dp minimum height, Montserrat 14sp bold right-aligned multiline value with 420dp maximum width. Bind the formatter output and rerun both tests.

- [ ] **Step 5: Run full verification**

```bash
ANDROID_HOME=/Users/administrador/Library/Android/sdk ./gradlew testDebugUnitTest lintDebug compileDebugKotlin --console=plain
git diff --check
graphify update .
```

Expected: Gradle succeeds, diff check is clean, graph update succeeds apart from documented pre-existing parser warnings, and no APK is generated.

- [ ] **Step 6: Commit**

Commit formatter, controller, XML, and tests as `feat: show visible app memory in settings`.
