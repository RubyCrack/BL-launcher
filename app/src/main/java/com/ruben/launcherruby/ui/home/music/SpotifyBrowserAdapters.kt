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

internal class SpotifyPlaylistAdapter(private val context: android.content.Context, private val color: Int,private val colors: ThemeManager.ThemeColors,private val compact: Boolean,
    private val select: (String)->Unit) : RecyclerView.Adapter<SpotifyPlaylistAdapter.Holder>() {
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
            setStroke(dp(1),stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color,24)),shape,null)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui=ItemSpotifyPlaylistBinding.inflate(android.view.LayoutInflater.from(context),parent,false)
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
        val name=item?.name ?: context.getString(R.string.spotify_playlist_unavailable)
        holder.ui.spotifyFolderName.text=name
        holder.ui.spotifyFolderCurrent.visibility=if(current) View.VISIBLE else View.INVISIBLE
        holder.ui.root.background=if(current) holder.selected else holder.ordinary
        holder.ui.root.isSelected=current
        holder.ui.root.contentDescription=if(current) context.getString(R.string.spotify_playlist_current_accessibility,name) else name
        enable(holder.ui.root,enabled && item!=null)
        holder.ui.root.setOnClickListener { if(enabled && item!=null) select(item.id) }
    }
    fun update(rows: List<SpotifyPlaylist?>, current: String?, canSelect: Boolean) {
        if (items === rows && enabled==canSelect && currentId==current) return
        items=rows; enabled=canSelect; currentId=current; notifyDataSetChanged()
    }
    private fun dp(value: Int) = (value*context.resources.displayMetrics.density+.5f).toInt()
    private fun enable(view: View, enabled: Boolean) { view.isEnabled=enabled; view.alpha=if(enabled) 1f else .45f }
}

/** Read-only rows preserve order and duplicates; playback controls live in the panel. */
internal class SpotifyQueueAdapter(private val foreground: Int, private val background: Int) : RecyclerView.Adapter<SpotifyQueueAdapter.Holder>() {
    private var items: List<SpotifyQueueItem?> = emptyList()
    class Holder(val ui: ItemSpotifyQueueBinding) : RecyclerView.ViewHolder(ui.root)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val ui=ItemSpotifyQueueBinding.inflate(android.view.LayoutInflater.from(parent.context),parent,false)
        ui.spotifyQueueTitle.setTextColor(foreground)
        val secondary=ColorUtils.blendARGB(background,foreground,.8f)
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
