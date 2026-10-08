package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.PopupSpotifyPlaylistsBinding
import com.ruben.launcherruby.databinding.ItemSpotifyPlaylistBinding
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
        if (bounds.compact) {
            ui.spotifyPlaylistContext.layoutParams=ui.spotifyPlaylistContext.layoutParams.apply { height=dp(44) }
            ui.spotifyPlaylistStatus.layoutParams=ui.spotifyPlaylistStatus.layoutParams.apply { height=dp(24) }
            ui.spotifyPlaylistActions.layoutParams=ui.spotifyPlaylistActions.layoutParams.apply { height=dp(48) }
        }
        val theme=themeName(); val colors=ThemeManager.getThemeColors(theme)
        val foreground=if(theme=="Light") Color.BLACK else Color.WHITE
        val background=GradientDrawable().apply { setColor(colors.primary); cornerRadius=dp(16).toFloat(); setStroke(dp(1),colors.accent) }
        ui.root.background=background
        ui.root.clipToOutline=true
        listOf(ui.spotifyPlaylistContext,ui.spotifyPlaylistStatus,ui.spotifyPlaylistRefresh,ui.spotifyPlaylistClose)
            .forEach { it.setTextColor(foreground) }
        val adapter=Rows(foreground,colors,bounds.compact) { id -> if (canInteract()) model?.select(id) }
        val grid=GridLayoutManager(activity,2)
        ui.spotifyPlaylistRows.layoutManager=grid
        ui.spotifyPlaylistRows.adapter=adapter
        ui.spotifyPlaylistRows.itemAnimator=null
        ui.spotifyPlaylistRows.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                val gap=dp(if(bounds.compact) 4 else 8); outRect.set(gap,gap,gap,gap)
            }
        })
        val owner=model ?: modelProvider().also { model=it }
        ui.spotifyPlaylistRows.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            private var userScrolling=false
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState==RecyclerView.SCROLL_STATE_DRAGGING) userScrolling=true
                if (newState==RecyclerView.SCROLL_STATE_IDLE) userScrolling=false
            }
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (userScrolling && dy>0 && grid.findLastVisibleItemPosition()>=adapter.itemCount-1 && canInteract()) {
                    owner.loadMore()
                }
            }
        })
        binding=ui
        val windowPopup=PopupWindow(ui.root,bounds.width,bounds.height,true).apply {
            setBackgroundDrawable(background); isOutsideTouchable=true; elevation=0f; animationStyle=0
            setOnDismissListener { releaseWindow() }
        }
        popup=windowPopup
        ui.spotifyPlaylistRefresh.setOnClickListener {
            if(canInteract()) {
                if(owner.state.value.showAccountAction) {
                    close()
                    activity.startActivity(Intent(activity,SettingsActivity::class.java)
                        .putExtra("settings_section","functions").putExtra("settings_tab","music"))
                } else {
                    owner.refresh()
                    ui.spotifyPlaylistRows.scrollToPosition(0)
                }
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
            state.nextOffset != null -> activity.getString(R.string.spotify_playlist_count,state.rows.size,state.total)
            else -> activity.getString(R.string.spotify_playlist_count_complete,state.rows.size)
        }
        ui.spotifyPlaylistStatus.text=if(state.showPreviousData) activity.getString(R.string.spotify_playlist_old,message) else message
        adapter.update(state.rows,state.currentPlaylistId,state.canPlay && !state.loading && !state.sending)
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
        binding?.spotifyPlaylistRows?.clearOnScrollListeners()
        binding?.spotifyPlaylistRows?.adapter=null; binding=null
    }
    fun destroy() { destroyed=true; close(); views.btnSpotifyPlaylists?.setOnClickListener(null); model=null }
    private fun toast(id: Int) { Toast.makeText(activity.applicationContext,id,Toast.LENGTH_SHORT).show() }
    private fun dp(value: Int) = (value*activity.resources.displayMetrics.density+.5f).toInt()
    private inner class Rows(private val color: Int,private val colors: ThemeManager.ThemeColors,private val compact: Boolean,
        private val select: (String)->Unit) : RecyclerView.Adapter<Rows.Holder>() {
        private var items: List<SpotifyPlaylist?> = emptyList()
        private var enabled=false
        private var currentId: String? = null
        private val selectedSurface=ColorUtils.blendARGB(colors.secondary,colors.accent,.10f)
        private val iconColor=colors.accent.takeIf { ColorUtils.calculateContrast(it,colors.secondary)>=3.0 &&
            ColorUtils.calculateContrast(it,selectedSurface)>=3.0 } ?: color
        inner class Holder(val ui: ItemSpotifyPlaylistBinding): RecyclerView.ViewHolder(ui.root) {
            val ordinary=tileBackground(false)
            val selected=tileBackground(true)
        }
        private fun tileBackground(selected: Boolean): RippleDrawable {
            val surface=if(selected) selectedSurface else colors.secondary
            val stroke=if(selected) iconColor else ColorUtils.blendARGB(colors.secondary,color,.18f)
            val shape=GradientDrawable().apply {
                setColor(surface); cornerRadius=dp(12).toFloat()
                setStroke(dp(if(selected) 2 else 1),stroke)
            }
            return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color,24)),shape,null)
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ui=ItemSpotifyPlaylistBinding.inflate(activity.layoutInflater,parent,false)
            if (compact) {
                ui.root.layoutParams=ui.root.layoutParams.apply { height=dp(84) }
                val iconRow=ui.spotifyFolderIcon.parent as View
                iconRow.layoutParams=iconRow.layoutParams.apply { height=dp(20) }
                ui.spotifyFolderIcon.layoutParams=ui.spotifyFolderIcon.layoutParams.apply { height=dp(20) }
            }
            ui.spotifyFolderName.setTextColor(color); ui.spotifyFolderCurrent.setTextColor(color)
            ui.spotifyFolderIcon.imageTintList=ColorStateList.valueOf(iconColor)
            return Holder(ui)
        }
        override fun getItemCount() = items.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item=items[position]; val current=item!=null && item.id==currentId
            val name=item?.name ?: activity.getString(R.string.spotify_playlist_unavailable)
            holder.ui.spotifyFolderName.text=name
            holder.ui.spotifyFolderCurrent.visibility=if(current) View.VISIBLE else View.INVISIBLE
            holder.ui.root.background=if(current) holder.selected else holder.ordinary
            holder.ui.root.isSelected=current
            holder.ui.root.contentDescription=if(current) activity.getString(R.string.spotify_playlist_current_accessibility,name) else name
            enable(holder.ui.root,enabled && item!=null)
            holder.ui.root.setOnClickListener { if(enabled && item!=null) select(item.id) }
        }
        fun update(rows: List<SpotifyPlaylist?>, current: String?, canSelect: Boolean) {
            if (items === rows && enabled==canSelect && currentId==current) return
            items=rows; enabled=canSelect; currentId=current; notifyDataSetChanged()
        }
    }
}
