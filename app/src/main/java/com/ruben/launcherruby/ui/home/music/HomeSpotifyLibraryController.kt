package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.PopupSpotifyPlaylistsBinding
import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
import com.ruben.launcherruby.features.spotify.data.SpotifyPlaylist
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Owns one window and its collector; API work belongs to the visibility-scoped model. */
internal class HomeSpotifyLibraryController(
    private val activity: ComponentActivity,
    private val scope: CoroutineScope,
    private val views: HomeViews,
    private val profileId: () -> String,
    private val direction: SpotifyPopupDirection,
    private val modelProvider: () -> HomeSpotifyLibraryModel,
    private val themeName: () -> String
) {
    private val guard = DrivingActionGuard(activity)
    private var source: String? = null
    private var selectedProfile: String? = null
    private var popup: PopupWindow? = null
    private var binding: PopupSpotifyPlaylistsBinding? = null
    private var collector: Job? = null
    private var model: HomeSpotifyLibraryModel? = null
    private var destroyed = false
    private var appliedTheme: String? = null
    private fun isSpotify(pkg: String?) = pkg == "com.spotify.music" || pkg == "com.spotify.lite"
    fun bind() { views.btnSpotifyPlaylists?.setOnClickListener { if (popup != null) close() else requestOpen() } }
    fun onEnvironmentChanged(profileId: String, packageName: String?) {
        if (selectedProfile != profileId || source != packageName) close()
        selectedProfile = profileId; source = packageName
        views.btnSpotifyPlaylists?.isVisible = isSpotify(packageName)
        val theme = themeName()
        if (appliedTheme != theme) {
            appliedTheme = theme
            val color = MusicPanelContrastPolicy.safeForeground(ThemeManager.getThemeColors(theme).accent)
            views.btnSpotifyPlaylists?.imageTintList = ColorStateList.valueOf(color)
        }
    }
    private fun requestOpen() {
        if (destroyed || !isSpotify(source)) return
        val profile = profileId(); val packageName = source
        guard.runWhenStationary("elegir una playlist") {
            if (destroyed || source != packageName || profile != profileId() || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runWhenStationary
            open(profile)
        }
    }
    private fun open(profile: String) {
        if (popup != null || DrivingActionSignals.currentState() == DrivingState.MOVING) return
        val anchor=views.btnSpotifyPlaylists ?: return
        val decor=activity.window.decorView
        val frame=Rect(); decor.getWindowVisibleDisplayFrame(frame)
        val screen=IntArray(2); val window=IntArray(2)
        decor.getLocationOnScreen(screen); decor.getLocationInWindow(window)
        frame.offset(window[0]-screen[0],window[1]-screen[1])
        val location=IntArray(2); anchor.getLocationInWindow(location)
        val bounds=SpotifyPopupGeometry.calculate(SpotifyPopupRect(location[0],location[1],location[0]+anchor.width,location[1]+anchor.height),
            SpotifyPopupRect(frame.left,frame.top,frame.right,frame.bottom),direction,activity.resources.displayMetrics.density)
            ?: return toast(R.string.spotify_playlist_no_space)
        val ui=PopupSpotifyPlaylistsBinding.inflate(activity.layoutInflater)
        val theme=themeName(); val colors=ThemeManager.getThemeColors(theme)
        val foreground=if(theme=="Light") Color.BLACK else Color.WHITE
        val background=GradientDrawable().apply { setColor(colors.primary); cornerRadius=dp(16).toFloat(); setStroke(dp(1),colors.accent) }
        ui.root.background=background
        ui.root.clipToOutline=true
        listOf(ui.spotifyPlaylistContext,ui.spotifyPlaylistStatus,ui.spotifyPlaylistPrevious,ui.spotifyPlaylistNext,
            ui.spotifyPlaylistRefresh,ui.spotifyPlaylistClose).forEach { it.setTextColor(foreground) }
        val adapter=Rows(foreground) { id -> if (canInteract()) model?.select(id) }
        ui.spotifyPlaylistRows.layoutManager=LinearLayoutManager(activity)
        ui.spotifyPlaylistRows.adapter=adapter
        ui.spotifyPlaylistRows.itemAnimator=null
        val owner=model ?: modelProvider().also { model=it }
        binding=ui
        val windowPopup=PopupWindow(ui.root,bounds.width,bounds.height,true).apply {
            setBackgroundDrawable(background); isOutsideTouchable=true; elevation=0f; animationStyle=0
            setOnDismissListener { releaseWindow() }
        }
        popup=windowPopup
        ui.spotifyPlaylistPrevious.setOnClickListener { if(canInteract()) owner.previous() }
        ui.spotifyPlaylistNext.setOnClickListener { if(canInteract()) owner.next() }
        ui.spotifyPlaylistRefresh.setOnClickListener {
            if(canInteract()) {
                if(owner.state.value.showAccountAction) {
                    close()
                    activity.startActivity(Intent(activity,SettingsActivity::class.java)
                        .putExtra("settings_section","functions").putExtra("settings_tab","music"))
                } else owner.refresh()
            }
        }
        ui.spotifyPlaylistClose.setOnClickListener { close() }
        windowPopup.showAtLocation(decor,Gravity.TOP or Gravity.LEFT,bounds.x,bounds.y)
        owner.open(profile)
        collector=scope.launch { owner.state.collect { state ->
            if (popup !== windowPopup) return@collect
            if (!state.visible) {
                if(state.selectionAccepted) toast(R.string.spotify_playlist_accepted)
                close(); return@collect
            }
            render(ui,adapter,state)
        } }
    }
    private fun render(ui: PopupSpotifyPlaylistsBinding, adapter: Rows, state: SpotifyLibraryUiState) {
        ui.spotifyPlaylistContext.text=state.contextLabel
        val message=when {
            state.sending -> activity.getString(R.string.spotify_playlist_sending)
            state.loading -> activity.getString(R.string.spotify_playlist_loading)
            state.failure != null -> activity.getString(failureString(state.failure))
            state.rows.isEmpty() -> activity.getString(R.string.spotify_playlist_empty)
            else -> activity.getString(R.string.spotify_playlist_page,state.pageIndex+1,((state.total.toLong()+4)/5).coerceAtLeast(1).toInt())
        }
        ui.spotifyPlaylistStatus.text=if(state.showPreviousData) activity.getString(R.string.spotify_playlist_old,message) else message
        adapter.update(state.rows,state.canPlay && !state.loading && !state.sending)
        enable(ui.spotifyPlaylistPrevious,!state.loading && !state.sending && state.pageIndex>0)
        enable(ui.spotifyPlaylistNext,!state.loading && !state.sending && (state.pageIndex+1L)*5<state.total && (state.pageIndex+1L)*5<=100_000)
        enable(ui.spotifyPlaylistRefresh,!state.loading && !state.sending)
        ui.spotifyPlaylistRefresh.setText(if(state.showAccountAction) R.string.spotify_playlist_account else R.string.spotify_refresh)
        ui.spotifyPlaylistRefresh.textSize=if(state.showAccountAction) 14f else 16f
    }
    private fun failureString(failure: SpotifyFailure): Int = when(failure) {
        SpotifyFailure.NETWORK -> R.string.spotify_error_network
        SpotifyFailure.INVALID_RESPONSE -> R.string.spotify_error_response
        SpotifyFailure.RECONNECT_REQUIRED -> R.string.spotify_error_reconnect
        SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED -> R.string.spotify_play_permission
        SpotifyFailure.NO_ACTIVE_DEVICE -> R.string.spotify_no_active_device
        SpotifyFailure.NOT_FOUND -> R.string.spotify_playlist_missing
        SpotifyFailure.FORBIDDEN -> R.string.spotify_error_forbidden
        SpotifyFailure.RATE_LIMITED -> R.string.spotify_error_rate
        SpotifyFailure.STORAGE -> R.string.spotify_error_storage
        else -> R.string.spotify_error_response
    }
    private fun enable(view: View, enabled: Boolean) { view.isEnabled=enabled; view.alpha=if(enabled) 1f else .45f }
    private fun canInteract(): Boolean {
        if (destroyed || popup == null || selectedProfile != profileId() || !isSpotify(source)) { close(); return false }
        if (DrivingActionSignals.currentState() == DrivingState.MOVING) { close(); return false }
        return true
    }
    fun onDrivingStateChanged() { if(popup != null && DrivingActionSignals.currentState()==DrivingState.MOVING) close() }
    fun onPause() { close() }
    fun close() {
        guard.close()
        val window=popup
        if (window != null) { popup=null; window.dismiss() }
        releaseWindow()
    }
    private fun releaseWindow() {
        popup=null; collector?.cancel(); collector=null; model?.close()
        binding?.spotifyPlaylistRows?.adapter=null; binding=null
    }
    fun destroy() { destroyed=true; close(); views.btnSpotifyPlaylists?.setOnClickListener(null); model=null }
    private fun toast(id: Int) { Toast.makeText(activity.applicationContext,id,Toast.LENGTH_SHORT).show() }
    private fun dp(value: Int) = (value*activity.resources.displayMetrics.density+.5f).toInt()
    private inner class Rows(private val color: Int,private val select: (String)->Unit) : RecyclerView.Adapter<Rows.Holder>() {
        private var items: List<SpotifyPlaylist?> = emptyList()
        private var enabled=false
        inner class Holder(val text: TextView): RecyclerView.ViewHolder(text)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(TextView(parent.context).apply {
            layoutParams=RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(64)); gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(16),0,dp(16),0); textSize=18f; setTextColor(color); maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END
            val typed=android.util.TypedValue(); context.theme.resolveAttribute(android.R.attr.selectableItemBackground,typed,true)
            setBackgroundResource(typed.resourceId)
        })
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item=items[position]; holder.text.text=item?.name ?: activity.getString(R.string.spotify_playlist_unavailable)
            enable(holder.text,enabled && item!=null)
            holder.text.setOnClickListener { if(enabled && item!=null) select(item.id) }
        }
        fun update(rows: List<SpotifyPlaylist?>, canSelect: Boolean) {
            if (items === rows && enabled==canSelect) return
            items=rows; enabled=canSelect; notifyDataSetChanged()
        }
    }
}
