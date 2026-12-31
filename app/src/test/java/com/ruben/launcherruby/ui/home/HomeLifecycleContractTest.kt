package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PrintWriter
import java.io.StringWriter
import java.util.spi.ToolProvider

class HomeLifecycleContractTest {

    @Test
    fun onStop_releasesInvisibleWorkBeforeSuper() {
        val method = homeMethod("protected void onStop();")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("pauseHomePresentation:"),
            JavapBytecode.invocation("HomePhoneCardController.stop:"),
            JavapBytecode.invocation("HomeStagedStartupController.onStopped:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.unregisterTelemetry:"),
            JavapBytecode.invocation("MapManager.detener:"),
            JavapBytecode.invocation("HomeMusicTextController.onStop:"),
            JavapBytecode.invocation("AppCompatActivity.onStop:")
        )
        assertFalse(method.contains("HomeMusicProgressController.detener:"))
    }

    @Test
    fun onPause_preservesControllerOrderingAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onPause();"),
            JavapBytecode.invocation("HomeDockController.cancelMemoryOptimization:"),
            JavapBytecode.invocation("pauseHomePresentation:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:"),
            JavapBytecode.invocation("AppCompatActivity.onPause:"),
            JavapBytecode.invocation("MapManager.pausar:")
        )
        JavapBytecode.assertInOrder(
            homeMethod("private final void pauseHomePresentation(boolean);"),
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeVinylController.onPause:"),
            JavapBytecode.invocation("HomeThemeMotionController.onPause:"),
            JavapBytecode.invocation("HomePhoneCardController.onPause:"),
            JavapBytecode.invocation("HomeAlbumArtController.onPause:")
        )
    }

    @Test
    fun telemetryLifecycleDelegatesReachTheOriginalOwners() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(TELEMETRY, "public final void unregisterTelemetry();"),
            JavapBytecode.invocation("HomeViewModel.desregistrarTelemetria:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.method(TELEMETRY, "public final void stopSensors();"),
            JavapBytecode.invocation("pauseSensors:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.cleanupMethod(TELEMETRY, "private final void pauseSensors(boolean);"),
            JavapBytecode.invocation("HomeMapFusionController.stop:"),
            JavapBytecode.invocation("HomeLocationStatusController.stopGpsForScreenStop:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.cleanupMethod(TELEMETRY, "public final void detach();"),
            JavapBytecode.invocation("releaseRadar:"),
            JavapBytecode.invocation("unregisterTelemetry:"),
            JavapBytecode.invocation("HomeMapFusionController.stop:"),
            JavapBytecode.invocation("HomeLocationStatusController.detach:")
        )
    }

    @Test
    fun onTrimMemory_delegatesUiCleanupToTheAndroid9MemoryPressurePolicy() {
        val method = homeMethod("public void onTrimMemory(int);")
        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("AppCompatActivity.onTrimMemory:"),
            JavapBytecode.invocation("HomeMediaCoordinator.onArtworkUiHidden\$app:"),
            JavapBytecode.invocation("HomeMemoryPressurePolicy.shouldTrimMapMemory:"),
            JavapBytecode.invocation("MapManager.bajaMemoria:"),
            JavapBytecode.invocation("HomeMemoryPressurePolicy.shouldReleaseLowMemory:"),
            JavapBytecode.invocation("HomeMediaCoordinator.trimArtworkMemoryIfInitialized\$app:")
        )
        assertFalse(method.contains("AppIconCache.trim:"))
        assertFalse(method.contains("SpotifyServices\$Companion.trimArtworkMemoryIfInitialized:"))
        assertFalse(method.contains("BlurUtils.release:"))
        assertFalse(method.contains("HomeMediaCoordinator.getAlbumArtController:"))
    }

    @Test
    fun onDestroy_releasesOwnersAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onDestroy();"),
            JavapBytecode.invocation("HomePhoneCardController.onDestroy:"),
            JavapBytecode.invocation("HomeThemeMotionController.onDestroy:"),
            JavapBytecode.invocation("HomeNeedleSweepController.cancel:"),
            JavapBytecode.invocation("HomePerformanceSafetyController.clear:"),
            JavapBytecode.invocation("HomeNightModeController.clear:"),
            JavapBytecode.invocation("HomeStagedStartupController.onDestroyed:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.releaseRadar:"),
            JavapBytecode.invocation("cancelPendingMapWork:"),
            JavapBytecode.invocation("PerfProbe.cancelStartupMapTrace\$app:"),
            JavapBytecode.invocation("HomeMusicTextController.clear:"),
            JavapBytecode.invocation("HomeNavigationController.clear:"),
            JavapBytecode.invocation("HomeDashboardCoordinator.detach:"),
            JavapBytecode.invocation("AppCompatActivity.onDestroy:"),
            JavapBytecode.invocation("HomeMediaCoordinator.releasePlaybackUi:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.detach:"),
            JavapBytecode.invocation("HomeMapPresentationController.detach:"),
            JavapBytecode.invocation("HomeMediaCoordinator.dismissSelector:"),
            JavapBytecode.invocation("HomeStartupPermissionsController.dismissDialogs:"),
            JavapBytecode.invocation("HomeMediaCoordinator.detach:"),
            JavapBytecode.invocation("cancelAutoLaunch\$app:")
        )
        JavapBytecode.assertInOrder(JavapBytecode.methodNamed(HOME_ACTIVITY, "cancelAutoLaunch"),
            JavapBytecode.invocation("Lazy.isInitialized:"),
            JavapBytecode.invocation("HomeAutoLaunchController.destroy:"))
        val mapDetach = JavapBytecode.cleanupMethod(JavapBytecode.HOME_MAP, "public final void detach();")
        JavapBytecode.assertInOrder(mapDetach, JavapBytecode.invocation("MapManager.liberar:"))
        assertTrue(mapDetach.contains("HomeMapPresentationController\$detach\$1"))
        assertTrue(mapDetach.contains("HomeMapPresentationController\$detach\$4"))
        JavapBytecode.assertInOrder(JavapBytecode.method(JavapBytecode.HOME_MAP + "\$detach\$1", "public final void invoke();"),
            JavapBytecode.invocation("HomeMapPresentationController.cancelPendingMapWork:"))
        JavapBytecode.assertInOrder(JavapBytecode.method(JavapBytecode.HOME_MAP + "\$detach\$4", "public final void invoke();"),
            JavapBytecode.invocation("HomeMapPresentationController.clear:"))
    }

    @Test
    fun deferredMapTeardownCancelsBothDecorCallbacksAndPreDrawListeners() {
        val cancellation = JavapBytecode.instructions(
            JavapBytecode.cleanupMethod(JavapBytecode.HOME_MAP, "public final void cancelPendingMapWork();")
        )
        assertEquals(2, cancellation.count { it.opcode.startsWith("invoke") && it.operand.contains("View.removeCallbacks:") })
        assertEquals(2, cancellation.count { it.opcode.startsWith("invoke") && it.operand.contains("OneShotPreDrawListener.removeListener:") })
        listOf("mapInitializationRunnable", "postMapStartupRunnable", "mapPreDraw", "backgroundPreDraw").forEach { field ->
            assertTrue("Missing cancellation of $field", cancellation.any { it.opcode == "getfield" && it.operand.contains("$field:") })
        }
    }

    @Test
    fun mediaReleaseAndCallbackDetachReachTheirOriginalOwners() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(MEDIA, "public final void releasePlaybackUi();"),
            JavapBytecode.invocation("HomeVinylController.onDestroy:"),
            JavapBytecode.invocation("HomeAlbumArtController.onDestroy:"),
            JavapBytecode.invocation("HomeMusicProgressController.detach:"),
            JavapBytecode.invocation("HomeRadioWaveController.onDestroy:"),
            JavapBytecode.invocation("HomeMusicAppIconController.onDestroy:")
        )
        val detach = JavapBytecode.method(MEDIA, "public final void detach();")
        JavapBytecode.assertInOrder(detach,
            JavapBytecode.invocation("MusicManager.getOnAutoResumeReady:"),
            JavapBytecode.branch("if_acmpne"),
            JavapBytecode.invocation("MusicManager.setOnAutoResumeReady:"),
            JavapBytecode.invocation("MusicManager.getOnMusicAppOpening:"),
            JavapBytecode.branch("if_acmpne"),
            JavapBytecode.invocation("MusicManager.setOnMusicAppOpening:")
        )
        assertFalse(detach.contains("MusicManager.liberar:"))
        val source = java.io.File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()
        val bind = source.substringAfter("fun bindManagerCallbacks()").substringBefore("fun observeMusic")
        assertTrue(bind.contains("val manager = musicManager"))
        assertTrue(bind.contains("callbackManager = manager"))
        assertTrue(bind.contains("manager.onAutoResumeReady = resume"))
        assertTrue(bind.contains("manager.onMusicAppOpening = opening"))
        val unbind = source.substringAfter("fun detach()")
        assertTrue(unbind.contains("val manager = callbackManager"))
        assertTrue(unbind.contains("if (manager?.onAutoResumeReady === autoResumeCallback) manager?.onAutoResumeReady = null"))
        assertTrue(unbind.contains("if (manager?.onMusicAppOpening === appOpeningCallback) manager?.onMusicAppOpening = null"))
        assertFalse(source.contains("musicManager.liberar()"))
        assertTrue(JavapBytecode.method("com.ruben.launcherruby.ui.home.HomeViewModel", "protected void onCleared();")
            .contains("MusicManager.liberar:"))
    }

    @Test
    fun onLowMemory_releasesRegenerableResourcesAfterSuper() {
        val method = homeMethod("public void onLowMemory();")
        JavapBytecode.assertInOrder(method, JavapBytecode.invocation("AppCompatActivity.onLowMemory:"),
            JavapBytecode.invocation("MapManager.bajaMemoria:"), JavapBytecode.invocation("AppIconCache.trim:"),
            JavapBytecode.invocation("SpotifyServices\$Companion.trimArtworkMemoryIfInitialized:"),
            JavapBytecode.invocation("HomeMediaCoordinator.trimArtworkMemoryIfInitialized\$app:"))
        assertFalse(method.contains("HomeMediaCoordinator.getAlbumArtController:"))
    }

    @Test
    fun musicTextUpdate_delegatesToController() {
        val method = JavapBytecode.method(MEDIA,
            "public final void onMusicUiStateChanged(com.ruben.launcherruby.ui.home.MusicUiState);"
        )

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("Output.getUpdateCruiseMusicUi:"),
            JavapBytecode.invocation("MusicUiState.getTituloMostrable:"),
            JavapBytecode.invocation("MusicUiState.getSubtituloMostrable:"),
            JavapBytecode.invocation("MusicUiState.isPlaying:"),
            JavapBytecode.invocation("HomeMusicTextController.render:")
        )
        JavapBytecode.assertInOrder(JavapBytecode.methodContainingInvocation(JavapBytecode.HOME_ACTIVITY,
            "bindDashboardPresentation\$lambda", JavapBytecode.invocation("HomeCruisePanelController.onMusicUi:")),
            JavapBytecode.invocation("HomeCruisePanelController.onMusicUi:"))
    }

    @Test fun musicTransitionsUseTheSharedMotionDecisionAndPauseCancelsThem() {
        assertTrue(JavapBytecode.method(MEDIA,
            "public final void onMusicUiStateChanged(com.ruben.launcherruby.ui.home.MusicUiState);"
        ).contains("Output.getTransitionMotionAllowed:"))
        assertTrue(homeMethod("private final void pauseHomePresentation(boolean);").contains("cancelDecorativeTransitions\$app:"))
        assertTrue(homeMethod("private final void applyGraphicsQualityPresentationNow(boolean);")
            .contains("isTransitionMotionAllowed\$app:"))
    }

    @Test
    fun performanceSafetyInputsDelegateToController() {
        JavapBytecode.assertInOrder(
            homeMethod("private final void applyStaticProfileState();"),
            JavapBytecode.invocation("HomePerformanceSafetyController.applyMode:")
        )
        JavapBytecode.assertInOrder(
            homeMethod(
                "private final void onMapSafetyStateChanged(" +
                    "com.ruben.launcherruby.features.maps.MapSafetyState\$State);"
            ),
            JavapBytecode.invocation("HomePerformanceSafetyController.onMapSafetyState:")
        )
        JavapBytecode.assertInOrder(
            homeMethod(
                "private final void onRecordingStatusChanged(" +
                    "com.ruben.launcherruby.core.diagnostics.recording." +
                    "DiagnosticRecordingStatus);"
            ),
            JavapBytecode.invocation("HomePerformanceSafetyController.onRecordingBadge\$app:")
        )
        JavapBytecode.assertInOrder(
            homeMethod(
                "public final void renderTelemetryState\$app(" +
                    "com.ruben.launcherruby.ui.home.TelemetryUiState);"
            ),
            JavapBytecode.invocation("HomePerformanceSafetyController.onRange:")
        )
    }

    @Test
    fun nightModeInputsDelegateToController() {
        JavapBytecode.assertInOrder(
            homeMethod("private final void applyStaticProfileState();"),
            JavapBytecode.invocation("HomeNightModeController.setMode:"),
            JavapBytecode.invocation("HomeNightModeController.apply:")
        )
        val mapInitialization = homeMethod("private final boolean initializePendingMapIfSafe();")
        JavapBytecode.assertInOrder(mapInitialization, JavapBytecode.invocation("Function0.invoke:"))
        val source = java.io.File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        assertTrue(source.contains("onInitialized = { if (mapManager != null) dashboardCoordinator.nightModeController.reapplyAfterMapInflation()"))
    }

    @Test
    fun deferredViewBinding_bindsMusicTextControllerBeforeObservers() {
        JavapBytecode.assertInOrder(
            homeMethod("private final void finishDeferredViewBindings();"),
            JavapBytecode.invocation("Output.getBindDeferredMedia:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.method(MEDIA, "public final void bindViews();"),
            JavapBytecode.invocation("HomeMusicUiController.bindViews:"),
            JavapBytecode.invocation("HomeMusicTextController.bindViews:")
        )
        JavapBytecode.assertInOrder(JavapBytecode.methodContainingInvocation(JavapBytecode.HOME_ACTIVITY,
            "attachDashboard\$lambda", JavapBytecode.invocation("HomeMediaCoordinator.bindViews:")),
            JavapBytecode.invocation("HomeNativeRadioPresentationController.cacheDefaults:"),
            JavapBytecode.invocation("HomeTelemetryCoordinator.bindIcons:"),
            JavapBytecode.invocation("HomeMediaCoordinator.bindViews:"))
    }

    @Test
    fun bottomDockOptimizerDelegatesToController() {
        JavapBytecode.assertInOrder(
            JavapBytecode.methodContainingInvocation(
                className = JavapBytecode.HOME_DOCK,
                signatureToken = "bind\$lambda\$",
                invocation = JavapBytecode.invocation(
                    "HomeMemoryOptimizerController.optimize:"
                )
            ),
            JavapBytecode.invocation("HomeMemoryOptimizerController.optimize:")
        )
    }

    @Test
    fun memoryOptimizerProtectionUsesMusicProfileAppsAndOemCatalog() {
        JavapBytecode.assertInOrder(
            homeMethod(
                "private final java.util.Set<java.lang.String> " +
                    "memoryOptimizationProtectedPackages();"
            ),
            JavapBytecode.invocation("getPackageName:"),
            JavapBytecode.invocation("MusicManager.getState:"),
            JavapBytecode.invocation("MusicManager.getPaquetePreferido:"),
            JavapBytecode.constant("String musica_paquete_preferido"),
            JavapBytecode.constant("String pkg_navegacion"),
            JavapBytecode.constant("String pkg_telefono"),
            JavapBytecode.constant("String pkg_search"),
            JavapBytecode.invocation("JancarAppCatalog.getMemoryProtectedPackages:"),
            JavapBytecode.invocation("HomeMemoryProtectedPackages.collect:")
        )
    }

    private fun homeMethod(signature: String) =
        JavapBytecode.homePresentationMethod(signature)

    private companion object {
        const val MEDIA = "com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator"
        const val TELEMETRY = "com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator"
        const val HOME_ACTIVITY = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

class JavapBytecodeTest {

    @Test
    fun ldcStringContainingInvocationTokenDoesNotSatisfyInvocationEvidence() {
        val disassembly = """
            Code:
               0: ldc           #1                  // String HomeAlbumArtController.onPause:
               2: return
        """.trimIndent()

        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertInOrder(
                disassembly,
                JavapBytecode.invocation("HomeAlbumArtController.onPause:")
            )
        }
    }

    @Test
    fun ldcStringContainingBranchTokenDoesNotSatisfyBranchEvidence() {
        val disassembly = """
            Code:
               0: ldc           #1                  // String if_icmplt
               2: return
        """.trimIndent()

        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertInOrder(
                disassembly,
                JavapBytecode.branch("if_icmplt")
            )
        }
    }

    @Test
    fun typedEvidenceMatchesOnlyItsInstructionKindInOrder() {
        val disassembly = """
            Code:
               0: invokevirtual #1                  // Method Owner.first:()V
               3: ldc_w         #2                  // String preferred_key
               6: if_icmplt     12
               9: invokespecial #3                  // Method Value."<init>":()V
              12: return
        """.trimIndent()

        JavapBytecode.assertInOrder(
            disassembly,
            JavapBytecode.invocation("Owner.first:"),
            JavapBytecode.constant("String preferred_key"),
            JavapBytecode.branch("if_icmplt"),
            JavapBytecode.invocation("Value.\"<init>\":", opcode = "invokespecial")
        )
    }

    @Test
    fun parsedInstructionsExposeTypedIntegerOperandAndBranchTarget() {
        val disassembly = """
            Code:
               0: bipush        20
               2: if_icmplt     12
               5: return
        """.trimIndent()

        val instructions = JavapBytecode.instructions(disassembly)

        assertEquals(20, instructions[0].intOperand)
        assertEquals(12, instructions[1].branchTarget)
    }

    @Test
    fun blankFallback_rejectsBranchTargetThatSkipsSourcePathDespiteTokenOrder() {
        val disassembly = """
            Code:
               0: invokevirtual #1                  // Method MusicArtworkSource.getPackageName:()Ljava/lang/String;
               3: astore       4
               5: aload        4
               7: invokestatic  #2                  // Method kotlin/text/StringsKt.isBlank:(Ljava/lang/CharSequence;)Z
              10: ifeq         27
              13: ldc_w         #3                  // String musica_paquete_preferido
              16: invokevirtual #4                  // Method ProfilePrefsManager.getString:(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
              19: goto          27
              22: aload         4
              24: nop
              27: invokespecial #5                  // Method AlbumArtSnapshotKey."<init>":(Ljava/lang/String;Ljava/lang/String;)V
              30: return
        """.trimIndent()
        val source = JavapBytecode.invocation("MusicArtworkSource.getPackageName:")
        val blankCheck = JavapBytecode.invocation("StringsKt.isBlank:")
        val fallbackConstant = JavapBytecode.constant("String musica_paquete_preferido")
        val fallbackInvocation = JavapBytecode.invocation("ProfilePrefsManager.getString:")
        val constructor = JavapBytecode.invocation(
            "AlbumArtSnapshotKey.\"<init>\":",
            opcode = "invokespecial"
        )

        JavapBytecode.assertInOrder(
            disassembly,
            source,
            blankCheck,
            fallbackConstant,
            fallbackInvocation,
            constructor
        )
        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertBlankFallbackFlow(
                method = disassembly,
                sourceValue = source,
                blankCheck = blankCheck,
                branch = JavapBytecode.branch("ifeq"),
                fallbackConstant = fallbackConstant,
                fallbackInvocation = fallbackInvocation,
                constructor = constructor
            )
        }
    }

    @Test
    fun guardedInvocations_rejectWrongThresholdDespiteTokenOrder() {
        val disassembly = trimGuardFixture(inputLocalIndex = 1, threshold = 19, branchTarget = 16)
        val branch = JavapBytecode.branch("if_icmplt")
        val guardedInvocations = trimInvocations()

        JavapBytecode.assertInOrder(disassembly, branch, *guardedInvocations)
        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertGuardedInvocations(
                disassembly,
                1,
                JavapBytecode.intOperand(20),
                branch,
                *guardedInvocations
            )
        }
    }

    @Test
    fun guardedInvocations_rejectCallsOutsideBranchTargetDespiteTokenOrder() {
        val disassembly = trimGuardFixture(inputLocalIndex = 1, threshold = 20, branchTarget = 7)
        val branch = JavapBytecode.branch("if_icmplt")
        val guardedInvocations = trimInvocations()

        JavapBytecode.assertInOrder(disassembly, branch, *guardedInvocations)
        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertGuardedInvocations(
                disassembly,
                1,
                JavapBytecode.intOperand(20),
                branch,
                *guardedInvocations
            )
        }
    }

    @Test
    fun blankFallback_rejectsDiscardedBranchValueDespiteValidControlFlow() {
        val disassembly = """
            Code:
               0: invokevirtual #1                  // Method MusicArtworkSource.getPackageName:()Ljava/lang/String;
               3: astore       4
               5: aload        4
               7: invokestatic  #2                  // Method kotlin/text/StringsKt.isBlank:(Ljava/lang/CharSequence;)Z
              10: ifeq         22
              13: ldc_w         #3                  // String musica_paquete_preferido
              16: invokevirtual #4                  // Method ProfilePrefsManager.getString:(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
              19: goto          24
              22: aload        4
              24: pop
              25: aload        6
              27: invokespecial #5                  // Method AlbumArtSnapshotKey."<init>":(Ljava/lang/String;Ljava/lang/String;)V
              30: return
        """.trimIndent()

        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertBlankFallbackFlow(
                method = disassembly,
                sourceValue = JavapBytecode.invocation("MusicArtworkSource.getPackageName:"),
                blankCheck = JavapBytecode.invocation("StringsKt.isBlank:"),
                branch = JavapBytecode.branch("ifeq"),
                fallbackConstant = JavapBytecode.constant("String musica_paquete_preferido"),
                fallbackInvocation = JavapBytecode.invocation("ProfilePrefsManager.getString:"),
                constructor = JavapBytecode.invocation(
                    "AlbumArtSnapshotKey.\"<init>\":",
                    opcode = "invokespecial"
                )
            )
        }
    }

    @Test
    fun blankFallback_rejectsFallbackValueReplacedBeforeJoin() {
        val disassembly = """
            Code:
               0: invokevirtual #1                  // Method MusicArtworkSource.getPackageName:()Ljava/lang/String;
               3: astore       4
               5: aload        4
               7: invokestatic  #2                  // Method kotlin/text/StringsKt.isBlank:(Ljava/lang/CharSequence;)Z
              10: ifeq         25
              13: ldc_w         #3                  // String musica_paquete_preferido
              16: invokevirtual #4                  // Method ProfilePrefsManager.getString:(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
              19: pop
              20: aload        6
              22: goto          27
              25: aload        4
              27: checkcast     #5                  // class java/lang/String
              30: astore       3
              32: aload        2
              34: aload        3
              36: invokespecial #6                  // Method AlbumArtSnapshotKey."<init>":(Ljava/lang/String;Ljava/lang/String;)V
              39: return
        """.trimIndent()

        assertThrows(AssertionError::class.java) {
            assertBlankFallback(disassembly)
        }
    }

    @Test
    fun blankFallback_rejectsJoinedLocalReassignmentBeforeConstructor() {
        val disassembly = """
            Code:
               0: invokevirtual #1                  // Method MusicArtworkSource.getPackageName:()Ljava/lang/String;
               3: astore       4
               5: aload        4
               7: invokestatic  #2                  // Method kotlin/text/StringsKt.isBlank:(Ljava/lang/CharSequence;)Z
              10: ifeq         22
              13: ldc_w         #3                  // String musica_paquete_preferido
              16: invokevirtual #4                  // Method ProfilePrefsManager.getString:(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
              19: goto          24
              22: aload        4
              24: checkcast     #5                  // class java/lang/String
              27: astore       3
              29: aload        6
              31: astore       3
              33: aload        2
              35: aload        3
              37: invokespecial #6                  // Method AlbumArtSnapshotKey."<init>":(Ljava/lang/String;Ljava/lang/String;)V
              40: return
        """.trimIndent()

        assertThrows(AssertionError::class.java) {
            assertBlankFallback(disassembly)
        }
    }

    @Test
    fun guardedInvocations_rejectComparisonAgainstAnotherLocal() {
        val disassembly = trimGuardFixture(inputLocalIndex = 2, threshold = 20, branchTarget = 16)

        assertThrows(AssertionError::class.java) {
            JavapBytecode.assertGuardedInvocations(
                disassembly,
                1,
                JavapBytecode.intOperand(20),
                JavapBytecode.branch("if_icmplt"),
                *trimInvocations()
            )
        }
    }

    private fun trimGuardFixture(
        inputLocalIndex: Int,
        threshold: Int,
        branchTarget: Int
    ): String = """
        Code:
           0: iload         $inputLocalIndex
           2: bipush        $threshold
           4: if_icmplt     $branchTarget
           7: invokevirtual #1                  // Method BlurUtils.release:()V
          10: invokevirtual #2                  // Method AppIconCache.trim:()V
          13: invokevirtual #3                  // Method HomeAlbumArtController.onTrimMemory:()V
          16: return
    """.trimIndent()

    private fun trimInvocations(): Array<JavapBytecode.Evidence.Invocation> = arrayOf(
        JavapBytecode.invocation("BlurUtils.release:"),
        JavapBytecode.invocation("AppIconCache.trim:"),
        JavapBytecode.invocation("HomeAlbumArtController.onTrimMemory:")
    )

    private fun assertBlankFallback(disassembly: String) {
        JavapBytecode.assertBlankFallbackFlow(
            method = disassembly,
            sourceValue = JavapBytecode.invocation("MusicArtworkSource.getPackageName:"),
            blankCheck = JavapBytecode.invocation("StringsKt.isBlank:"),
            branch = JavapBytecode.branch("ifeq"),
            fallbackConstant = JavapBytecode.constant("String musica_paquete_preferido"),
            fallbackInvocation = JavapBytecode.invocation("ProfilePrefsManager.getString:"),
            constructor = JavapBytecode.invocation(
                "AlbumArtSnapshotKey.\"<init>\":",
                opcode = "invokespecial"
            )
        )
    }
}

internal object JavapBytecode {
    internal sealed interface Evidence {
        data class Invocation(
            val token: String,
            val opcode: String?
        ) : Evidence

        data class Branch(val opcode: String) : Evidence
        data class Constant(val token: String) : Evidence
        data class IntOperand(val value: Int) : Evidence
    }

    internal data class Instruction(
        val offset: Int,
        val opcode: String,
        val operand: String,
        val branchTarget: Int?,
        val intOperand: Int?
    )

    private val instructionLine =
        Regex("""^\s*(\d+):\s+([a-z][a-z0-9_]*)\b(?:\s+(.*))?$""")

    const val HOME_DASHBOARD = "com.ruben.launcherruby.ui.home.dashboard.HomeDashboardCoordinator"

    const val HOME_ACTIVITY = "com.ruben.launcherruby.ui.activities.HomeActivity"
    const val HOME_MAP = "com.ruben.launcherruby.ui.home.map.HomeMapPresentationController"
    const val HOME_STARTUP = "com.ruben.launcherruby.ui.home.startup.HomeStartupTasks"
    const val HOME_DOCK = "com.ruben.launcherruby.ui.home.HomeDockController"

    /** Resolve each responsibility explicitly; lifecycle branches stay in their real compiled method. */
    fun homePresentationMethod(signature: String): String {
        val name = signature.substringBefore('(').substringAfterLast(' ').substringBefore('$')
        if (name == "onDestroy") {
            val entry = method(HOME_ACTIVITY, signature)
            assertInOrder(entry, invocation("BestEffortCleanupRunner.run:"))
            val actions = linkedLambdas(HOME_ACTIVITY, entry)
            assertInOrder(actions.joinToString("\n"), invocation("prepareHomeDestroy:"),
                invocation("HomeDashboardCoordinator.detach:"), invocation("AppCompatActivity.onDestroy:"))
            val prepare = method(HOME_ACTIVITY, "private final void prepareHomeDestroy();")
            val beforeSuper = linkedLambdas(HOME_ACTIVITY, prepare).joinToString("\n") { action ->
                if (action.contains("HomeDashboardCoordinator.prepareDestroy")) {
                    cleanupMethod(HOME_DASHBOARD, "public final void prepareDestroy\$app();")
                } else action
            }
            val detach = cleanupMethod(HOME_DASHBOARD, "public final void detach();")
            assertInOrder(detach, invocation("Output.getOnDetach:"), invocation("Function0.invoke:"))
            val callback = method(HOME_ACTIVITY + "\$attachDashboard\$1", "public final void invoke();")
            assertInOrder(callback, invocation("detachHomeRuntime\$app:"))
            return beforeSuper + "\n" + actions.joinToString("\n") + "\n" +
                cleanupMethod(HOME_ACTIVITY, "public final void detachHomeRuntime\$app();")
        }
        if (name == "onResume") {
            assertInOrder(method(HOME_ACTIVITY, signature), invocation("AppCompatActivity.onResume:"),
                invocation("restoreForegroundPresentation:"))
            return method(HOME_ACTIVITY, "private final void restoreForegroundPresentation();")
        }
        if (name in setOf("onStart", "onPause", "pauseHomePresentation", "onStop", "onTrimMemory", "onLowMemory")) {
            return method(HOME_ACTIVITY, signature)
        }
        if (name == "applyWarmResumeState") return method(HOME_STARTUP, signature)
        if (name == "inicializarMapaPostLaunch") return method(HOME_MAP, signature.replace(name, "initializeMap"))
        if (name == "initializePendingMapIfSafe") return method(HOME_MAP,
            "public final boolean initializeIfSafe();")
        if (name == "memoryOptimizationProtectedPackages") return methodNamed(HOME_DOCK, name)
        val owner = if (name in setOf("onMapSafetyStateChanged", "onRecordingStatusChanged")) HOME_ACTIVITY else HOME_DASHBOARD
        return methodNamed(owner, name)
    }

    fun methodNamed(className: String, name: String): String {
        val lines = classDisassembly(className).lines()
        val declaration = lines.single { isMethodDeclaration(it) &&
            it.substringBefore('(').substringAfterLast(' ').substringBefore('$') == name &&
                !it.substringBefore('(').contains("\$lambda") }
        return method(className, declaration.trim())
    }

    /** Follow only lambdas actually linked at this call site by the JVM bootstrap table. */
    fun linkedLambdas(className: String, caller: String): List<String> {
        val verbose = classDisassembly(className, verbose = true)
        val table = verbose.substringAfter("BootstrapMethods:")
        return instructions(caller).filter { it.opcode == "invokedynamic" }.map { instruction ->
            val index = Regex("InvokeDynamic #(\\d+):").find(instruction.operand)!!.groupValues[1]
            val block = Regex("(?ms)^  " + index + ": #.*?(?=^  \\d+: #|\\z)").find(table)?.value
                ?: error("Missing bootstrap $index in $className")
            val target = Regex("REF_invokeStatic ([^ ]+):").findAll(block).map { it.groupValues[1] }
                .first { !it.startsWith("java/lang/invoke/") }
            val owner = target.substringBeforeLast('.').replace('/', '.')
            val name = target.substringAfterLast('.')
            check(owner == className) { "Unexpected lambda owner $owner" }
            val declaration = classDisassembly(owner).lines().single {
                isMethodDeclaration(it) && it.substringBefore('(').substringAfterLast(' ') == name
            }
            method(owner, declaration.trim())
        }
    }

    fun cleanupMethod(className: String, signature: String): String {
        val caller = method(className, signature)
        assertInOrder(caller, invocation("BestEffortCleanupRunner.run:"))
        return caller + "\n" + linkedLambdas(className, caller).joinToString("\n")
    }

    fun method(className: String, signature: String): String {
        val lines = classDisassembly(className).lines()
        val start = lines.indexOfFirst { it.trim() == signature }
        check(start >= 0) { "Missing compiled method '$signature' in $className" }
        val end = ((start + 1) until lines.size).firstOrNull { isMethodDeclaration(lines[it]) }
            ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    fun methodContainingInvocation(
        className: String,
        signatureToken: String,
        invocation: Evidence.Invocation
    ): String {
        val lines = classDisassembly(className).lines()
        val starts = lines.indices.filter { index ->
            isMethodDeclaration(lines[index]) && lines[index].contains(signatureToken)
        }
        val matches = starts.map { start ->
            val end = ((start + 1) until lines.size)
                .firstOrNull { isMethodDeclaration(lines[it]) }
                ?: lines.size
            lines.subList(start, end).joinToString("\n")
        }.filter { candidate ->
            instructions(candidate).any { instruction -> matches(instruction, invocation) }
        }
        check(matches.size == 1) {
            "Expected one '$signatureToken' method invoking $invocation in $className, " +
                "found ${matches.size}"
        }
        return matches.single()
    }

    private fun classDisassembly(className: String, verbose: Boolean = false): String {
        val output = StringWriter()
        val errors = StringWriter()
        val outWriter = PrintWriter(output)
        val errorWriter = PrintWriter(errors)
        val javap = ToolProvider.findFirst("javap")
            .orElseThrow { IllegalStateException("The JDK javap tool is unavailable") }
        val exitCode = javap.run(
            outWriter,
            errorWriter,
            "-c",
            "-p",
            if (verbose) "-v" else "-s",
            "-classpath",
            System.getProperty("java.class.path"),
            className
        )
        outWriter.flush()
        errorWriter.flush()
        check(exitCode == 0) { "javap failed for $className: $errors" }
        return output.toString()
    }

    fun invocation(token: String, opcode: String? = null): Evidence.Invocation {
        require(opcode == null || opcode.startsWith("invoke")) {
            "Invocation opcode must begin with 'invoke': $opcode"
        }
        return Evidence.Invocation(token, opcode)
    }

    fun branch(opcode: String): Evidence.Branch {
        require(isBranchOpcode(opcode)) { "Branch evidence requires a branch opcode: $opcode" }
        return Evidence.Branch(opcode)
    }

    fun constant(token: String): Evidence.Constant = Evidence.Constant(token)

    fun intOperand(value: Int): Evidence.IntOperand = Evidence.IntOperand(value)

    fun assertInOrder(method: String, vararg evidence: Evidence) {
        val instructions = instructions(method)
        var nextInstruction = 0
        evidence.forEach { expected ->
            val match = (nextInstruction until instructions.size).firstOrNull { index ->
                matches(instructions[index], expected)
            }
            assertTrue(
                "Missing $expected after instruction index $nextInstruction in:\n$method",
                match != null
            )
            nextInstruction = match!! + 1
        }
    }

    fun assertBlankFallbackFlow(
        method: String,
        sourceValue: Evidence.Invocation,
        blankCheck: Evidence.Invocation,
        branch: Evidence.Branch,
        fallbackConstant: Evidence.Constant,
        fallbackInvocation: Evidence.Invocation,
        constructor: Evidence.Invocation
    ) {
        val parsed = instructions(method)
        val sourceIndex = evidenceIndex(parsed, sourceValue, method = method)
        val blankIndex = evidenceIndex(
            parsed,
            blankCheck,
            fromIndex = sourceIndex + 1,
            method = method
        )
        val sourceLocal = ((sourceIndex + 1) until blankIndex)
            .firstNotNullOfOrNull { index -> localIndex(parsed[index], "astore") }
            ?: throw AssertionError("Source value is not stored before $blankCheck in:\n$method")
        val blankInput = parsed.getOrNull(blankIndex - 1)
        if (blankInput == null || localIndex(blankInput, "aload") != sourceLocal) {
            throw AssertionError("$blankCheck does not read the source local in:\n$method")
        }

        val branchIndex = blankIndex + 1
        val branchInstruction = parsed.getOrNull(branchIndex)
        if (branchInstruction == null || !matches(branchInstruction, branch)) {
            throw AssertionError("$branch is not immediately after $blankCheck in:\n$method")
        }
        val sourceTargetIndex = targetIndex(parsed, branchInstruction, method)
        if (
            sourceTargetIndex <= branchIndex ||
            localIndex(parsed[sourceTargetIndex], "aload") != sourceLocal
        ) {
            throw AssertionError("$branch does not target the non-fallback source path in:\n$method")
        }

        val fallbackConstantIndex = evidenceIndex(
            parsed,
            fallbackConstant,
            fromIndex = branchIndex + 1,
            untilIndex = sourceTargetIndex,
            method = method
        )
        val fallbackInvocationIndex = evidenceIndex(
            parsed,
            fallbackInvocation,
            fromIndex = fallbackConstantIndex + 1,
            untilIndex = sourceTargetIndex,
            method = method
        )
        val joinJumpIndex = ((fallbackInvocationIndex + 1) until sourceTargetIndex)
            .firstOrNull { index -> parsed[index].opcode in GOTO_OPCODES }
            ?: throw AssertionError("Fallback does not jump to a join in:\n$method")
        if (joinJumpIndex != fallbackInvocationIndex + 1) {
            throw AssertionError("Fallback value is replaced before the join in:\n$method")
        }
        val joinJump = parsed[joinJumpIndex]
        val joinIndex = targetIndex(parsed, joinJump, method)
        if (joinIndex <= sourceTargetIndex) {
            throw AssertionError("Fallback join does not follow the source path in:\n$method")
        }
        if (sourceTargetIndex + 1 != joinIndex) {
            throw AssertionError("Source value is replaced before the join in:\n$method")
        }
        val packageStoreIndex = (joinIndex until parsed.size).firstOrNull { index ->
            localIndex(parsed[index], "astore") != null
        } ?: throw AssertionError("Joined package value is not stored in:\n$method")
        if (
            packageStoreIndex != joinIndex + 1 ||
            parsed[joinIndex].opcode != "checkcast"
        ) {
            throw AssertionError("Joined package value is discarded or replaced before storage in:\n$method")
        }
        val packageLocal = localIndex(parsed[packageStoreIndex], "astore")
            ?: throw AssertionError("Joined package local is unavailable in:\n$method")
        val constructorIndex = evidenceIndex(
            parsed,
            constructor,
            fromIndex = packageStoreIndex + 1,
            method = method
        )
        val packageLocalReassigned = ((packageStoreIndex + 1) until constructorIndex).any { index ->
            localIndex(parsed[index], "astore") == packageLocal
        }
        if (packageLocalReassigned) {
            throw AssertionError("Joined package local is reassigned before construction in:\n$method")
        }
        if (localIndex(parsed.getOrNull(constructorIndex - 1), "aload") != packageLocal) {
            throw AssertionError("Constructor does not consume the joined package local in:\n$method")
        }
    }

    fun assertGuardedInvocations(
        method: String,
        inputLocalIndex: Int,
        threshold: Evidence.IntOperand,
        branch: Evidence.Branch,
        vararg guardedInvocations: Evidence.Invocation
    ) {
        val parsed = instructions(method)
        val branchIndex = parsed.indices.firstOrNull { index ->
            index > 1 &&
                localIndex(parsed[index - 2], "iload") == inputLocalIndex &&
                matches(parsed[index - 1], threshold) &&
                matches(parsed[index], branch)
        } ?: throw AssertionError(
            "Local $inputLocalIndex, $threshold and $branch are not compared in sequence in:\n$method"
        )
        val targetIndex = targetIndex(parsed, parsed[branchIndex], method)
        if (targetIndex <= branchIndex) {
            throw AssertionError("$branch does not guard a forward interval in:\n$method")
        }

        var nextInstruction = branchIndex + 1
        guardedInvocations.forEach { invocation ->
            val match = evidenceIndex(
                parsed,
                invocation,
                fromIndex = nextInstruction,
                untilIndex = targetIndex,
                method = method
            )
            nextInstruction = match + 1
        }
    }

    internal fun instructions(method: String): List<Instruction> =
        method.lineSequence().mapNotNull { line ->
            val match = instructionLine.matchEntire(line) ?: return@mapNotNull null
            val opcode = match.groupValues[2]
            val operand = match.groupValues[3].trim()
            Instruction(
                offset = match.groupValues[1].toInt(),
                opcode = opcode,
                operand = operand,
                branchTarget = parseBranchTarget(opcode, operand),
                intOperand = parseIntOperand(opcode, operand)
            )
        }.toList()

    private fun matches(instruction: Instruction, evidence: Evidence): Boolean =
        when (evidence) {
            is Evidence.Invocation ->
                instruction.opcode.startsWith("invoke") &&
                    (evidence.opcode == null || instruction.opcode == evidence.opcode) &&
                    instruction.operand.contains(evidence.token)

            is Evidence.Branch -> instruction.opcode == evidence.opcode
            is Evidence.Constant ->
                instruction.opcode in setOf("ldc", "ldc_w") &&
                    instruction.operand.contains(evidence.token)

            is Evidence.IntOperand -> instruction.intOperand == evidence.value
        }

    private fun evidenceIndex(
        instructions: List<Instruction>,
        evidence: Evidence,
        fromIndex: Int = 0,
        untilIndex: Int = instructions.size,
        method: String
    ): Int = (fromIndex until untilIndex).firstOrNull { index ->
        matches(instructions[index], evidence)
    } ?: throw AssertionError(
        "Missing $evidence in instruction interval [$fromIndex, $untilIndex) in:\n$method"
    )

    private fun targetIndex(
        instructions: List<Instruction>,
        branch: Instruction,
        method: String
    ): Int {
        val target = branch.branchTarget
            ?: throw AssertionError("${branch.opcode} has no branch target in:\n$method")
        return instructions.indexOfFirst { instruction -> instruction.offset == target }
            .takeIf { index -> index >= 0 }
            ?: throw AssertionError("${branch.opcode} target $target is absent in:\n$method")
    }

    private fun localIndex(instruction: Instruction?, opcode: String): Int? = when {
        instruction == null -> null
        instruction.opcode == opcode -> instruction.operand.substringBefore(' ').toIntOrNull()
        instruction.opcode.startsWith("${opcode}_") ->
            instruction.opcode.substringAfter("${opcode}_").toIntOrNull()

        else -> null
    }

    private fun parseBranchTarget(opcode: String, operand: String): Int? =
        operand.substringBefore(' ').toIntOrNull().takeIf { isBranchOpcode(opcode) }

    private fun parseIntOperand(opcode: String, operand: String): Int? = when {
        opcode == "iconst_m1" -> -1
        opcode.startsWith("iconst_") -> opcode.substringAfter("iconst_").toIntOrNull()
        opcode in setOf("bipush", "sipush") -> operand.substringBefore(' ').toIntOrNull()
        else -> null
    }

    private fun isBranchOpcode(opcode: String): Boolean =
        opcode.startsWith("if") || opcode in GOTO_OPCODES

    private fun isMethodDeclaration(line: String): Boolean =
        line.startsWith("  ") &&
            !line.startsWith("   ") &&
            line.trimEnd().endsWith(";")

    private val GOTO_OPCODES = setOf("goto", "goto_w")
}
