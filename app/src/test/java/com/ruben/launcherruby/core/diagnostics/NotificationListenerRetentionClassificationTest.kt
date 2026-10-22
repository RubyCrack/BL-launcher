package com.ruben.launcherruby.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import shark.GcRoot
import shark.HeapAnalysisSuccess
import shark.HeapAnalyzer
import shark.HeapGraph
import shark.HprofRecord.HeapDumpRecord.GcRootRecord
import shark.HprofRecord.HeapDumpRecord.ObjectRecord.ClassDumpRecord
import shark.HprofRecord.HeapDumpRecord.ObjectRecord.ClassDumpRecord.FieldRecord
import shark.HprofRecord.HeapDumpRecord.ObjectRecord.ClassDumpRecord.StaticFieldRecord
import shark.HprofRecord.HeapDumpRecord.ObjectRecord.InstanceDumpRecord
import shark.HprofRecord.LoadClassRecord
import shark.HprofRecord.StringRecord
import shark.HprofWriter
import shark.LeakingObjectFinder
import shark.OnAnalysisProgressListener
import shark.PrimitiveType.Companion.REFERENCE_HPROF_TYPE
import shark.ValueHolder.ReferenceHolder

class NotificationListenerRetentionClassificationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun nativeBinderRootRemainsVisibleAsALibraryLeak() {
        val analysis = analyze(GcRoot.JniGlobal(200L, 0L))
        assertEquals(1, analysis.libraryLeaks.size)
        assertTrue(analysis.applicationLeaks.isEmpty())
    }

    @Test fun applicationStaticRetentionIsNotReclassifiedAsAFrameworkLeak() {
        val analysis = analyze(GcRoot.StickyClass(103L))
        assertEquals(1, analysis.applicationLeaks.size)
        assertTrue(analysis.libraryLeaks.isEmpty())
    }

    @Test fun applicationPathWinsEvenWhenTheNativeRootAlsoRetainsTheWrapper() {
        val analysis = analyze(GcRoot.JniGlobal(200L, 0L), GcRoot.StickyClass(103L))
        assertEquals(1, analysis.applicationLeaks.size)
        assertTrue(analysis.libraryLeaks.isEmpty())
    }

    private fun analyze(vararg roots: GcRoot): HeapAnalysisSuccess {
        val file = temporary.newFile()
        HprofWriter.openWriterFor(file).use { writer ->
            val names = listOf("java.lang.Object",
                "android.service.notification.NotificationListenerService\$NotificationListenerWrapper",
                "com.ruben.launcherruby.core.notifications.NotificationReceiver", "example.ApplicationCache")
            names.forEachIndexed { index, name ->
                writer.write(StringRecord(index + 1L, name))
                writer.write(LoadClassRecord(index + 1, index + 100L, 0, index + 1L))
            }
            writer.write(StringRecord(5L, "this\$0"))
            writer.write(StringRecord(6L, "wrapper"))
            names.indices.forEach { index ->
                writer.write(ClassDumpRecord(
                    id = index + 100L, stackTraceSerialNumber = 0,
                    superclassId = if (index == 0) 0L else 100L,
                    classLoaderId = 0L, signersId = 0L, protectionDomainId = 0L, instanceSize = 8,
                    staticFields = if (index == 3) listOf(StaticFieldRecord(6L, REFERENCE_HPROF_TYPE, ReferenceHolder(200L))) else emptyList(),
                    fields = if (index == 1) listOf(FieldRecord(5L, REFERENCE_HPROF_TYPE)) else emptyList()
                ))
            }
            writer.write(InstanceDumpRecord(200L, 0, 101L, writer.valuesToBytes(listOf(ReferenceHolder(201L)))))
            writer.write(InstanceDumpRecord(201L, 0, 102L, byteArrayOf()))
            roots.forEach { writer.write(GcRootRecord(it)) }
        }
        val analysis = HeapAnalyzer(object : OnAnalysisProgressListener {
            override fun onAnalysisProgress(step: OnAnalysisProgressListener.Step) = Unit
        }).analyze(
            heapDumpFile = file,
            leakingObjectFinder = object : LeakingObjectFinder {
                override fun findLeakingObjectIds(graph: HeapGraph): Set<Long> = setOf(201L)
            },
            referenceMatchers = NotificationListenerLeakMatcher.forSdk(28),
            computeRetainedHeapSize = false,
            objectInspectors = emptyList()
        )
        assertTrue("Heap analysis failed: $analysis", analysis is HeapAnalysisSuccess)
        return analysis as HeapAnalysisSuccess
    }
}
