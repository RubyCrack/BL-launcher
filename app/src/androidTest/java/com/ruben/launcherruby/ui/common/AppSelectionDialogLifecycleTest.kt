package com.ruben.launcherruby.ui.common

import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.adapters.AppSelectionAdapter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppSelectionDialogLifecycleTest {
    @Test fun rapidTapsCommitOnlyOneChoiceBeforeDismissCallbackRuns() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            val selections = mutableListOf<String>()
            lateinit var list: RecyclerView
            scenario.onActivity { activity ->
                val dialog = requireNotNull(AppSelectionDialog.show(
                    activity = activity,
                    title = "Apps",
                    options = listOf("Maps" to "test.maps", "Music" to "test.music"),
                    onSelect = { _, pkg -> selections += pkg }
                ))
                list = requireNotNull(dialog.findViewById(R.id.rvAppList))
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
                val second = requireNotNull(list.findViewHolderForAdapterPosition(1)).itemView
                first.performClick()
                second.performClick()
                assertEquals(listOf("test.maps"), selections)
            }
        }
    }

    @Test fun dismissDetachesAdapterAndCancelsItsPendingWork() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var list: RecyclerView
            lateinit var pending: Job
            var ownerCleared = false
            scenario.onActivity { activity ->
                val dialog = AppSelectionDialog.show(
                    activity = activity,
                    title = "Apps",
                    options = emptyList(),
                    onSelect = { _, _ -> },
                    onDismiss = { ownerCleared = true }
                )!!
                list = dialog.findViewById(R.id.rvAppList)!!
                val adapter = list.adapter as AppSelectionAdapter
                val scope = AppSelectionAdapter::class.java.getDeclaredField("adapterScope")
                    .apply { isAccessible = true }.get(adapter) as CoroutineScope
                pending = scope.launch(start = CoroutineStart.UNDISPATCHED) { CompletableDeferred<Unit>().await() }
                assertTrue(pending.isActive)
                dialog.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertNull(list.adapter)
                assertTrue(pending.isCancelled)
                assertTrue(ownerCleared)
            }
        }
    }
}
