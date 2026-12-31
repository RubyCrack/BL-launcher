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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.PopupSpotifyPlaylistsBinding
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.ui.common.messageRes
import com.ruben.launcherruby.ui.home.HomeViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/** Owns one window and its collector; API work belongs to the visibility-scoped model. */
internal class HomeSpotifyLibraryController(
    private val activity: ComponentActivity,
    private val scope: CoroutineScope,
    private val views: HomeViews,
    private val profileId: () -> String,
    private val direction: SpotifyPopupDirection,
    private val modelProvider: () -> HomeSpotifyLibraryModel,
    private val themeName: () -> String,
    private val openApp: (String) -> Boolean = { false },
    private val allowVisibleCard: () -> Boolean = { false },
    private val artwork: suspend (String, String, Int) -> android.graphics.Bitmap? = { profile, url, size ->
        val services=com.ruben.launcherruby.features.spotify.SpotifyServices.get(activity)
        services.artwork.load(profile,services.accounts.generation(profile),url,size)
    }
) {
    private val guard=DrivingActionGuard(activity)
    private var source: String?=null
    private var selectedProfile: String?=null
    private var selectedTab=SpotifyLibraryTab.PLAYLISTS
    private var popup: PopupWindow?=null
    private var binding: PopupSpotifyPlaylistsBinding?=null
    private var collector: Job?=null
    private var clearArtwork: (() -> Unit)?=null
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
        guard.runWhenStationary {
            if(destroyed || source!=packageName || profile!=profileId() || views.btnSpotifyPlaylists?.isShown != true ||
                !(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                    (allowVisibleCard() && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)))) return@runWhenStationary
            open(profile)
        }
    }
    private fun placement(tab: SpotifyLibraryTab, detail: Boolean = false): SpotifyPopupBounds? {
        val anchor=views.btnSpotifyPlaylists ?: return null
        val decor=activity.window.decorView
        val frame=Rect(); decor.getWindowVisibleDisplayFrame(frame)
        val screen=IntArray(2); val window=IntArray(2)
        decor.getLocationOnScreen(screen); decor.getLocationInWindow(window)
        frame.offset(window[0]-screen[0],window[1]-screen[1])
        val location=IntArray(2); anchor.getLocationInWindow(location)
        val popupDirection = if (allowVisibleCard()) {
            val panel = views.musicWidget ?: return null
            val panelLocation = IntArray(2).also(panel::getLocationInWindow)
            frame.left = maxOf(frame.left, panelLocation[0])
            frame.right = minOf(frame.right, panelLocation[0] + panel.width)
            if (frame.width() <= 0) return null
            SpotifyPopupDirection.COLUMN
        } else direction
        return SpotifyPopupGeometry.calculate(SpotifyPopupRect(location[0],location[1],location[0]+anchor.width,location[1]+anchor.height),
            SpotifyPopupRect(frame.left,frame.top,frame.right,frame.bottom),popupDirection,activity.resources.displayMetrics.density,tab,detail)
    }
    private fun open(profile: String) {
        if (popup != null || activity.isFinishing || activity.isDestroyed ||
            activity.window.decorView.windowToken == null ||
            DrivingActionSignals.currentState() == DrivingState.MOVING
        ) return
        val bounds=placement(selectedTab) ?: return toast(R.string.spotify_playlist_no_space)
        val ui=PopupSpotifyPlaylistsBinding.inflate(activity.layoutInflater)
        val theme=themeName(); val colors=ThemeManager.getThemeColors(theme)
        val foreground=if(theme=="Light") Color.BLACK else Color.WHITE
        val secondaryText=ColorUtils.blendARGB(colors.primary,foreground,.8f)
        val background=stylePopup(ui,theme,colors,foreground,secondaryText)
        val currentSurface=GradientDrawable().apply {
            setColor(ColorUtils.blendARGB(colors.primary,foreground,.07f)); cornerRadius=dp(12).toFloat()
            setStroke(dp(1),ColorUtils.blendARGB(colors.primary,foreground,.14f))
        }
        val imageWork=SupervisorJob(scope.coroutineContext[Job])
        val imageScope=CoroutineScope(scope.coroutineContext+imageWork)
        var heroJob: Job?=null
        val playlists=SpotifyPlaylistAdapter(activity,foreground,colors,imageScope,{ url,size -> artwork(profile,url,size) }) {
            id -> if(canInteract()) model?.openPlaylist(id)
        }
        val queue=SpotifyQueueAdapter(foreground,colors.primary,imageScope) { url,size -> artwork(profile,url,size) }
        val tracks=SpotifyTrackAdapter(foreground,colors.primary,imageScope,{ url,size -> artwork(profile,url,size) },colors.accent) { position -> if(canInteract()) model?.playTrack(position) }
        clearArtwork={
            imageWork.cancel(); heroJob?.cancel(); heroJob=null
            playlists.clear(); tracks.clear(); queue.clear(); ui.spotifyDetailArt.setImageDrawable(null)
        }
        val owner=model ?: modelProvider().also { model=it }
        val tabTypeface=ui.spotifyLibraryTab.typeface
        var renderedTab=selectedTab
        var renderedPlaylist: String?=null
        var libraryScrollState: android.os.Parcelable?=null
        fun configureTab(tab: SpotifyLibraryTab, size: SpotifyPopupBounds, detail: Boolean = false) {
            val isQueue=tab==SpotifyLibraryTab.QUEUE
            if(renderedTab==SpotifyLibraryTab.PLAYLISTS && renderedPlaylist==null) {
                libraryScrollState=ui.spotifyPlaylistRows.layoutManager?.onSaveInstanceState()
            }
            heroJob?.cancel(); heroJob=null; ui.spotifyDetailArt.setImageDrawable(null)
            ui.spotifyPlaylistRows.clearOnScrollListeners()
            while(ui.spotifyPlaylistRows.itemDecorationCount>0) ui.spotifyPlaylistRows.removeItemDecorationAt(0)
            ui.spotifyPlaylistRows.adapter=null
            playlists.clear(); tracks.clear(); queue.clear()
            configureTabLayout(ui,size,isQueue,detail,currentSurface)
            styleSelectedTab(ui,isQueue,foreground,secondaryText,tabTypeface)
            ui.spotifyPlaylistRows.itemAnimator=null
            val manager=LinearLayoutManager(activity)
            ui.spotifyPlaylistRows.layoutManager=manager
            ui.spotifyPlaylistRows.adapter=if(isQueue) queue else if(detail) tracks else playlists
            if(!isQueue && !detail) manager.onRestoreInstanceState(libraryScrollState)
            if(!isQueue) ui.spotifyPlaylistRows.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                private var userScrolling=false
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if(newState==RecyclerView.SCROLL_STATE_DRAGGING) userScrolling=true
                    if(newState==RecyclerView.SCROLL_STATE_IDLE) userScrolling=false
                }
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if(userScrolling && dy>0 && manager.findLastVisibleItemPosition()>=(recyclerView.adapter?.itemCount ?: 0)-1 && canInteract()) owner.loadMore()
                }
            })
        }
        configureTab(selectedTab,bounds)
        binding=ui
        val windowPopup=PopupWindow(ui.root,bounds.width,bounds.height,true).apply {
            setBackgroundDrawable(background); isOutsideTouchable=true; elevation=0f; animationStyle=0
            setOnDismissListener { releaseWindow() }
        }
        popup=windowPopup
        setupActions(ui,owner)
        windowPopup.showAtLocation(activity.window.decorView,Gravity.TOP or Gravity.LEFT,bounds.x,bounds.y)
        owner.open(profile,selectedTab)
        collector=scope.launch { owner.state.collect { state ->
            if(popup!==windowPopup) return@collect
            if(!state.visible) {
                close(); return@collect
            }
            if(renderedTab!=state.tab || renderedPlaylist!=state.selectedPlaylist?.id) {
                val size=placement(state.tab,state.selectedPlaylist!=null)
                if(size==null) { close(); toast(R.string.spotify_playlist_no_space); return@collect }
                configureTab(state.tab,size,state.selectedPlaylist!=null); windowPopup.update(size.x,size.y,size.width,size.height)
                renderedTab=state.tab; renderedPlaylist=state.selectedPlaylist?.id
                val playlist=state.selectedPlaylist
                ui.spotifyDetailTitle.text=playlist?.name.orEmpty()
                ui.spotifyDetailDescription.text=playlist?.description.orEmpty()
                ui.spotifyDetailDescription.isVisible=!playlist?.description.isNullOrBlank()
                if(playlist!=null) {
                    ui.spotifyDetailArt.imageTintList=ColorStateList.valueOf(foreground)
                    ui.spotifyDetailArt.setImageResource(R.drawable.ic_music_note)
                }
                playlist?.imageUrl?.let { url -> heroJob=imageScope.launch {
                    val bitmap=artwork(profile,url,dp(48))
                    if(isActive) bitmap?.let { ui.spotifyDetailArt.imageTintList=null; ui.spotifyDetailArt.setImageBitmap(it) }
                } }

            }
            render(ui,playlists,queue,tracks,state)
        } }
    }
    private fun configureTabLayout(ui: PopupSpotifyPlaylistsBinding, size: SpotifyPopupBounds,
        isQueue: Boolean, detail: Boolean, currentSurface: GradientDrawable) {
        ui.root.tag=size.compact
        val verticalPadding=dp(if(size.compact) 4 else 8)
        ui.spotifyBrowserContent.setPadding(dp(8),verticalPadding,dp(8),verticalPadding)
        ui.spotifyBrowserNavigation.layoutParams=(ui.spotifyBrowserNavigation.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
            height=dp(if(isQueue && !size.compact) 56 else 48); bottomMargin=dp(if(size.compact) 4 else 8)
        }
        ui.spotifyBrowserHeader.background=if(isQueue) currentSurface else null
        ui.spotifyBrowserHeader.layoutParams=ui.spotifyBrowserHeader.layoutParams.apply {
            height=dp(if(isQueue) { if(size.compact) 64 else 84 } else if(size.compact) 28 else 32)
        }
        val headerPadding=dp(if(size.compact) { if(isQueue) 2 else 4 } else 6)
        ui.spotifyBrowserHeader.setPadding(dp(14),headerPadding,dp(14),headerPadding)
        ui.spotifyPlaylistStatus.layoutParams=(ui.spotifyPlaylistStatus.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
            topMargin=dp(if(size.compact) 4 else 6)
        }
        ui.spotifyDetailHeader.isVisible=detail
        ui.spotifyCurrentLabel.layoutParams=ui.spotifyCurrentLabel.layoutParams.apply { height=dp(if(size.compact) 16 else 20) }
        ui.spotifyPlaylistContext.textSize=if(isQueue) { if(size.compact) 18f else 22f } else 16f
        ui.spotifyPlaylistActions.layoutParams=(ui.spotifyPlaylistActions.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
            height=dp(60); topMargin=dp(if(size.compact) 8 else 12)
        }
        ui.spotifyDetailHeader.layoutParams=ui.spotifyDetailHeader.layoutParams.apply { height=dp(64) }
        ui.spotifyPlaylistContext.maxLines=1
        ui.spotifyQueueNext.isVisible=isQueue
    }
    private fun styleSelectedTab(ui: PopupSpotifyPlaylistsBinding, isQueue: Boolean,
        foreground: Int, secondaryText: Int, tabTypeface: android.graphics.Typeface?) {
        ui.spotifyLibraryTab.isSelected=!isQueue; ui.spotifyQueueTab.isSelected=isQueue
        ui.spotifyLibraryTab.setTextColor(if(!isQueue) foreground else secondaryText)
        ui.spotifyQueueTab.setTextColor(if(isQueue) foreground else secondaryText)
        ui.spotifyLibraryTab.setTypeface(tabTypeface,if(isQueue) android.graphics.Typeface.NORMAL else android.graphics.Typeface.BOLD)
        ui.spotifyQueueTab.setTypeface(tabTypeface,if(isQueue) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
    }
    private fun setupActions(ui: PopupSpotifyPlaylistsBinding, owner: HomeSpotifyLibraryModel) {
        fun selectTab(tab: SpotifyLibraryTab) {
            if(!canInteract() || selectedTab==tab) return
            if(placement(tab)==null) { toast(R.string.spotify_playlist_no_space); return }
            selectedTab=tab; owner.switchTab(tab)
        }
        ui.spotifyLibraryTab.setOnClickListener { selectTab(SpotifyLibraryTab.PLAYLISTS) }
        ui.spotifyQueueTab.setOnClickListener { selectTab(SpotifyLibraryTab.QUEUE) }
        ui.spotifyQueueNext.setOnClickListener { if(canInteract()) owner.skipNext() }
        ui.spotifyDetailBack.setOnClickListener { if(canInteract()) owner.backToLibrary() }
        ui.spotifyDetailPlay.setOnClickListener { if(canInteract()) owner.playSelected() }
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
        ui.spotifyOpenApp.setOnClickListener {
            if(canInteract()) {
                val packageName=source ?: return@setOnClickListener
                close()
                if(!openApp(packageName)) toast(R.string.spotify_no_active_device)
            }
        }
        ui.spotifyPlaylistClose.setOnClickListener { close() }
    }
    private fun stylePopup(ui: PopupSpotifyPlaylistsBinding, theme: String, colors: ThemeManager.ThemeColors,
        foreground: Int, secondaryText: Int): GradientDrawable {
        val background=GradientDrawable().apply { setColor(colors.primary); cornerRadius=dp(16).toFloat(); setStroke(dp(1),ColorUtils.blendARGB(colors.primary,foreground,.18f)) }
        ui.root.background=background; ui.root.clipToOutline=true
        ui.spotifyPlaylistBackdrop.apply {
            setStaticPresentation(true)
            setColores(ColorUtils.blendARGB(colors.primary,colors.accent,.35f),colors.primary)
        }
        listOf(ui.spotifyPlaylistContext,ui.spotifyPlaylistStatus,ui.spotifyLibraryTab,ui.spotifyQueueTab).forEach { it.setTextColor(foreground) }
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
        styleActionButton(ui.spotifyPlaylistRefresh,colors,foreground,false)
        ui.spotifyPlaylistRefresh.compoundDrawablePadding=dp(8)
        ui.spotifyPlaylistRefresh.tooltipText=ui.spotifyPlaylistRefresh.contentDescription

        styleActionButton(ui.spotifyOpenApp,colors,foreground,true)
        styleActionButton(ui.spotifyQueueNext,colors,foreground,true)
        ui.spotifyQueueNext.compoundDrawablePadding=dp(8)
        ui.spotifyQueueNext.tooltipText=ui.spotifyQueueNext.contentDescription
        actionIcon(ui.spotifyQueueNext,R.drawable.ic_radio_next,ui.spotifyQueueNext.currentTextColor)
        listOf(ui.spotifyLibraryTab,ui.spotifyQueueTab).forEach { it.background=tabBackground(colors,foreground) }
        ui.spotifyDetailTitle.setTextColor(foreground); ui.spotifyDetailDescription.setTextColor(secondaryText)
        ui.spotifyDetailBack.imageTintList=ColorStateList.valueOf(foreground)
        styleActionButton(ui.spotifyDetailPlay,colors,foreground,true)
        ui.spotifyDetailArt.background=GradientDrawable().apply { setColor(colors.secondary); cornerRadius=dp(8).toFloat() }
        ui.spotifyDetailArt.clipToOutline=true
        return background
    }
    private fun render(ui: PopupSpotifyPlaylistsBinding, playlists: SpotifyPlaylistAdapter, queue: SpotifyQueueAdapter, tracks: SpotifyTrackAdapter, state: SpotifyLibraryUiState) {
        val isQueue=state.tab==SpotifyLibraryTab.QUEUE
        val current=state.queue?.current
        val detail=state.selectedPlaylist!=null
        val destination = state.deviceName?.let { activity.getString(R.string.spotify_command_destination, it) }
        ui.spotifyPlaylistContext.text=if(isQueue) current?.title ?: activity.getString(R.string.spotify_queue_title)
            else listOfNotNull(destination, state.contextLabel).joinToString(" · ")
        ui.spotifyCurrentLabel.isVisible=isQueue && (current!=null || destination!=null)
        val currentLabel = activity.getString(if(state.showPreviousData) R.string.spotify_queue_previous_label else R.string.spotify_queue_current_label)
        ui.spotifyCurrentLabel.text = listOfNotNull(currentLabel.takeIf { current != null }, destination).joinToString(" · ")
        ui.spotifyQueueArtist.text=if(isQueue) current?.subtitle.orEmpty() else ""
        ui.spotifyQueueArtist.isVisible=isQueue && current!=null
        val message=when {
            detail && state.sending -> activity.getString(R.string.spotify_playlist_sending)
            detail && state.playAccepted && state.loading -> activity.getString(R.string.spotify_playlist_checking_playback)
            detail && state.playAccepted && state.failure != null && !state.showAccountAction ->
                activity.getString(R.string.spotify_playlist_read_after_play_failed)
            detail && state.loadingTracks -> activity.getString(R.string.spotify_tracks_loading)
            detail && state.failure!=null -> activity.getString(state.failure.messageRes())
            detail && state.detailFailure!=null -> activity.getString(state.detailFailure.messageRes())
            detail && state.tracks.isEmpty() -> activity.getString(R.string.spotify_tracks_empty)
            detail -> activity.getString(R.string.spotify_tracks_count,state.tracks.size,state.trackTotal)
            state.sending -> activity.getString(if(isQueue) R.string.spotify_queue_sending else R.string.spotify_playlist_sending)
            state.loading -> activity.getString(if(isQueue) R.string.spotify_queue_loading else R.string.spotify_playlist_loading)
            state.failure!=null && state.skipAccepted -> activity.getString(R.string.spotify_queue_read_after_skip_failed)
            state.failure!=null -> activity.getString(state.failure.messageRes(isQueue))
            isQueue && state.queue?.upcoming.isNullOrEmpty() -> activity.getString(R.string.spotify_queue_empty)
            isQueue && state.skipAccepted -> activity.getString(R.string.spotify_queue_accepted)
            isQueue -> activity.getString(R.string.spotify_queue_count,state.queue?.upcoming?.size ?: 0)
            state.rows.isEmpty() -> activity.getString(R.string.spotify_playlist_empty)
            state.nextOffset!=null -> activity.getString(R.string.spotify_playlist_count,state.rows.size,state.total)
            else -> activity.getString(R.string.spotify_playlist_count_complete,state.rows.size)
        }
        val status = if (detail && state.failure == null) listOfNotNull(destination, message).joinToString(" · ") else message
        ui.spotifyPlaylistStatus.text=if(state.showPreviousData) activity.getString(R.string.spotify_playlist_old,status) else status
        // Preserve cached rows while a refresh or recovery action is pending.
        val importantStatus=state.loading || state.sending || state.failure!=null || state.rows.isEmpty() || state.showPreviousData
        ui.spotifyBrowserHeader.isVisible=!detail && (isQueue || !importantStatus)
        ui.spotifyPlaylistStatus.isVisible=detail || isQueue || importantStatus
        if(isQueue) queue.update(state.queue?.upcoming.orEmpty())
        else if(detail) tracks.update(state.tracks,state.currentTrackId.takeIf { state.currentPlaylistId==state.selectedPlaylist?.id },state.canPlay && !state.sending)
        else playlists.update(state.rows,state.currentPlaylistId,!state.sending)
        enable(ui.spotifyDetailPlay,state.canPlay && !state.sending)
        enable(ui.spotifyQueueNext,state.canPlay && !state.loading && !state.sending && state.failure==null)
        enable(ui.spotifyPlaylistRefresh,!state.loading && !state.loadingTracks && !state.sending)
        val recovery=!state.loading && !state.loadingTracks && !state.sending &&
            (state.failure!=null || state.detailFailure!=null || state.showPreviousData ||
                if(isQueue) state.queue?.current==null && state.queue?.upcoming.isNullOrEmpty()
                else if(detail) state.tracks.isEmpty() else state.rows.isEmpty())
        ui.spotifyOpenApp.isVisible=recovery
        ui.spotifyQueueNext.isVisible=isQueue && !recovery
        val refreshLabel=when {
            state.showAccountAction -> R.string.spotify_account_short
            recovery -> R.string.spotify_resume_library
            else -> R.string.spotify_refresh
        }
        if(recovery && !state.showAccountAction) {
            ui.spotifyPlaylistRefresh.setCompoundDrawablesRelative(null,null,null,null)
            ui.spotifyPlaylistRefresh.tag=null
        } else actionIcon(ui.spotifyPlaylistRefresh,if(state.showAccountAction) R.drawable.ic_classic_settings else R.drawable.ic_spotify_refresh,
            ui.spotifyPlaylistRefresh.currentTextColor)
        ui.spotifyPlaylistRefresh.setText(refreshLabel)
        ui.spotifyPlaylistRefresh.contentDescription=activity.getString(if(state.showAccountAction) R.string.spotify_playlist_account else refreshLabel)
        ui.spotifyPlaylistRefresh.tooltipText=ui.spotifyPlaylistRefresh.contentDescription
    }
    private fun actionIcon(view: TextView, resource: Int, color: Int) {
        if(view.tag==resource) { view.compoundDrawablesRelative[0]?.setTint(color); return }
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
    private fun styleActionButton(view: View, colors: ThemeManager.ThemeColors, foreground: Int, primary: Boolean) {
        val accent=colors.accent.takeIf { ColorUtils.calculateContrast(it,colors.primary)>=3.0 } ?: foreground
        val bg=if(primary) ColorUtils.blendARGB(colors.primary,accent,.16f) else ColorUtils.blendARGB(colors.primary,foreground,.08f)
        val stroke=if(primary) ColorUtils.blendARGB(colors.primary,accent,.35f) else ColorUtils.blendARGB(colors.primary,foreground,.16f)
        val shape=GradientDrawable().apply { setColor(bg); cornerRadius=dp(10).toFloat(); setStroke(dp(1),stroke) }
        val rippleColor=if(primary) accent else foreground
        view.background=RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(rippleColor,28)),shape,null)
        // Theme button tints must not replace the surface used for contrast calculation.
        view.backgroundTintList=null
        (view as? androidx.core.view.TintableBackgroundView)?.setSupportBackgroundTintList(null)
        val actionForeground=if(ColorUtils.calculateContrast(Color.WHITE,bg)>=4.5) Color.WHITE else Color.BLACK
        if(view is TextView) view.setTextColor(actionForeground)
        if(view is android.widget.ImageView) view.imageTintList=ColorStateList.valueOf(actionForeground)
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
        binding?.let { ui ->
            listOf(ui.spotifyDetailBack,ui.spotifyDetailPlay,ui.spotifyPlaylistClose,ui.spotifyPlaylistRefresh,
                ui.spotifyOpenApp,ui.spotifyQueueNext,ui.spotifyLibraryTab,ui.spotifyQueueTab).forEach { it.setOnClickListener(null) }
            ui.spotifyPlaylistRows.clearOnScrollListeners()
            ui.spotifyPlaylistRows.adapter=null
        }
        binding=null
        clearArtwork?.invoke(); clearArtwork=null
    }
    fun destroy() { destroyed=true; close(); views.btnSpotifyPlaylists?.setOnClickListener(null); model=null }
    private fun toast(id: Int) { Toast.makeText(activity.applicationContext,id,Toast.LENGTH_SHORT).show() }
    private fun dp(value: Int)=(value*activity.resources.displayMetrics.density+.5f).toInt()
}
