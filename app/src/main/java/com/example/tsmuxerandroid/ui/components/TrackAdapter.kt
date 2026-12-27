package com.example.tsmuxerandroid.ui.components

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.model.MediaTrack
import com.example.tsmuxerandroid.model.TrackType

class TrackAdapter(
    private val onToggleEnabled: (MediaTrack, Boolean) -> Unit,
    private val onMoveUp: (Int) -> Unit,
    private val onMoveDown: (Int) -> Unit,
    private val onConfigure: (MediaTrack) -> Unit
) : RecyclerView.Adapter<TrackAdapter.VH>() {

    private var items: List<MediaTrack> = emptyList()

    fun submitList(newItems: List<MediaTrack>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_track, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val track = items[position]
        val ctx = holder.itemView.context

        holder.cbEnabled.setOnCheckedChangeListener(null)
        holder.cbEnabled.isChecked = track.enabled
        holder.cbEnabled.isEnabled = track.detected
        holder.cbEnabled.setOnCheckedChangeListener { _, checked -> onToggleEnabled(track, checked) }

        val (iconRes, tintRes) = when (track.type) {
            TrackType.VIDEO -> R.drawable.ic_video to R.color.statusVideo
            TrackType.AUDIO -> R.drawable.ic_audio to R.color.statusAudio
            TrackType.SUBTITLE -> R.drawable.ic_subtitle to R.color.statusSubtitle
            TrackType.UNKNOWN -> R.drawable.ic_about to R.color.statusError
        }
        holder.ivType.setImageResource(iconRes)
        holder.ivType.setColorFilter(ContextCompat.getColor(ctx, tintRes))

        val idPrefix = if (track.trackId > 0) "ID ${track.trackId} • " else ""
        holder.tvTitle.text = if (track.detected) {
            "$idPrefix${track.displayName} (${track.codecId})"
        } else {
            "${idPrefix}Unsupported / Unknown Stream"
        }
        holder.tvSource.text = track.sourceDisplayName

        val detailParts = mutableListOf<String>()
        if (track.description.isNotBlank()) detailParts += track.description
        if (track.durationFormatted.isNotBlank()) detailParts += "Duration: ${track.durationFormatted}"
        if (track.detectedDelayMs != 0) detailParts += "Detected delay: ${track.detectedDelayMs}ms"
        if (track.unused) detailParts += "Unselected in MPLS"
        holder.tvDetails.text = detailParts.joinToString(" • ").ifEmpty { "No extra metadata reported." }

        val optSummary = track.optionsSummary()
        if (optSummary.isNotEmpty()) {
            holder.tvOptions.visibility = View.VISIBLE
            holder.tvOptions.text = "META: $optSummary"
        } else {
            holder.tvOptions.visibility = View.GONE
        }

        holder.btnUp.isEnabled = position > 0
        holder.btnUp.alpha = if (position > 0) 1f else 0.3f
        holder.btnDown.isEnabled = position < items.size - 1
        holder.btnDown.alpha = if (position < items.size - 1) 1f else 0.3f
        holder.btnUp.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) onMoveUp(pos)
        }
        holder.btnDown.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) onMoveDown(pos)
        }
        holder.btnConfig.isEnabled = track.detected
        holder.btnConfig.setOnClickListener { onConfigure(track) }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val cbEnabled: CheckBox = view.findViewById(R.id.cb_track_enabled)
        val ivType: ImageView = view.findViewById(R.id.iv_track_type)
        val tvTitle: TextView = view.findViewById(R.id.tv_track_title)
        val tvSource: TextView = view.findViewById(R.id.tv_track_source)
        val tvDetails: TextView = view.findViewById(R.id.tv_track_details)
        val tvOptions: TextView = view.findViewById(R.id.tv_track_options_summary)
        val btnUp: ImageButton = view.findViewById(R.id.btn_track_up)
        val btnDown: ImageButton = view.findViewById(R.id.btn_track_down)
        val btnConfig: Button = view.findViewById(R.id.btn_track_config)
    }
}
