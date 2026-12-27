package com.example.tsmuxerandroid.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.engine.TsMuxerNative
import com.example.tsmuxerandroid.model.EngineLogEntry
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

@Suppress("DEPRECATION")
class LogFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private var selectedFilterIndex = 0
    private var latestEntries: List<EngineLogEntry> = emptyList()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_EXPORT_LOG && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri ->
                try {
                    val text = formatFilteredLogs(latestEntries)
                    requireContext().contentResolver.openOutputStream(uri, "w")?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    Snackbar.make(requireView(), "Engine log exported.", Snackbar.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Snackbar.make(requireView(), "Export failed: ${t.message}", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_log, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val spinnerFilter: Spinner = view.findViewById(R.id.spinner_log_filter)
        val btnShare: Button = view.findViewById(R.id.btn_log_share)
        val btnClear: Button = view.findViewById(R.id.btn_log_clear)
        val btnCopy: Button = view.findViewById(R.id.btn_log_copy)
        val btnExport: Button = view.findViewById(R.id.btn_log_export)
        val scrollLog: ScrollView = view.findViewById(R.id.scroll_log)
        val tvLog: TextView = view.findViewById(R.id.tv_full_log)

        val filterLabels = listOf(
            getString(R.string.log_filter_all),
            getString(R.string.log_filter_info),
            getString(R.string.log_filter_warn),
            getString(R.string.log_filter_error)
        )
        spinnerFilter.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            filterLabels
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        fun renderLogs() {
            val filtered = filterEntries(latestEntries)
            if (filtered.isEmpty()) {
                tvLog.text = if (latestEntries.isEmpty()) {
                    getString(R.string.log_empty)
                } else {
                    "No log entries match the selected filter."
                }
            } else {
                tvLog.text = formatFilteredLogs(latestEntries)
                scrollLog.post { scrollLog.fullScroll(View.FOCUS_DOWN) }
            }
        }

        spinnerFilter.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                selectedFilterIndex = position
                renderLogs()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        btnClear.setOnClickListener { viewModel.clearLogs() }
        btnCopy.setOnClickListener {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("tsMuxer Engine Log", formatFilteredLogs(latestEntries)))
            Snackbar.make(view, getString(R.string.log_copied), Snackbar.LENGTH_SHORT).show()
        }
        btnShare.setOnClickListener {
            val text = formatFilteredLogs(latestEntries)
            if (text.isBlank()) {
                Snackbar.make(view, getString(R.string.log_empty), Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "tsMuxer Android Engine Log")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(intent, "Share Engine Log"))
        }
        btnExport.setOnClickListener {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "tsmuxer_engine.log")
            }
            startActivityForResult(intent, REQ_EXPORT_LOG)
        }

        viewLifecycleOwner.lifecycleScope.launchWhenStarted {
            launch {
                viewModel.logs.collect { entries ->
                    latestEntries = entries
                    renderLogs()
                }
            }
        }
    }

    private fun filterEntries(entries: List<EngineLogEntry>): List<EngineLogEntry> {
        val maxLevel = when (selectedFilterIndex) {
            1 -> TsMuxerNative.LT_INFO
            2 -> TsMuxerNative.LT_WARN
            3 -> TsMuxerNative.LT_ERROR
            else -> Int.MAX_VALUE
        }
        return entries.filter { it.level <= maxLevel }
    }

    private fun formatFilteredLogs(entries: List<EngineLogEntry>): String {
        val filtered = filterEntries(entries)
        return filtered.joinToString("\n") { entry ->
            val tag = when {
                entry.level <= TsMuxerNative.LT_ERROR -> "E"
                entry.level == TsMuxerNative.LT_WARN -> "W"
                entry.level == TsMuxerNative.LT_INFO -> "I"
                else -> "D"
            }
            "[$tag] ${entry.message}"
        }
    }

    companion object {
        private const val REQ_EXPORT_LOG = 201
    }
}
