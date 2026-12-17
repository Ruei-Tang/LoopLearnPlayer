package com.looplearn.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class TrackAdapter(
    private val onTrackClick: (position: Int, track: Track) -> Unit
) : RecyclerView.Adapter<TrackAdapter.VH>() {

    private var items: List<Track> = emptyList()
    private var playingTrackId: Long = -1L
    private var cyclesTarget: Int = 5
    private var isWindowMode: Boolean = true
    private var activeWindowIds: Set<Long> = emptySet()

    fun submitData(
        tracks: List<Track>,
        playingTrackId: Long,
        cyclesTarget: Int,
        isWindowMode: Boolean,
        activeWindowIds: Set<Long>
    ) {
        this.items = tracks
        this.playingTrackId = playingTrackId
        this.cyclesTarget = cyclesTarget
        this.isWindowMode = isWindowMode
        this.activeWindowIds = activeWindowIds
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_track, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val track = items[position]
        val isPlaying = track.id == playingTrackId
        val inWindow = track.id in activeWindowIds

        holder.tvIndex.text = if (isPlaying) "▶" else "#%02d".format(track.sortOrder + 1)
        holder.tvTitle.text = track.displayName.substringBeforeLast(".")

        val resumeText = if (track.resumePositionMs >= 2000L) {
            " ｜ 續播 ${formatMs(track.resumePositionMs)}"
        } else {
            ""
        }
        val windowTag = if (!isWindowMode && inWindow) " [視窗內]" else ""
        holder.tvSubtitle.text = "累計 ${track.totalPlayCount} 次$resumeText$windowTag"

        if (isWindowMode || inWindow) {
            holder.tvStageBadge.visibility = View.VISIBLE
            holder.tvStageBadge.text = "本輪 ${track.stagePlayCount}/$cyclesTarget"
            val badgeColor = if (track.stagePlayCount >= cyclesTarget) {
                R.color.accent_green
            } else {
                R.color.accent_amber
            }
            holder.tvStageBadge.setTextColor(ContextCompat.getColor(holder.itemView.context, badgeColor))
        } else {
            holder.tvStageBadge.visibility = View.GONE
        }

        holder.itemRoot.setBackgroundResource(
            if (isPlaying) R.drawable.bg_item_active else R.drawable.bg_item_normal
        )

        holder.itemView.setOnClickListener {
            onTrackClick(position, track)
        }
    }

    override fun getItemCount(): Int = items.size

    private fun formatMs(ms: Long): String {
        val totalSec = ms / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "%02d:%02d".format(m, s)
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val itemRoot: LinearLayout = view.findViewById(R.id.itemRoot)
        val tvIndex: TextView = view.findViewById(R.id.tvIndex)
        val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        val tvSubtitle: TextView = view.findViewById(R.id.tvSubtitle)
        val tvStageBadge: TextView = view.findViewById(R.id.tvStageBadge)
    }
}
