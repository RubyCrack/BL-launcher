package com.ruben.launcherruby.hardware.apps

import com.ruben.launcherruby.models.AppInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppRegistryCacheTest {
    private val original = AppInfo("App", "com.example.app", "com.example.app.Main")

    @Test fun packageChangeDuringDiscoveryCannotPublishAnOutdatedScan() = runBlocking {
        val cache = AppRegistryCache()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var scans = 0
        val loading = async {
            cache.load {
                if (++scans == 1) {
                    started.complete(Unit)
                    release.await()
                    listOf(original)
                } else {
                    assertNull(cache.state.value)
                    listOf(original.copy(label = "Updated"))
                }
            }
        }
        started.await()
        cache.invalidate(original.packageName)
        release.complete(Unit)

        assertEquals("Updated", loading.await().single().label)
        assertEquals(2, scans)
        assertEquals(1L, cache.state.value!!.single().iconRevision)
        assertEquals(cache.state.value, cache.load { error("Clean registry must not scan") })
    }

    @Test fun unchangedLabelsStillPublishTheAffectedPackagesNewIconRevision() = runBlocking {
        val cache = AppRegistryCache()
        val other = original.copy(packageName = "com.example.other")
        val before = cache.load { listOf(original, other) }
        cache.invalidate(original.packageName)
        val after = cache.load { listOf(original, other) }

        assertNotEquals(before, after)
        assertFalse(AppInfo.DIFF_CALLBACK.areContentsTheSame(before[0], after[0]))
        assertEquals(before[1], after[1])
    }

    @Test fun concurrentCallersShareDiscovery() = runBlocking {
        val cache = AppRegistryCache()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            cache.load {
                started.complete(Unit)
                release.await()
                listOf(original)
            }
        }
        started.await()
        val second = async { cache.load { error("A second scan must not start") } }
        release.complete(Unit)
        assertEquals(first.await(), second.await())
    }
}
