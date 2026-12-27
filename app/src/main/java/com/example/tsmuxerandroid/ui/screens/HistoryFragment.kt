package com.example.tsmuxerandroid.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.model.MuxJob
import com.example.tsmuxerandroid.ui.components.JobAdapter
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class HistoryFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var adapter: JobAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_history, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val tvCount: TextView = view.findViewById(R.id.tv_history_count)
        val tvEmpty: TextView = view.findViewById(R.id.tv_empty_history)
        val rvJobs: RecyclerView = view.findViewById(R.id.rv_jobs)
        val btnClear: Button = view.findViewById(R.id.btn_clear_history)

        adapter = JobAdapter(
            onCancel = { viewModel.cancelActiveMux() },
            onDelete = { job ->
                if (viewModel.deleteJob(job.id)) {
                    Snackbar.make(view, "Removed job '${job.jobName}'.", Snackbar.LENGTH_SHORT).show()
                }
            },
            onViewLog = { job -> showJobLogDialog(job) },
            onOpenOutput = { job -> openOutput(job) }
        )
        rvJobs.layoutManager = LinearLayoutManager(requireContext())
        rvJobs.adapter = adapter
        btnClear.setOnClickListener { viewModel.clearJobHistory() }

        viewLifecycleOwner.lifecycleScope.launchWhenStarted {
            launch {
                viewModel.jobs.collect { list ->
                    adapter.submitList(list)
                    tvCount.text = "Jobs: ${list.size}"
                    tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    rvJobs.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun showJobLogDialog(job: MuxJob) {
        val text = job.logExcerpt.ifBlank { "No log recorded for this job." }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val tv = TextView(requireContext()).apply {
            this.text = text
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(pad, pad, pad, pad)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(requireContext()).apply {
            addView(tv)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Log: ${job.jobName}")
            .setView(scroll)
            .setNeutralButton("Copy Log") { _, _ ->
                val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("tsMuxer Job Log", text))
                Snackbar.make(requireView(), getString(R.string.log_copied), Snackbar.LENGTH_SHORT).show()
            }
            .setPositiveButton("Close", null)
            .show()
    }

    private fun openOutput(job: MuxJob) {
        try {
            val uri = Uri.parse(job.outputUriString)
            val intent = if (job.format.isFolderOutput) {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "vnd.android.document/directory")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/mp2t")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            startActivity(intent)
        } catch (_: Throwable) {
            Snackbar.make(requireView(), "No viewer app available for ${job.outputName}", Snackbar.LENGTH_LONG).show()
        }
    }
}
