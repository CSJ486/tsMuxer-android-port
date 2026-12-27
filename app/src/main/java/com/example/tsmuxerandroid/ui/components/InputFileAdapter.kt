package com.example.tsmuxerandroid.ui.components

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.model.InputMediaFile
import com.example.tsmuxerandroid.storage.SafStorageBridge

class InputFileAdapter(
    private val onMoveUp: (Int) -> Unit,
    private val onMoveDown: (Int) -> Unit,
    private val onRemove: (InputMediaFile) -> Unit
) : RecyclerView.Adapter<InputFileAdapter.VH>() {

    private var items: List<InputMediaFile> = emptyList()

    fun submitList(newItems: List<InputMediaFile>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_input_file, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvName.text = item.displayName
        val ext = item.extension.uppercase().ifEmpty { "FILE" }
        holder.tvMeta.text = "$ext • ${SafStorageBridge.formatBytes(item.sizeBytes)}"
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
        holder.btnRemove.setOnClickListener { onRemove(item) }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tv_file_name)
        val tvMeta: TextView = view.findViewById(R.id.tv_file_meta)
        val btnUp: ImageButton = view.findViewById(R.id.btn_file_up)
        val btnDown: ImageButton = view.findViewById(R.id.btn_file_down)
        val btnRemove: ImageButton = view.findViewById(R.id.btn_file_remove)
    }
}
