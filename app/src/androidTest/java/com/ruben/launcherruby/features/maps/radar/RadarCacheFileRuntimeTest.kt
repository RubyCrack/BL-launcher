package com.ruben.launcherruby.features.maps.radar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadarCacheFileRuntimeTest {
    @Test fun multipleStoresKeepAllZonesAndRecoverTheFileOnAndroid() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "radar-cache-test-${UUID.randomUUID()}")
        assertTrue(directory.mkdirs())
        val executor = Executors.newFixedThreadPool(4)
        try {
            val stores = List(4) { RadarCacheStore(directory) }
            stores.forEach { assertNull(it.findNearest(0.0, 0.0, NOW_MS)) }
            val ready = CountDownLatch(4)
            val start = CountDownLatch(1)
            val futures = stores.mapIndexed { index, store ->
                executor.submit<Boolean> {
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    val latitude = index * 0.2
                    store.put(RadarCacheZone(latitude, 0.0, NOW_MS,
                        listOf(RadarRecord(index + 1L, latitude, 0.0, "Test radar"))))
                }
            }
            try { assertTrue(ready.await(5, TimeUnit.SECONDS)) } finally { start.countDown() }
            futures.forEach { assertTrue(it.get(5, TimeUnit.SECONDS)) }
            for (index in 0..3) {
                assertEquals(index + 1L,
                    requireNotNull(stores[0].findNearest(index * 0.2, 0.0, NOW_MS)).zone.records.single().id)
            }
            val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
            val recovery = File(directory, RadarCacheStore.RECOVERY_FILE_NAME)
            primary.copyTo(recovery)
            primary.writeText("broken")
            assertEquals(1L, requireNotNull(stores[0].findNearest(0.0, 0.0, NOW_MS)).zone.records.single().id)
            assertNotEquals("broken", primary.readText())
            primary.copyTo(recovery)
            val valid = primary.readBytes()
            val damaged = valid.copyOf()
            damaged[damaged.indexOf('T'.code.toByte())] = 0xff.toByte()
            primary.writeBytes(damaged)
            assertNotNull(stores[0].findNearest(0.0, 0.0, NOW_MS))
            assertArrayEquals(valid, primary.readBytes())
            assertFalse(recovery.exists())
            assertFalse(File(directory, RadarCacheStore.TEMPORARY_FILE_NAME).exists())
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
            assertTrue(directory.deleteRecursively())
        }
    }

    private companion object { const val NOW_MS = 1_800_000_000_000L }
}
