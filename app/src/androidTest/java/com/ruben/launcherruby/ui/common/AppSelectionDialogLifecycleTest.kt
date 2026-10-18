package com.ruben.launcherruby.ui.common

import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.databinding.DialogAppSelectionBinding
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
    @Test fun dismissDetachesAdapterAndCancelsItsPendingWork() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            lateinit var binding: DialogAppSelectionBinding
            lateinit var pending: Job
            var ownerCleared = false
            scenario.onActivity { activity ->
                binding = DialogAppSelectionBinding.inflate(activity.layoutInflater)
                val adapter = AppSelectionAdapter(emptyList()) { _, _ -> }
                val scope = AppSelectionAdapter::class.java.getDeclaredField("adapterScope")
                    .apply { isAccessible = true }.get(adapter) as CoroutineScope
                pending = scope.launch(start = CoroutineStart.UNDISPATCHED) { CompletableDeferred<Unit>().await() }
                binding.rvAppList.layoutManager = LinearLayoutManager(activity)
                binding.rvAppList.adapter = adapter
                val dialog = AlertDialog.Builder(activity).setView(binding.root).create()
                dialog.onAppSelectionDismissed(binding) { ownerCleared = true }
                dialog.show()
                assertTrue(pending.isActive)
                dialog.dismiss()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity {
                assertNull(binding.rvAppList.adapter)
                assertTrue(pending.isCancelled)
                assertTrue(ownerCleared)
            }
        }
    }
}
