package com.ruben.launcherruby.ui.home.music

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.PopupWindow
import android.widget.Toast
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.ui.common.SpotifyIconResolver
import androidx.activity.ComponentActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.PopupSpotifyPlaylistsBinding
import com.ruben.launcherruby.features.spotify.auth.SpotifyFailure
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
    private val guard=DrivingActionGuard(activity)
    private var source: String?=null
    private var selectedProfile: String?=null
    private var selectedTab=SpotifyLibraryTab.PLAYLISTS
    private var popup: PopupWindow?=null
    private var binding: PopupSpotifyPlaylistsBinding?=null
    private var collector: Job?=null
    private var model: HomeSpotifyLibraryModel?=null
    private var destroyed=false
    private var appliedTheme: String?=null
    private fun isSpotify(pkg: String?)=pkg=="com.spotify.music" || pkg=="com.spotify.lite"
    fun bind() { views.btnSpotifyPlaylists?.setOnClickListener { if(popup!=null) close() else requestOpen() } }
    fun onEnvironmentChanged(profileId: String, packageName: String?) {
        if(selectedProfile!=profileId || source!=packageName) { close(); selectedTab=SpotifyLibraryTab.PLAYLISTS }
        selectedProfile=profileId; source=packageName
        views.btnSpotifyPlaylists?.isVisible=isSpotify(packageName)
        val theme=themeName()
        if(appliedTheme!=theme) {
            appliedTheme=theme
            val color=MusicPanelContrastPolicy.safeForeground(ThemeManager.getThemeColors(theme).accent)
            views.btnSpotifyPlaylists?.imageTintList=ColorStateList.valueOf(color)
        }
    }
    private fun requestOpen() {
        if(destroyed || !isSpotify(source)) return
        val profile=profileId(); val packageName=source
        guard.runWhenStationary("consultar Spotify") {
            if(destroyed || source!=packageName || profile!=profileId() ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@runWhenStationary
            open(profile)
        }
    }
    private fun placement(tab: SpotifyLibraryTab): SpotifyPopupBounds? {
        val anchor=views.btnSpotifyPlaylists ?: return null
        val decor=activity.window.decorView
        val frame=Rect(); decor.getWindowVisibleDisplayFrame(frame)
        val screen=IntArray(2); val window=IntArray(2)
        decor.getLocationOnScreen(screen); decor.getLocationInWindow(window)
        frame.offset(window[0]-screen[0],window[1]-screen[1])
        val location=IntArray(2); anchor.getLocationInWindow(location)
        return SpotifyPopupGeometry.calculate(SpotifyPopupRect(location[0],location[1],location[0]+anchor.width,location[1]+anchor.height),
            SpotifyPopupRect(frame.left,frame.top,frame.right,frame.bottom),direction,activity.resources.displayMetrics.density,tab)
    }
    private fun open(profile: String) {
        if(popup!=null || DrivingActionSignals.currentState()==DrivingState.MOVING) return
        val bounds=placement(selectedTab) ?: return toast(R.string.spotify_playlist_no_space)
        val ui=PopupSpotifyPlaylistsBinding.inflate(activity.layoutInflater)
        val theme=themeName(); val colors=ThemeManager.getThemeColors(theme)
        val foreground=if(theme=="Light") Color.BLACK else Color.WHITE
        val background=GradientDrawable().apply { setColor(colors.primary); cornerRadius=dp(16).toFloat(); setStroke(dp(1),ColorUtils.blendARGB(colors.primary,foreground,.18f)) }
        ui.root.background=background; ui.root.clipToOutline=true
        listOf(ui.spotifyPlaylistContext,ui.spotifyPlaylistStatus,ui.spotifyLibraryTab,ui.spotifyQueueTab).forEach { it.setTextColor(foreground) }
        val secondaryText=ColorUtils.blendARGB(colors.primary,foreground,.8f)
        ui.spotifyPlaylistStatus.setTextColor(secondaryText)
        ui.spotifyQueueArtist.setTextColor(secondaryText)
        ui.spotifyCurrentLabel.setTextColor(foreground)
        ui.spotifyBrowserBrand.setImageResource(SpotifyIconResolver.drawableFor("com.spotify.music",theme) ?: R.drawable.ic_spotify_dark)
        ui.spotifyPlaylistClose.imageTintList=ColorStateList.valueOf(foreground)
        ui.spotifyPlaylistClose.tooltipText=ui.spotifyPlaylistClose.contentDescription
        ui.spotifyBrowserTabs.background=GradientDrawable().apply {
            setColor(ColorUtils.blendARGB(colors.primary,foreground,.05f)); cornerRadius=dp(10).toFloat()
            setStroke(dp(1),ColorUtils.blendARGB(colors.primary,foreground,.12f))
        }
        val currentSurface=GradientDrawable().apply {
            setColor(ColorUtils.blendARGB(colors.primary,foreground,.07f)); cornerRadius=dp(12).toFloat()
            setStroke(dp(1),ColorUtils.blendARGB(colors.primary,foreground,.14f))
        }
        ui.spotifyPlaylistRefresh.setTextColor(foreground)
        ui.spotifyPlaylistRefresh.background=actionButtonBackground(colors,foreground,false)
        ui.spotifyPlaylistRefresh.compoundDrawablePadding=dp(8)
        ui.spotifyPlaylistRefresh.tooltipText=ui.spotifyPlaylistRefresh.contentDescription

        ui.spotifyQueueNext.setTextColor(foreground)
        ui.spotifyQueueNext.background=actionButtonBackground(colors,foreground,true)
        ui.spotifyQueueNext.compoundDrawablePadding=dp(8)
        ui.spotifyQueueNext.tooltipText=ui.spotifyQueueNext.contentDescription
        actionIcon(ui.spotifyQueueNext,R.drawable.ic_radio_next,foreground)
        listOf(ui.spotifyLibraryTab,ui.spotifyQueueTab).forEach { it.background=tabBackground(colors,foreground) }
        val playlists=SpotifyPlaylistAdapter(activity,foreground,colors,placement(SpotifyLibraryTab.PLAYLISTS)?.compact ?: true) {
            id -> if(canInteract()) model?.select(id)
        }
        val queue=SpotifyQueueAdapter(foreground,colors.primary)
        val owner=model ?: modelProvider().also { model=it }
        val tabTypeface=ui.spotifyLibraryTab.typeface
        var renderedTab=selectedTab
        fun configureTab(tab: SpotifyLibraryTab, size: SpotifyPopupBounds) {
            val isQueue=tab==SpotifyLibraryTab.QUEUE
            ui.spotifyPlaylistRows.clearOnScrollListeners()
            while(ui.spotifyPlaylistRows.itemDecorationCount>0) ui.spotifyPlaylistRows.removeItemDecorationAt(0)
            ui.spotifyPlaylistRows.adapter=null
            ui.root.tag=size.compact
            ui.spotifyBrowserNavigation.layoutParams=ui.spotifyBrowserNavigation.layoutParams.apply { height=dp(if(size.compact) 48 else 56) }
            ui.spotifyBrowserHeader.background=if(isQueue) currentSurface else null
            ui.spotifyBrowserHeader.layoutParams=ui.spotifyBrowserHeader.layoutParams.apply {
                height=dp(if(isQueue) { if(size.compact) 60 else 72 } else { if(size.compact) 24 else 56 })
            }
            ui.spotifyCurrentLabel.layoutParams=ui.spotifyCurrentLabel.layoutParams.apply { height=dp(if(size.compact) 16 else 20) }
            ui.spotifyPlaylistContext.textSize=if(isQueue) { if(size.compact) 18f else 22f } else { if(size.compact) 16f else 20f }
            ui.spotifyPlaylistStatus.layoutParams=ui.spotifyPlaylistStatus.layoutParams.apply { height=dp(24) }
            ui.spotifyPlaylistActions.layoutParams=ui.spotifyPlaylistActions.layoutParams.apply { height=dp(if(size.compact) 48 else 56) }
            ui.spotifyPlaylistContext.maxLines=if(isQueue || size.compact) 1 else 2
            ui.spotifyQueueNext.isVisible=isQueue
            ui.spotifyLibraryTab.isSelected=!isQueue; ui.spotifyQueueTab.isSelected=isQueue
            ui.spotifyLibraryTab.setTextColor(if(!isQueue) foreground else secondaryText)
            ui.spotifyQueueTab.setTextColor(if(isQueue) foreground else secondaryText)
            ui.spotifyLibraryTab.setTypeface(tabTypeface,if(isQueue) android.graphics.Typeface.NORMAL else android.graphics.Typeface.BOLD)
            ui.spotifyQueueTab.setTypeface(tabTypeface,if(isQueue) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            ui.spotifyPlaylistRows.itemAnimator=null
            if(isQueue) {
                ui.spotifyPlaylistRows.layoutManager=LinearLayoutManager(activity)
                ui.spotifyPlaylistRows.adapter=queue
            } else {
                val grid=GridLayoutManager(activity,2)
                ui.spotifyPlaylistRows.layoutManager=grid; ui.spotifyPlaylistRows.adapter=playlists
                ui.spotifyPlaylistRows.addItemDecoration(object : RecyclerView.ItemDecoration() {
                    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
                        val gap=dp(if(size.compact) 4 else 8); outRect.set(gap,gap,gap,gap)
                    }
                })
                ui.spotifyPlaylistRows.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                    private var userScrolling=false
                    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                        if(newState==RecyclerView.SCROLL_STATE_DRAGGING) userScrolling=true
                        if(newState==RecyclerView.SCROLL_STATE_IDLE) userScrolling=false
                    }
                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        if(userScrolling && dy>0 && grid.findLastVisibleItemPosition()>=playlists.itemCount-1 && canInteract()) owner.loadMore()
                    }
                })
            }
        }
        configureTab(selectedTab,bounds)
        binding=ui
        val windowPopup=PopupWindow(ui.root,bounds.width,bounds.height,true).apply {
            setBackgroundDrawable(background); isOutsideTouchable=true; elevation=0f; animationStyle=0
            setOnDismissListener { releaseWindow() }
        }
        popup=windowPopup
        fun selectTab(tab: SpotifyLibraryTab) {
            if(!canInteract() || selectedTab==tab) return
            if(placement(tab)==null) { toast(R.string.spotify_playlist_no_space); return }
            selectedTab=tab; owner.switchTab(tab)
        }
        ui.spotifyLibraryTab.setOnClickListener { selectTab(SpotifyLibraryTab.PLAYLISTS) }
        ui.spotifyQueueTab.setOnClickListener { selectTab(SpotifyLibraryTab.QUEUE) }
        ui.spotifyQueueNext.setOnClickListener { if(canInteract()) owner.skipNext() }
        ui.spotifyPlaylistRefresh.setOnClickListener {
            if(canInteract()) {
                if(owner.state.value.showAccountAction) {
                    close()
                    activity.startActivity(Intent(activity,SettingsActivity::class.java)
                        .putExtra("settings_section","functions").putExtra("settings_tab","music"))
                } else {
                    owner.refresh(); ui.spotifyPlaylistRows.scrollToPosition(0)
                }
            }
        }
        ui.spotifyPlaylistClose.setOnClickListener { close() }
        windowPopup.showAtLocation(activity.window.decorView,Gravity.TOP or Gravity.LEFT,bounds.x,bounds.y)
        owner.open(profile,selectedTab)
        collector=scope.launch { owner.state.collect { state ->
            if(popup!==windowPopup) return@collect
            if(!state.visible) {
                if(state.selectionAccepted) toast(R.string.spotify_playlist_accepted)
                close(); return@collect
            }
            if(renderedTab!=state.tab) {
                val size=placement(state.tab)
                if(size==null) { close(); toast(R.string.spotify_playlist_no_space); return@collect }
                configureTab(state.tab,size); windowPopup.update(size.x,size.y,size.width,size.height)
                renderedTab=state.tab
            }
            render(ui,playlists,queue,state)
        } }
    }
    private fun render(ui: PopupSpotifyPlaylistsBinding, playlists: SpotifyPlaylistAdapter, queue: SpotifyQueueAdapter, state: SpotifyLibraryUiState) {
        val isQueue=state.tab==SpotifyLibraryTab.QUEUE
        val current=state.queue?.current
        ui.spotifyPlaylistContext.text=if(isQueue) current?.title ?: activity.getString(R.string.spotify_queue_title) else state.contextLabel
        ui.spotifyCurrentLabel.isVisible=isQueue && current!=null
        ui.spotifyCurrentLabel.setText(if(state.showPreviousData) R.string.spotify_queue_previous_label else R.string.spotify_queue_current_label)
        ui.spotifyQueueArtist.text=if(isQueue) current?.subtitle.orEmpty() else ""
        ui.spotifyQueueArtist.isVisible=isQueue && current!=null
        val message=when {
            state.sending -> activity.getString(if(isQueue) R.string.spotify_queue_sending else R.string.spotify_playlist_sending)
            state.loading -> activity.getString(if(isQueue) R.string.spotify_queue_loading else R.string.spotify_playlist_loading)
            state.failure!=null && state.skipAccepted -> activity.getString(R.string.spotify_queue_read_after_skip_failed)
            state.failure!=null -> activity.getString(failureString(state.failure,isQueue))
            isQueue && state.queue?.upcoming.isNullOrEmpty() -> activity.getString(R.string.spotify_queue_empty)
            isQueue && state.skipAccepted -> activity.getString(R.string.spotify_queue_accepted)
            isQueue -> activity.getString(R.string.spotify_queue_count,state.queue?.upcoming?.size ?: 0)
            state.rows.isEmpty() -> activity.getString(R.string.spotify_playlist_empty)
            state.nextOffset!=null -> activity.getString(R.string.spotify_playlist_count,state.rows.size,state.total)
            else -> activity.getString(R.string.spotify_playlist_count_complete,state.rows.size)
        }
        ui.spotifyPlaylistStatus.text=if(state.showPreviousData) activity.getString(R.string.spotify_playlist_old,message) else message
        // Compact folders retain the current playlist. Transient/error messages take its place,
        // keeping four large tiles and both navigation/action bars inside the short Classic screen.
        val compactFolders=ui.root.tag==true && !isQueue
        val importantStatus=state.loading || state.sending || state.failure!=null || state.rows.isEmpty() || state.showPreviousData
        ui.spotifyBrowserHeader.isVisible=!compactFolders || !importantStatus
        ui.spotifyPlaylistStatus.isVisible=!compactFolders || importantStatus
        if(isQueue) queue.update(state.queue?.upcoming.orEmpty())
        else playlists.update(state.rows,state.currentPlaylistId,state.canPlay && !state.loading && !state.sending)
        enable(ui.spotifyQueueNext,state.canPlay && !state.loading && !state.sending && state.failure==null)
        enable(ui.spotifyPlaylistRefresh,!state.loading && !state.sending)
        actionIcon(ui.spotifyPlaylistRefresh,if(state.showAccountAction) R.drawable.ic_classic_settings else R.drawable.ic_spotify_refresh,
            ui.spotifyPlaylistRefresh.currentTextColor)
        ui.spotifyPlaylistRefresh.setText(if(state.showAccountAction) R.string.spotify_account_short else R.string.spotify_refresh)
        ui.spotifyPlaylistRefresh.contentDescription=activity.getString(if(state.showAccountAction) R.string.spotify_playlist_account else R.string.spotify_refresh)
        ui.spotifyPlaylistRefresh.tooltipText=ui.spotifyPlaylistRefresh.contentDescription
    }
    private fun actionIcon(view: TextView, resource: Int, color: Int) {
        if(view.tag==resource) return
        val icon=ContextCompat.getDrawable(activity,resource)?.mutate()
        icon?.setTint(color); icon?.setBounds(0,0,dp(20),dp(20))
        view.setCompoundDrawablesRelative(icon,null,null,null); view.tag=resource
    }
    private fun tabBackground(colors: ThemeManager.ThemeColors, foreground: Int): RippleDrawable {
        val accent=colors.accent.takeIf { ColorUtils.calculateContrast(it,colors.primary)>=3.0 } ?: foreground
        val selected=GradientDrawable().apply { setColor(ColorUtils.blendARGB(colors.primary,accent,.14f)); cornerRadius=dp(8).toFloat(); setStroke(dp(1),ColorUtils.blendARGB(colors.primary,accent,.35f)) }
        val states=StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected),selected)
            addState(intArrayOf(),GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground,28)),states,null)
    }
    private fun actionButtonBackground(colors: ThemeManager.ThemeColors, foreground: Int, primary: Boolean): RippleDrawable {
        val accent=colors.accent.takeIf { ColorUtils.calculateContrast(it,colors.primary)>=3.0 } ?: foreground
        val bg=if(primary) ColorUtils.blendARGB(colors.primary,accent,.16f) else ColorUtils.blendARGB(colors.primary,foreground,.08f)
        val stroke=if(primary) ColorUtils.blendARGB(colors.primary,accent,.35f) else ColorUtils.blendARGB(colors.primary,foreground,.16f)
        val shape=GradientDrawable().apply { setColor(bg); cornerRadius=dp(10).toFloat(); setStroke(dp(1),stroke) }
        val rippleColor=if(primary) accent else foreground
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(rippleColor,28)),shape,null)
    }
    private fun failureString(failure: SpotifyFailure, queue: Boolean): Int=when(failure) {
        SpotifyFailure.NETWORK -> R.string.spotify_error_network
        SpotifyFailure.INVALID_RESPONSE -> R.string.spotify_error_response
        SpotifyFailure.RECONNECT_REQUIRED -> R.string.spotify_error_reconnect
        SpotifyFailure.PLAYBACK_PERMISSION_REQUIRED -> if(queue) R.string.spotify_queue_permission else R.string.spotify_play_permission
        SpotifyFailure.NO_ACTIVE_DEVICE -> R.string.spotify_no_active_device
        SpotifyFailure.NOT_FOUND -> if(queue) R.string.spotify_queue_missing else R.string.spotify_playlist_missing
        SpotifyFailure.FORBIDDEN -> R.string.spotify_error_forbidden
        SpotifyFailure.RATE_LIMITED -> R.string.spotify_error_rate
        SpotifyFailure.STORAGE -> R.string.spotify_error_storage
        else -> R.string.spotify_error_response
    }
    private fun enable(view: View, enabled: Boolean) { view.isEnabled=enabled; view.alpha=if(enabled) 1f else .45f }
    private fun canInteract(): Boolean {
        if(destroyed || popup==null || selectedProfile!=profileId() || !isSpotify(source)) { close(); return false }
        if(DrivingActionSignals.currentState()==DrivingState.MOVING) { close(); return false }
        return true
    }
    fun onDrivingStateChanged() { if(popup!=null && DrivingActionSignals.currentState()==DrivingState.MOVING) close() }
    fun onPause() { close() }
    fun close() {
        guard.close()
        val window=popup
        if(window!=null) { popup=null; window.dismiss() }
        releaseWindow()
    }
    private fun releaseWindow() {
        popup=null; collector?.cancel(); collector=null; model?.close()
        binding?.spotifyPlaylistRows?.clearOnScrollListeners()
        binding?.spotifyPlaylistRows?.adapter=null; binding=null
    }
    fun destroy() { destroyed=true; close(); views.btnSpotifyPlaylists?.setOnClickListener(null); model=null }
    private fun toast(id: Int) { Toast.makeText(activity.applicationContext,id,Toast.LENGTH_SHORT).show() }
    private fun dp(value: Int)=(value*activity.resources.displayMetrics.density+.5f).toInt()
}
