package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Núcleo puro del FrameMetricsLogger (claude_proposal.md 2026-06-26): agrega duraciones de frame
 * por apartado y calcula % de jank, p50/p90/p99 y frames perdidos. Sin Android → tests JVM directos.
 *
 * El presupuesto de frame es 1/60 s = 16_666_667 ns. Un frame es jank si supera ese presupuesto.
 * "Frames perdidos" = deadlines de vsync incumplidos = floor((dur-1) / presupuesto).
 */
class FrameStatsAccumulatorTest {

    private val budgetNs = 16_666_667L
    private val ms = 1_000_000L

    private fun acc() = FrameStatsAccumulator(frameBudgetNanos = budgetNs)

    // Tolerancia = un bucket del histograma (0.25 ms por defecto), por la cuantización de percentiles.
    private val bucketToleranceMs = 0.30

    @Test
    fun emptyAccumulatorHasNoSections() {
        val a = acc()
        assertTrue(a.snapshot().isEmpty())
        assertNull(a.sectionStats("map"))
    }

    @Test
    fun smoothSectionHasNoJankNoDrops() {
        val a = acc()
        repeat(100) { a.record("map", 10 * ms) } // 10 ms < presupuesto
        val s = a.sectionStats("map")!!
        assertEquals(100L, s.frameCount)
        assertEquals(0L, s.jankFrames)
        assertEquals(0.0, s.jankPercent, 0.0001)
        assertEquals(0L, s.droppedFrames)
        assertEquals(10.0, s.p50Ms, bucketToleranceMs)
        assertEquals(10.0, s.p99Ms, bucketToleranceMs)
        assertEquals(10.0, s.worstMs, bucketToleranceMs)
    }

    @Test
    fun frameAtExactBudgetIsNotJank() {
        val a = acc()
        a.record("map", budgetNs) // exactamente en presupuesto → NO es jank
        val s = a.sectionStats("map")!!
        assertEquals(0L, s.jankFrames)
        assertEquals(0L, s.droppedFrames)
    }

    @Test
    fun jankFramesAndPercentCountedOverBudget() {
        val a = acc()
        repeat(90) { a.record("map", 10 * ms) }
        repeat(10) { a.record("map", 20 * ms) } // 20 ms > presupuesto → jank
        val s = a.sectionStats("map")!!
        assertEquals(100L, s.frameCount)
        assertEquals(10L, s.jankFrames)
        assertEquals(10.0, s.jankPercent, 0.0001)
    }

    @Test
    fun droppedFramesAreMissedVsyncDeadlines() {
        val a = acc()
        // 35 ms abarca >2 presupuestos de vsync → 2 deadlines perdidos en ese frame.
        a.record("map", 35 * ms)
        val s = a.sectionStats("map")!!
        assertEquals(1L, s.jankFrames)
        assertEquals(2L, s.droppedFrames)
    }

    @Test
    fun sectionsAreIsolated() {
        val a = acc()
        repeat(5) { a.record("map", 10 * ms) }
        repeat(3) { a.record("music", 30 * ms) }
        assertEquals(5L, a.sectionStats("map")!!.frameCount)
        assertEquals(0L, a.sectionStats("map")!!.jankFrames)
        assertEquals(3L, a.sectionStats("music")!!.frameCount)
        assertEquals(3L, a.sectionStats("music")!!.jankFrames)
        assertEquals(2, a.snapshot().size)
    }

    @Test
    fun percentilesAreMonotonic() {
        val a = acc()
        (1..100).forEach { a.record("map", it.toLong() * ms) } // 1..100 ms
        val s = a.sectionStats("map")!!
        assertTrue("p50<=p90", s.p50Ms <= s.p90Ms)
        assertTrue("p90<=p99", s.p90Ms <= s.p99Ms)
        assertTrue("p99<=worst", s.p99Ms <= s.worstMs + 0.0001)
        // p50 de 1..100 ms ≈ 50 ms (rango cercano por nearest-rank).
        assertEquals(50.0, s.p50Ms, 1.5)
        assertEquals(100.0, s.worstMs, bucketToleranceMs)
    }

    @Test
    fun percentilesStayWithinMeasuredRangeEvenForSlowSingleFrames() {
        val a = acc()
        for (duration in listOf(0L, 10L, 400L)) {
            a.record("map", duration * ms)
            val stats = a.sectionStats("map")!!
            assertEquals(stats.worstMs, stats.p50Ms, 0.0)
            assertEquals(stats.worstMs, stats.p99Ms, 0.0)
            a.reset()
        }
    }

    @Test
    fun rankAtLastFrameUsesExactWorstEvenWhenItOverflowsTheHistogram() {
        val a = acc()
        repeat(30) { a.record("map", 10 * ms) }
        a.record("map", 700 * ms)
        assertEquals(700.0, a.sectionStats("map")!!.p99Ms, 0.0)
    }

    @Test
    fun stageAveragesPerSection() {
        val a = acc()
        // 2 frames; layout 2+4 ms, draw 5+5 ms, gpu(approx) 1+3 ms.
        a.record("map", 10 * ms, layoutMeasureNanos = 2 * ms, drawNanos = 5 * ms, gpuNanos = 1 * ms)
        a.record("map", 12 * ms, layoutMeasureNanos = 4 * ms, drawNanos = 5 * ms, gpuNanos = 3 * ms)
        val s = a.sectionStats("map")!!
        assertEquals(2L, s.frameCount)
        assertEquals(3.0, s.avgLayoutMeasureMs, 0.0001) // (2+4)/2
        assertEquals(5.0, s.avgDrawMs, 0.0001)
        assertEquals(2.0, s.avgGpuMs, 0.0001)           // (1+3)/2
    }

    @Test
    fun totalOnlyRecordLeavesStageAveragesZero() {
        val a = acc()
        a.record("map", 10 * ms)
        val s = a.sectionStats("map")!!
        assertEquals(0.0, s.avgDrawMs, 0.0001)
    }

    @Test
    fun resetClearsEverything() {
        val a = acc()
        a.record("map", 10 * ms)
        a.reset()
        assertTrue(a.snapshot().isEmpty())
        assertNull(a.sectionStats("map"))
    }
}
