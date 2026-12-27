package com.example.tsmuxerandroid.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.MainActivity
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.model.MuxOptions
import com.example.tsmuxerandroid.model.MuxPreset
import com.example.tsmuxerandroid.model.OutputFormat
import com.example.tsmuxerandroid.storage.SafStorageBridge
import com.example.tsmuxerandroid.ui.components.InputFileAdapter
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import com.example.tsmuxerandroid.viewmodel.ProcessingState
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

@Suppress("DEPRECATION")
class MuxerFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var inputAdapter: InputFileAdapter

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK || data == null) return
        when (requestCode) {
            REQ_OPEN_FILES -> {
                val uris = mutableListOf<Uri>()
                val clipData = data.clipData
                if (clipData != null) {
                    for (i in 0 until clipData.itemCount) {
                        uris += clipData.getItemAt(i).uri
                    }
                } else {
                    data.data?.let { uris += it }
                }
                viewModel.addInputUris(uris)
            }
            REQ_CREATE_FILE -> {
                data.data?.let { uri ->
                    val info = SafStorageBridge.queryInputMediaFile(requireContext(), uri)
                    viewModel.setOutputDestination(uri, info.displayName)
                }
            }
            REQ_OPEN_TREE -> {
                data.data?.let { uri ->
                    val name = viewModel.inputs.value.firstOrNull()?.displayName
                        ?.substringBeforeLast('.')?.plus("_${viewModel.options.value.format.key.lowercase()}")
                        ?: "tsmuxer_${viewModel.options.value.format.key.lowercase()}"
                    viewModel.setOutputDestination(uri, name)
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_muxer, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val rvInputs: RecyclerView = view.findViewById(R.id.rv_inputs)
        val tvEmptyInputs: TextView = view.findViewById(R.id.tv_empty_inputs)
        val tvTracksSummary: TextView = view.findViewById(R.id.tv_tracks_summary)
        val spinnerFormat: Spinner = view.findViewById(R.id.spinner_output_format)
        val tvOutputDest: TextView = view.findViewById(R.id.tv_output_dest)
        val tvFormatNote: TextView = view.findViewById(R.id.tv_format_note)
        val layoutBlurayOpts: LinearLayout = view.findViewById(R.id.layout_bluray_opts)

        val spinnerPreset: Spinner = view.findViewById(R.id.spinner_preset)
        val tvPresetNote: TextView = view.findViewById(R.id.tv_preset_note)
        val cbVbr: CheckBox = view.findViewById(R.id.cb_vbr)
        val cbCbr: CheckBox = view.findViewById(R.id.cb_cbr)
        val etBitrate: EditText = view.findViewById(R.id.et_bitrate)
        val etVbvLen: EditText = view.findViewById(R.id.et_vbv_len)
        val etCutStart: EditText = view.findViewById(R.id.et_cut_start)
        val etCutEnd: EditText = view.findViewById(R.id.et_cut_end)
        val etSplitDur: EditText = view.findViewById(R.id.et_split_duration)
        val etSplitSize: EditText = view.findViewById(R.id.et_split_size)
        val etStartTime: EditText = view.findViewById(R.id.et_start_time)
        val cbNoPcrVideo: CheckBox = view.findViewById(R.id.cb_no_pcr_video)
        val cbNewAudioPes: CheckBox = view.findViewById(R.id.cb_new_audio_pes)
        val cbNoHdmv: CheckBox = view.findViewById(R.id.cb_no_hdmv_desc)
        val cbBlurayV3: CheckBox = view.findViewById(R.id.cb_bluray_v3)
        val cbBlankPl: CheckBox = view.findViewById(R.id.cb_insert_blank_pl)
        val etAutoChap: EditText = view.findViewById(R.id.et_auto_chapters)
        val etCustomChap: EditText = view.findViewById(R.id.et_custom_chapters)
        val etMplsOffset: EditText = view.findViewById(R.id.et_mpls_offset)
        val etM2tsOffset: EditText = view.findViewById(R.id.et_m2ts_offset)
        val etBlankOffset: EditText = view.findViewById(R.id.et_blank_offset)
        val etIsoDiskLabel: EditText = view.findViewById(R.id.et_iso_disk_label)

        val btnAddFiles: Button = view.findViewById(R.id.btn_add_files)
        val btnDetect: Button = view.findViewById(R.id.btn_detect_tracks)
        val btnClear: Button = view.findViewById(R.id.btn_clear_inputs)
        val btnChooseOut: Button = view.findViewById(R.id.btn_choose_output)
        val btnEditMeta: Button = view.findViewById(R.id.btn_edit_meta)
        val btnStartMux: Button = view.findViewById(R.id.btn_start_mux)
        val btnStopMux: Button = view.findViewById(R.id.btn_stop_mux)
        val btnOpenFullLog: Button = view.findViewById(R.id.btn_open_full_log)
        val fabAdd: FloatingActionButton = view.findViewById(R.id.fab_add_file)

        val tvStatus: TextView = view.findViewById(R.id.tv_status)
        val progressBar: ProgressBar = view.findViewById(R.id.progress_bar)
        val tvProgressDetail: TextView = view.findViewById(R.id.tv_progress_detail)
        val cardLiveLog: View = view.findViewById(R.id.card_live_log)
        val tvLogPreview: TextView = view.findViewById(R.id.tv_log_preview)

        cardLiveLog.visibility = if (viewModel.prefs.showLiveLogs) View.VISIBLE else View.GONE

        inputAdapter = InputFileAdapter(
            onMoveUp = { idx -> viewModel.moveInput(idx, -1) },
            onMoveDown = { idx -> viewModel.moveInput(idx, 1) },
            onRemove = { file -> viewModel.removeInput(file.id) }
        )
        rvInputs.layoutManager = LinearLayoutManager(requireContext())
        rvInputs.adapter = inputAdapter

        val formats = OutputFormat.values().toList()
        spinnerFormat.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            formats.map { it.displayLabel }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val presets = MuxPreset.values().toList()
        spinnerPreset.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_item,
            presets.map { it.displayLabel }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        tvPresetNote.text = MuxPreset.CUSTOM.description

        var isSyncingUi = false

        fun syncCheckBox(cb: CheckBox, checked: Boolean) {
            if (cb.isChecked != checked) cb.isChecked = checked
        }

        fun syncEditText(et: EditText, value: String) {
            if (et.text.toString() != value && !et.hasFocus()) {
                et.setText(value)
            }
        }

        fun syncUiFromOptions(opts: MuxOptions) {
            isSyncingUi = true
            try {
                val fmtIdx = formats.indexOf(opts.format).coerceAtLeast(0)
                if (spinnerFormat.selectedItemPosition != fmtIdx) {
                    spinnerFormat.setSelection(fmtIdx, false)
                }
                syncCheckBox(cbVbr, opts.vbr)
                syncCheckBox(cbCbr, opts.cbr)
                syncCheckBox(cbNoPcrVideo, opts.noPcrOnVideoPid)
                syncCheckBox(cbNewAudioPes, opts.newAudioPes)
                syncCheckBox(cbNoHdmv, opts.noHdmvDescriptors)
                syncCheckBox(cbBlurayV3, opts.blurayV3)
                syncCheckBox(cbBlankPl, opts.insertBlankPl)

                syncEditText(etBitrate, opts.bitrateKbps)
                syncEditText(etVbvLen, opts.vbvLenMs)
                syncEditText(etCutStart, opts.cutStart)
                syncEditText(etCutEnd, opts.cutEnd)
                syncEditText(etSplitDur, opts.splitDurationSec)
                syncEditText(etSplitSize, opts.splitSize)
                syncEditText(etStartTime, opts.startTime)
                syncEditText(etAutoChap, opts.autoChaptersMin)
                syncEditText(etCustomChap, opts.customChapters)
                syncEditText(etMplsOffset, opts.mplsOffset)
                syncEditText(etM2tsOffset, opts.m2tsOffset)
                syncEditText(etBlankOffset, opts.blankOffset)
                syncEditText(etIsoDiskLabel, opts.isoDiskLabel)
            } finally {
                isSyncingUi = false
            }
        }

        // Restore initial state from ViewModel before attaching listeners
        syncUiFromOptions(viewModel.options.value)

        spinnerFormat.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                if (isSyncingUi) return
                val selected = formats[position]
                if (viewModel.options.value.format != selected) {
                    viewModel.updateOptions { it.copy(format = selected) }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        spinnerPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                val preset = presets[position]
                tvPresetNote.text = preset.description
                if (isSyncingUi || preset == MuxPreset.CUSTOM) return
                viewModel.applyPreset(preset)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        // Bind option checkboxes cleanly with recursion guard
        cbVbr.setOnCheckedChangeListener { _, checked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            viewModel.updateOptions { it.copy(vbr = checked, cbr = if (checked) false else it.cbr) }
        }
        cbCbr.setOnCheckedChangeListener { _, checked ->
            if (isSyncingUi) return@setOnCheckedChangeListener
            viewModel.updateOptions { it.copy(cbr = checked, vbr = if (checked) false else it.vbr) }
        }
        cbNoPcrVideo.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingUi) viewModel.updateOptions { it.copy(noPcrOnVideoPid = checked) }
        }
        cbNewAudioPes.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingUi) viewModel.updateOptions { it.copy(newAudioPes = checked) }
        }
        cbNoHdmv.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingUi) viewModel.updateOptions { it.copy(noHdmvDescriptors = checked) }
        }
        cbBlurayV3.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingUi) viewModel.updateOptions { it.copy(blurayV3 = checked) }
        }
        cbBlankPl.setOnCheckedChangeListener { _, checked ->
            if (!isSyncingUi) viewModel.updateOptions { it.copy(insertBlankPl = checked) }
        }

        fun bindText(et: EditText, onUpdate: (String) -> Unit) {
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (!isSyncingUi) onUpdate(s?.toString().orEmpty())
                }
            })
        }
        bindText(etBitrate) { v -> viewModel.updateOptions { it.copy(bitrateKbps = v) } }
        bindText(etVbvLen) { v -> viewModel.updateOptions { it.copy(vbvLenMs = v) } }
        bindText(etCutStart) { v -> viewModel.updateOptions { it.copy(cutStart = v) } }
        bindText(etCutEnd) { v -> viewModel.updateOptions { it.copy(cutEnd = v) } }
        bindText(etSplitDur) { v -> viewModel.updateOptions { it.copy(splitDurationSec = v) } }
        bindText(etSplitSize) { v -> viewModel.updateOptions { it.copy(splitSize = v) } }
        bindText(etStartTime) { v -> viewModel.updateOptions { it.copy(startTime = v) } }
        bindText(etAutoChap) { v -> viewModel.updateOptions { it.copy(autoChaptersMin = v) } }
        bindText(etCustomChap) { v -> viewModel.updateOptions { it.copy(customChapters = v) } }
        bindText(etMplsOffset) { v -> viewModel.updateOptions { it.copy(mplsOffset = v) } }
        bindText(etM2tsOffset) { v -> viewModel.updateOptions { it.copy(m2tsOffset = v) } }
        bindText(etBlankOffset) { v -> viewModel.updateOptions { it.copy(blankOffset = v) } }
        bindText(etIsoDiskLabel) { v -> viewModel.updateOptions { it.copy(isoDiskLabel = v) } }

        val pickFiles = {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, REQ_OPEN_FILES)
        }
        btnAddFiles.setOnClickListener { pickFiles() }
        fabAdd.setOnClickListener { pickFiles() }
        btnDetect.setOnClickListener { viewModel.detectAllTracks() }
        btnClear.setOnClickListener { viewModel.clearInputs() }

        btnChooseOut.setOnClickListener {
            val fmt = viewModel.options.value.format
            if (fmt.isFolderOutput) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                }
                startActivityForResult(intent, REQ_OPEN_TREE)
            } else {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/mp2t"
                    putExtra(Intent.EXTRA_TITLE, viewModel.suggestOutputFileName())
                }
                startActivityForResult(intent, REQ_CREATE_FILE)
            }
        }

        btnEditMeta.setOnClickListener { (activity as? MainActivity)?.navigateTo(R.id.nav_meta) }
        btnOpenFullLog.setOnClickListener { (activity as? MainActivity)?.navigateTo(R.id.nav_logs) }
        tvTracksSummary.setOnClickListener { (activity as? MainActivity)?.navigateTo(R.id.nav_tracks) }
        btnStartMux.setOnClickListener { viewModel.startMuxing() }
        btnStopMux.setOnClickListener { viewModel.cancelActiveMux() }

        viewLifecycleOwner.lifecycleScope.launchWhenStarted {
            launch {
                viewModel.inputs.collect { list ->
                    inputAdapter.submitList(list)
                    tvEmptyInputs.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    rvInputs.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                }
            }
            launch {
                viewModel.tracks.collect { tracks ->
                    if (tracks.isEmpty()) {
                        tvTracksSummary.visibility = View.GONE
                    } else {
                        val enabled = tracks.count { it.enabled && it.detected }
                        tvTracksSummary.visibility = View.VISIBLE
                        tvTracksSummary.text = "$enabled / ${tracks.size} track(s) selected — tap to configure Tracks"
                    }
                }
            }
            launch {
                viewModel.options.collect { opts ->
                    syncUiFromOptions(opts)
                    layoutBlurayOpts.visibility = if (opts.format.isBlurayFamily) View.VISIBLE else View.GONE
                    tvFormatNote.text = opts.format.description
                }
            }
            launch {
                viewModel.outputDisplayName.collect { name ->
                    tvOutputDest.text = name ?: getString(R.string.no_output_selected)
                }
            }
            launch {
                viewModel.processingState.collect { state ->
                    when (state) {
                        is ProcessingState.Idle -> {
                            btnStartMux.isEnabled = true
                            btnDetect.isEnabled = true
                            btnStopMux.visibility = View.GONE
                            progressBar.isIndeterminate = false
                        }
                        is ProcessingState.Inspecting -> {
                            btnStartMux.isEnabled = false
                            btnDetect.isEnabled = false
                            btnStopMux.visibility = View.GONE
                            progressBar.isIndeterminate = true
                            tvStatus.text = getString(R.string.status_inspecting)
                            tvProgressDetail.text = ""
                        }
                        is ProcessingState.Muxing -> {
                            btnStartMux.isEnabled = false
                            btnDetect.isEnabled = false
                            btnStopMux.visibility = View.VISIBLE
                            btnStopMux.isEnabled = true
                            tvStatus.text = getString(R.string.status_running)
                            if (state.percent >= 0.0) {
                                progressBar.isIndeterminate = false
                                progressBar.progress = state.percent.toInt().coerceIn(0, 100)
                            } else {
                                progressBar.isIndeterminate = true
                            }
                            tvProgressDetail.text = state.message
                        }
                        is ProcessingState.Cancelling -> {
                            btnStopMux.isEnabled = false
                            progressBar.isIndeterminate = true
                            tvStatus.text = getString(R.string.status_cancelling)
                        }
                    }
                }
            }
            launch {
                viewModel.lastStatusMessage.collect { msg ->
                    if (viewModel.processingState.value is ProcessingState.Idle) {
                        tvStatus.text = msg
                        if (msg.startsWith("Completed")) {
                            progressBar.progress = 100
                        }
                    }
                }
            }
            launch {
                viewModel.logs.collect { entries ->
                    if (entries.isEmpty()) {
                        tvLogPreview.text = getString(R.string.log_empty)
                    } else {
                        tvLogPreview.text = entries.takeLast(8).joinToString("\n") { it.message }
                    }
                }
            }
        }
    }

    companion object {
        private const val REQ_OPEN_FILES = 101
        private const val REQ_CREATE_FILE = 102
        private const val REQ_OPEN_TREE = 103
    }
}
