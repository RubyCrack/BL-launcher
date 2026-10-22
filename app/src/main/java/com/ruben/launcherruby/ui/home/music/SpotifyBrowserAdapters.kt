package com.ruben.launcherruby.ui.home.music

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ItemSpotifyPlaylistBinding
import com.ruben.launcherruby.databinding.ItemSpotifyQueueBinding
import com.ruben.launcherruby.features.spotify.data.SpotifyPlaylist
import com.ruben.launcherruby.features.spotify.data.SpotifyQueueItem
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

internal class SpotifyPlaylistAdapter(
    private val context: android.content.Context, private val foreground: Int, private val themeColors: ThemeManager.ThemeColors,
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val artwork: suspend (String, Int) -> android.graphics.Bitmap?, private val select: (String)->Unit
) : RecyclerView.Adapter<SpotifyPlaylistAdapter.Holder>() {
    private var items: List<SpotifyPlaylist?> = emptyList()
    private var enabled=false
    private var currentId: String? = null
    private val holders=mutableSetOf<Holder>()
    private val selectedSurface=ColorUtils.blendARGB(themeColors.secondary,themeColors.accent,.10f)
    inner class Holder(val ui: ItemSpotifyPlaylistBinding): RecyclerView.ViewHolder(ui.root) {
        val ordinary=tileBackground(false)
        val selected=tileBackground(true)
        var job: kotlinx.coroutines.Job?=null
    }
    private fun tileBackground(selected: Boolean): RippleDrawable {
        val shape=GradientDrawable().apply {
            setColor(if(selected) selectedSurface else themeColors.secondary); cornerRadius=dp(12).toFloat()
            setStroke(dp(1),ColorUtils.blendARGB(themeColors.secondary,foreground,if(selected) .6f else .18f))
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground,24)),shape,null)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui=ItemSpotifyPlaylistBinding.inflate(android.view.LayoutInflater.from(context),parent,false)
        ui.spotifyFolderName.setTextColor(foreground); ui.spotifyFolderCurrent.setTextColor(foreground)
        ui.spotifyFolderCurrent.background=GradientDrawable().apply { setColor(themeColors.secondary); cornerRadius=dp(4).toFloat() }
        ui.spotifyAlbumArt.background=GradientDrawable().apply { setColor(ColorUtils.blendARGB(themeColors.secondary,foreground,.08f)); cornerRadius=dp(12).toFloat() }
        ui.spotifyAlbumArt.clipToOutline=true
        return Holder(ui).also { holders+=it }
    }
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        holders+=holder; holder.job?.cancel(); holder.job=null
        val item=items[position]; val current=item!=null && item.id==currentId
        val name=item?.name ?: context.getString(R.string.spotify_playlist_unavailable)
        holder.ui.spotifyFolderName.text=name
        holder.ui.spotifyFolderCurrent.visibility=if(current) View.VISIBLE else View.INVISIBLE
        holder.ui.root.background=if(current) holder.selected else holder.ordinary
        holder.ui.root.isSelected=current
        holder.ui.root.contentDescription=if(current) context.getString(R.string.spotify_playlist_current_accessibility,name) else name
        holder.ui.root.isEnabled=enabled && item!=null; holder.ui.root.alpha=if(item!=null) 1f else .45f
        holder.ui.root.setOnClickListener {
            val current = items.getOrNull(holder.adapterPosition)
            if(enabled && current!=null) select(current.id)
        }
        holder.ui.spotifyAlbumArt.imageTintList=ColorStateList.valueOf(foreground)
        holder.ui.spotifyAlbumArt.setImageResource(R.drawable.ic_music_note)
        item?.imageUrl?.let { url ->
            holder.job=scope.launch {
                val image=artwork(url,dp(220))
                if(kotlinx.coroutines.currentCoroutineContext().isActive) image?.let { holder.ui.spotifyAlbumArt.imageTintList=null; holder.ui.spotifyAlbumArt.setImageBitmap(it) }
            }
        }
    }
    override fun onViewRecycled(holder: Holder) { clear(holder); holders-=holder; super.onViewRecycled(holder) }
    private fun clear(holder: Holder) {
        holder.job?.cancel(); holder.job=null
        holder.ui.spotifyAlbumArt.setImageDrawable(null); holder.ui.root.setOnClickListener(null)
    }
    fun clear() { holders.forEach(::clear); holders.clear(); items=emptyList() }
    fun update(rows: List<SpotifyPlaylist?>, current: String?, canSelect: Boolean) {
        if (items === rows && enabled==canSelect && currentId==current) return
        items=rows; enabled=canSelect; currentId=current; notifyDataSetChanged()
    }
    private fun dp(value: Int) = (value*context.resources.displayMetrics.density+.5f).toInt()
}

internal class SpotifyTrackAdapter(private val foreground: Int, private val background: Int, private val select: (Int)->Unit)
    : RecyclerView.Adapter<SpotifyTrackAdapter.Holder>() {
    private var items: List<com.ruben.launcherruby.features.spotify.data.SpotifyTrackItem?> = emptyList()
    private var currentId: String?=null
    private var enabled=false
    class Holder(val ui: com.ruben.launcherruby.databinding.ItemSpotifyTrackBinding): RecyclerView.ViewHolder(ui.root) {
        val surface=GradientDrawable()
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui=com.ruben.launcherruby.databinding.ItemSpotifyTrackBinding.inflate(android.view.LayoutInflater.from(parent.context),parent,false)
        ui.spotifyTrackDivider.setBackgroundColor(ColorUtils.blendARGB(background,foreground,.12f))
        ui.spotifyTrackTitle.setTextColor(foreground)
        val secondary=ColorUtils.blendARGB(background,foreground,.75f)
        ui.spotifyTrackArtist.setTextColor(secondary); ui.spotifyTrackNumber.setTextColor(secondary); ui.spotifyTrackDuration.setTextColor(secondary)
        return Holder(ui).also { holder ->
            ui.root.background=RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground,24)),holder.surface,null)
        }
    }
    override fun getItemCount()=items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item=items[position]; val current=item!=null && item.id==currentId
        val context=holder.ui.root.context
        val title=item?.title ?: context.getString(R.string.spotify_track_unavailable)
        val duration=item?.let { String.format(java.util.Locale.ROOT,"%d:%02d",it.durationMs/60_000,(it.durationMs/1000)%60) }.orEmpty()
        holder.ui.spotifyTrackTitle.text=title; holder.ui.spotifyTrackArtist.text=item?.artist.orEmpty()
        holder.ui.spotifyTrackNumber.text=if(current) "▶" else String.format(java.util.Locale.ROOT,"%02d",position+1)
        holder.ui.spotifyTrackDuration.text=duration
        val description=context.getString(R.string.spotify_track_accessibility,position+1,title,item?.artist.orEmpty(),duration)
        holder.ui.root.contentDescription=if(current) context.getString(R.string.spotify_track_playing,description) else description
        holder.ui.root.isSelected=current
        holder.surface.setColor(if(current) ColorUtils.blendARGB(background,foreground,.08f) else android.graphics.Color.TRANSPARENT)
        holder.ui.root.isEnabled=enabled && item?.playable==true
        holder.ui.root.alpha=if(item?.playable==true) 1f else .45f
        holder.ui.root.setOnClickListener {
            val currentPosition = holder.adapterPosition
            if(enabled && items.getOrNull(currentPosition)?.playable==true) select(currentPosition)
        }
    }
    override fun onViewRecycled(holder: Holder) { holder.ui.root.setOnClickListener(null); super.onViewRecycled(holder) }
    fun update(rows: List<com.ruben.launcherruby.features.spotify.data.SpotifyTrackItem?>, current: String?, canPlay: Boolean) {
        if(items===rows && currentId==current && enabled==canPlay) return
        items=rows; currentId=current; enabled=canPlay; notifyDataSetChanged()
    }
}

/** Read-only rows preserve order and duplicates; playback controls live in the panel. */
internal class SpotifyQueueAdapter(private val foreground: Int, private val background: Int) : RecyclerView.Adapter<SpotifyQueueAdapter.Holder>() {
    private var items: List<SpotifyQueueItem?> = emptyList()
    class Holder(val ui: ItemSpotifyQueueBinding) : RecyclerView.ViewHolder(ui.root)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui=ItemSpotifyQueueBinding.inflate(android.view.LayoutInflater.from(parent.context),parent,false)
        ui.spotifyQueueTitle.setTextColor(foreground)
        val secondary=ColorUtils.blendARGB(background,foreground,.75f)
        ui.spotifyQueueSubtitle.setTextColor(secondary)
        ui.spotifyQueueNumber.setTextColor(ColorUtils.blendARGB(background,foreground,.65f))
        ui.spotifyQueueDivider.setBackgroundColor(ColorUtils.blendARGB(background,foreground,.12f))
        return Holder(ui)
    }
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item=items[position]
        holder.ui.spotifyQueueNumber.text=String.format(java.util.Locale.ROOT,"%02d",position+1)
        holder.ui.root.contentDescription=holder.ui.root.context.getString(R.string.spotify_queue_row_accessibility,
            position+1,item?.title ?: holder.ui.root.context.getString(R.string.spotify_queue_unavailable),item?.subtitle.orEmpty())
        holder.ui.spotifyQueueTitle.text=item?.title ?: holder.ui.root.context.getString(R.string.spotify_queue_unavailable)
        holder.ui.spotifyQueueSubtitle.text=item?.subtitle.orEmpty()
        holder.ui.root.alpha=if(item==null) .45f else 1f
    }
    fun update(rows: List<SpotifyQueueItem?>) {
        if(items===rows) return
        items=rows; notifyDataSetChanged()
    }
}
