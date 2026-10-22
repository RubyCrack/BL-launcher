package com.ruben.launcherruby.ui.adapters

import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppsAdapterRuntimeTest {
    private val app = AppInfo("First", "test.package", "test.package.First")
    private val other = app.copy(label = "Second", activityName = "test.package.Second")

    @Test fun aPackageIconChangeRebindsOnlyItsOwnDrawerRow() {
        val otherPackage = other.copy(packageName = "test.other", activityName = "test.other.Main")
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var adapter: AppsAdapter
            val changedRows = mutableListOf<Int>()
            val observer = object : RecyclerView.AdapterDataObserver() {
                override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) {
                    changedRows.addAll(positionStart until positionStart + itemCount)
                }
            }
            val committed = CompletableDeferred<Unit>()
            try {
                scenario.onActivity { activity ->
                    adapter = AppsAdapter(listOf(app, otherPackage), activity.lifecycleScope) {}
                    activity.setContentView(RecyclerView(activity).apply {
                        layoutManager = GridLayoutManager(activity, 4)
                        this.adapter = adapter
                    })
                    adapter.registerAdapterDataObserver(observer)
                    adapter.submitList(listOf(app.copy(iconRevision = 1L), otherPackage)) { committed.complete(Unit) }
                }
                runBlocking { withTimeout(5_000L) { committed.await() } }
                scenario.onActivity {
                    assertEquals(listOf(0), changedRows)
                    assertEquals(app.componentStableId(), adapter.getItemId(0))
                    assertEquals(otherPackage.componentStableId(), adapter.getItemId(1))
                }
            } finally { scenario.onActivity { adapter.unregisterAdapterDataObserver(observer) } }
        }
    }

    @Test fun rapidInventoryUpdatesCommitTheLatestListWithDistinctComponentIds() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var adapter: AppsAdapter
            val committed = CompletableDeferred<Unit>()
            val latest = listOf(other, app.copy(label = "Renamed"))
            scenario.onActivity { activity ->
                adapter = AppsAdapter(listOf(app), activity.lifecycleScope) {}
                adapter.submitList(List(100) { app.copy(activityName = "test.package.Activity$it") })
                adapter.submitList(latest) { committed.complete(Unit) }
            }
            runBlocking { withTimeout(5_000L) { committed.await() } }
            scenario.onActivity {
                assertEquals(latest, adapter.currentList)
                assertEquals(2, adapter.itemCount)
                assertNotEquals(adapter.getItemId(0), adapter.getItemId(1))
                assertEquals(other.componentStableId(), adapter.getItemId(0))
            }
        }
    }
}
