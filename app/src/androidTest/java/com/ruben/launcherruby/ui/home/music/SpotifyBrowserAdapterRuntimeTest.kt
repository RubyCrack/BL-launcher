package com.ruben.launcherruby.ui.home.music

import android.graphics.Color
import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.features.spotify.data.SpotifyPlaylist
import com.ruben.launcherruby.features.spotify.data.SpotifyTrackItem
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpotifyBrowserAdapterRuntimeTest {
    @Test fun invalidatedTrackRowCannotPlayThePreviousPosition() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            val first = SpotifyTrackItem("1111111111111111111111", "First", "Artist", 60_000)
            val second = SpotifyTrackItem("2222222222222222222222", "Second", "Artist", 60_000)
            val selected = mutableListOf<Int>()
            lateinit var adapter: SpotifyTrackAdapter
            lateinit var rows: RecyclerView
            scenario.onActivity { activity ->
                adapter = SpotifyTrackAdapter(Color.WHITE, Color.BLACK, activity.lifecycleScope, { _, _ -> null }, select=selected::add)
                adapter.update(listOf(first, second), null, true)
                rows = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    this.adapter = adapter
                }
                activity.setContentView(rows)
            }
            awaitRow(scenario, rows)
            scenario.onActivity {
                val old = rows.findViewHolderForAdapterPosition(0)!!
                adapter.update(listOf(second, first), null, true)
                assertEquals(RecyclerView.NO_POSITION, old.adapterPosition)
                old.itemView.performClick()
                assertTrue("A row awaiting rebind must not dispatch a track index", selected.isEmpty())
            }
            awaitRow(scenario, rows)
            scenario.onActivity {
                rows.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
                assertEquals(listOf(0), selected)
            }
        }
    }

    @Test fun invalidatedPlaylistRowCannotOpenItsPreviouslyBoundPlaylist() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            val first = SpotifyPlaylist("1111111111111111111111", "First")
            val second = SpotifyPlaylist("2222222222222222222222", "Second")
            val selected = mutableListOf<String>()
            lateinit var adapter: SpotifyPlaylistAdapter
            lateinit var rows: RecyclerView
            scenario.onActivity { activity ->
                adapter = SpotifyPlaylistAdapter(activity, Color.WHITE, ThemeManager.getThemeColors("Dark"),
                    activity.lifecycleScope, { _, _ -> null }, selected::add)
                adapter.update(listOf(first, second), null, true)
                rows = RecyclerView(activity).apply {
                    layoutManager = LinearLayoutManager(activity)
                    this.adapter = adapter
                }
                activity.setContentView(rows)
            }
            try {
                awaitRow(scenario, rows)
                scenario.onActivity {
                    val old = rows.findViewHolderForAdapterPosition(0)!!
                    adapter.update(listOf(second), null, true)
                    assertEquals(RecyclerView.NO_POSITION, old.adapterPosition)
                    old.itemView.performClick()
                    assertTrue("A removed playlist must not be dispatched by its old row", selected.isEmpty())
                }
                awaitRow(scenario, rows)
                scenario.onActivity {
                    rows.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
                    assertEquals(listOf(second.id), selected)
                }
            } finally { scenario.onActivity { adapter.clear() } }
        }
    }

    private fun awaitRow(scenario: ActivityScenario<MapSettingsTestActivity>, rows: RecyclerView) {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        do {
            var bound = false
            scenario.onActivity { bound = rows.findViewHolderForAdapterPosition(0)?.adapterPosition == 0 }
            if (bound) return
            SystemClock.sleep(10L)
        } while (SystemClock.elapsedRealtime() < deadline)
        fail("RecyclerView did not bind the current first row")
    }
}
