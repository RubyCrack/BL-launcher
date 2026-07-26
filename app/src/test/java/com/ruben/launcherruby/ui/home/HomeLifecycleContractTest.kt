package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PrintWriter
import java.io.StringWriter
import java.util.spi.ToolProvider

class HomeLifecycleContractTest {

    @Test
    fun onStop_releasesInvisibleWorkBeforeSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onStop();"),
            JavapBytecode.invocation("HomeStagedStartupController.onStopped:"),
            JavapBytecode.invocation("HomeMusicProgressController.detener:"),
            JavapBytecode.invocation("HomeViewModel.desregistrarTelemetria:"),
            JavapBytecode.invocation("MapManager.detener:"),
            JavapBytecode.invocation("AppCompatActivity.onStop:")
        )
    }

    @Test
    fun onPause_preservesControllerOrderingAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onPause();"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:"),
            JavapBytecode.invocation("AppCompatActivity.onPause:"),
            JavapBytecode.invocation("HomeVinylController.onPause:"),
            JavapBytecode.invocation("HomeAlbumArtController.onPause:"),
            JavapBytecode.invocation("HomeMapFusionController.stop:"),
            JavapBytecode.invocation("HomePhoneCardController.stop:"),
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("MapManager.pausar:")
        )
    }

    @Test
    fun onTrimMemory_releasesUiResourcesOnlyInsideHiddenGate() {
        JavapBytecode.assertInOrder(
            homeMethod("public void onTrimMemory(int);"),
            JavapBytecode.invocation("AppCompatActivity.onTrimMemory:"),
            JavapBytecode.invocation("MapManager.bajaMemoria:"),
            JavapBytecode.branch("if_icmplt"),
            JavapBytecode.invocation("BlurUtils.release:"),
            JavapBytecode.invocation("AppIconCache.trim:"),
            JavapBytecode.invocation("HomeAlbumArtController.onTrimMemory:")
        )
    }

    @Test
    fun onDestroy_releasesOwnersAroundSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onDestroy();"),
            JavapBytecode.invocation("HomeStagedStartupController.onDestroyed:"),
            JavapBytecode.invocation("View.removeCallbacks:"),
            JavapBytecode.invocation("PerfProbe.cancelStartupMapTrace\$app:"),
            JavapBytecode.invocation("HomeNeedleSweepController.cancel:"),
            JavapBytecode.invocation("AppCompatActivity.onDestroy:"),
            JavapBytecode.invocation("HomeVinylController.onDestroy:"),
            JavapBytecode.invocation("HomeAlbumArtController.onDestroy:"),
            JavapBytecode.invocation("MapManager.liberar:"),
            JavapBytecode.invocation("HomeMapPresentationController.clear:"),
            JavapBytecode.invocation("HomeMusicAppSelectorController.dismiss:"),
            JavapBytecode.invocation("HomeStartupPermissionsController.dismissDialogs:"),
            JavapBytecode.invocation("MusicManager.setOnAutoResumeReady:"),
            JavapBytecode.invocation("HomeAutoLaunchController.destroy:")
        )
    }

    @Test
    fun onLowMemory_releasesRegenerableResourcesAfterSuper() {
        JavapBytecode.assertInOrder(
            homeMethod("public void onLowMemory();"),
            JavapBytecode.invocation("AppCompatActivity.onLowMemory:"),
            JavapBytecode.invocation("MapManager.bajaMemoria:"),
            JavapBytecode.invocation("BlurUtils.release:"),
            JavapBytecode.invocation("AppIconCache.trim:"),
            JavapBytecode.invocation("HomeAlbumArtController.onTrimMemory:")
        )
    }

    private fun homeMethod(signature: String) =
        JavapBytecode.method(HOME_ACTIVITY, signature)

    private companion object {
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
}

internal object JavapBytecode {
    internal sealed interface Evidence {
        data class Invocation(
            val token: String,
            val opcode: String?
        ) : Evidence

        data class Branch(val opcode: String) : Evidence
        data class Constant(val token: String) : Evidence
    }

    private data class Instruction(
        val offset: Int,
        val opcode: String,
        val operand: String
    )

    private val instructionLine =
        Regex("""^\s*(\d+):\s+([a-z][a-z0-9_]*)\b(?:\s+(.*))?$""")

    fun method(className: String, signature: String): String {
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
            "-classpath",
            System.getProperty("java.class.path"),
            className
        )
        outWriter.flush()
        errorWriter.flush()
        check(exitCode == 0) { "javap failed for $className: $errors" }

        val lines = output.toString().lines()
        val start = lines.indexOfFirst { it.trim() == signature }
        check(start >= 0) { "Missing compiled method '$signature' in $className\n$output" }
        val end = ((start + 1) until lines.size).firstOrNull { isMethodDeclaration(lines[it]) }
            ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    fun invocation(token: String, opcode: String? = null): Evidence {
        require(opcode == null || opcode.startsWith("invoke")) {
            "Invocation opcode must begin with 'invoke': $opcode"
        }
        return Evidence.Invocation(token, opcode)
    }

    fun branch(opcode: String): Evidence = Evidence.Branch(opcode)

    fun constant(token: String): Evidence = Evidence.Constant(token)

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

    private fun instructions(method: String): List<Instruction> =
        method.lineSequence().mapNotNull { line ->
            val match = instructionLine.matchEntire(line) ?: return@mapNotNull null
            Instruction(
                offset = match.groupValues[1].toInt(),
                opcode = match.groupValues[2],
                operand = match.groupValues[3].trim()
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
        }

    private fun isMethodDeclaration(line: String): Boolean =
        line.startsWith("  ") &&
            !line.startsWith("   ") &&
            line.trimEnd().endsWith(";")
}
