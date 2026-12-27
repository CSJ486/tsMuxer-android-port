package com.example.tsmuxerandroid.ui.components

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.model.JobStatus
import com.example.tsmuxerandroid.model.MuxJob

class JobAdapter(
    private val onCancel: (MuxJob) -> Unit,
    private val onDelete: (MuxJob) -> Unit,
    private val onViewLog: (MuxJob) -> Unit,
    private val onOpenOutput: (MuxJob) -> Unit
) : RecyclerView.Adapter<JobAdapter.VH>() {

    private var items: List<MuxJob> = emptyList()

    fun submitList(newItems: List<MuxJob>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_job, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val job = items[position]
        val ctx = holder.itemView.context

        holder.tvName.text = job.jobName
        holder.tvStatus.text = job.status.name
        val statusColor = when (job.status) {
            JobStatus.COMPLETED -> R.color.statusSuccess
            JobStatus.FAILED -> R.color.statusError
            JobStatus.CANCELLED, JobStatus.CANCELLING -> R.color.statusWarning
            else -> R.color.statusInfo
        }
        holder.tvStatus.setTextColor(ContextCompat.getColor(ctx, statusColor))

        val inputsStr = job.inputNames.joinToString(", ")
        holder.tvMeta.text = "${job.format.displayLabel} • ${job.elapsedSeconds}s\nInputs: $inputsStr\nOutput: ${job.outputName}"

        if (job.status == JobStatus.RUNNING || job.status == JobStatus.CANCELLING) {
            holder.pb.visibility = View.VISIBLE
            if (job.progressPercent >= 0.0) {
                holder.pb.isIndeterminate = false
                holder.pb.progress = job.progressPercent.toInt().coerceIn(0, 100)
            } else {
                holder.pb.isIndeterminate = true
            }
            holder.btnCancel.visibility = View.VISIBLE
            holder.btnCancel.setOnClickListener { onCancel(job) }
            holder.btnDelete.visibility = View.GONE
        } else {
            holder.pb.visibility = View.GONE
            holder.btnCancel.visibility = View.GONE
            holder.btnDelete.visibility = View.VISIBLE
            holder.btnDelete.setOnClickListener { onDelete(job) }
        }

        if (!job.errorMessage.isNullOrBlank()) {
            holder.tvError.visibility = View.VISIBLE
            holder.tvError.text = job.errorMessage
        } else {
            holder.tvError.visibility = View.GONE
        }

        holder.btnLog.setOnClickListener { onViewLog(job) }
        if (job.status == JobStatus.COMPLETED && job.outputUriString.isNotBlank()) {
            holder.btnOpen.visibility = View.VISIBLE
            holder.btnOpen.setOnClickListener { onOpenOutput(job) }
        } else {
            holder.btnOpen.visibility = View.GONE
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tv_job_name)
        val tvStatus: TextView = view.findViewById(R.id.tv_job_status)
        val tvMeta: TextView = view.findViewById(R.id.tv_job_meta)
        val pb: ProgressBar = view.findViewById(R.id.pb_job)
        val tvError: TextView = view.findViewById(R.id.tv_job_error)
        val btnCancel: Button = view.findViewById(R.id.btn_job_cancel)
        val btnDelete: Button = view.findViewById(R.id.btn_job_delete)
        val btnLog: Button = view.findViewById(R.id.btn_job_log)
        val btnOpen: Button = view.findViewById(R.id.btn_job_open)
    }
}
