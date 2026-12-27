package com.example.tsmuxerandroid.ui.screens

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.model.MediaTrack
import com.example.tsmuxerandroid.model.TrackType
import com.example.tsmuxerandroid.ui.components.TrackAdapter
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class TracksFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var adapter: TrackAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tracks, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val cardSrtNotice: View = view.findViewById(R.id.card_srt_notice)
        val tvCount: TextView = view.findViewById(R.id.tv_track_count)
        val tvEmpty: TextView = view.findViewById(R.id.tv_empty_tracks)
        val rvTracks: RecyclerView = view.findViewById(R.id.rv_tracks)
        val btnRedetect: Button = view.findViewById(R.id.btn_redetect_tracks)

        val layoutBatch: View = view.findViewById(R.id.layout_track_batch_actions)
        val btnAll: Button = view.findViewById(R.id.btn_tracks_all)
        val btnNone: Button = view.findViewById(R.id.btn_tracks_none)
        val btnVideo: Button = view.findViewById(R.id.btn_tracks_video)
        val btnAudio: Button = view.findViewById(R.id.btn_tracks_audio)

        cardSrtNotice.visibility = if (TsMuxerEngine.supportsSrtRendering()) View.GONE else View.VISIBLE

        adapter = TrackAdapter(
            onToggleEnabled = { track, enabled -> viewModel.setTrackEnabled(track.id, enabled) },
            onMoveUp = { idx -> viewModel.moveTrack(idx, -1) },
            onMoveDown = { idx -> viewModel.moveTrack(idx, 1) },
            onConfigure = { track -> showTrackConfigDialog(track) }
        )
        rvTracks.layoutManager = LinearLayoutManager(requireContext())
        rvTracks.adapter = adapter
        btnRedetect.setOnClickListener { viewModel.detectAllTracks() }
        btnAll.setOnClickListener { viewModel.setAllTracksEnabled(true) }
        btnNone.setOnClickListener { viewModel.setAllTracksEnabled(false) }
        btnVideo.setOnClickListener { viewModel.selectTracksByType(TrackType.VIDEO) }
        btnAudio.setOnClickListener { viewModel.selectTracksByType(TrackType.AUDIO) }

        viewLifecycleOwner.lifecycleScope.launchWhenStarted {
            launch {
                viewModel.tracks.collect { list ->
                    adapter.submitList(list)
                    val enabled = list.count { it.enabled && it.detected }
                    val vCount = list.count { it.type == TrackType.VIDEO }
                    val aCount = list.count { it.type == TrackType.AUDIO }
                    val sCount = list.count { it.type == TrackType.SUBTITLE }
                    tvCount.text = if (list.isEmpty()) {
                        "Tracks: 0 detected"
                    } else {
                        "$enabled/${list.size} selected (${vCount}V • ${aCount}A • ${sCount}S)"
                    }
                    layoutBatch.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                    tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                    rvTracks.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun showTrackConfigDialog(track: MediaTrack) {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_track_config, null)
        val etLang: EditText = dialogView.findViewById(R.id.et_cfg_lang)
        val tilDelay: View = dialogView.findViewById(R.id.til_cfg_delay)
        val etDelay: EditText = dialogView.findViewById(R.id.et_cfg_delay)
        val layoutVideo: LinearLayout = dialogView.findViewById(R.id.layout_cfg_video)
        val layoutAudio: LinearLayout = dialogView.findViewById(R.id.layout_cfg_audio)
        val layoutSub: LinearLayout = dialogView.findViewById(R.id.layout_cfg_subtitle)

        val etFps: EditText = dialogView.findViewById(R.id.et_cfg_fps)
        val etAr: EditText = dialogView.findViewById(R.id.et_cfg_ar)
        val tilLevel: View = dialogView.findViewById(R.id.til_cfg_level)
        val etLevel: EditText = dialogView.findViewById(R.id.et_cfg_level)
        val cbInsertSei: CheckBox = dialogView.findViewById(R.id.cb_cfg_insert_sei)
        val cbForceSei: CheckBox = dialogView.findViewById(R.id.cb_cfg_force_sei)
        val cbContSps: CheckBox = dialogView.findViewById(R.id.cb_cfg_cont_sps)
        val cbDelPulldown: CheckBox = dialogView.findViewById(R.id.cb_cfg_del_pulldown)
        val cbDownDts: CheckBox = dialogView.findViewById(R.id.cb_cfg_down_dts)
        val cbDownAc3: CheckBox = dialogView.findViewById(R.id.cb_cfg_down_ac3)
        val etSubW: EditText = dialogView.findViewById(R.id.et_cfg_sub_width)
        val etSubH: EditText = dialogView.findViewById(R.id.et_cfg_sub_height)
        val cbSecondary: CheckBox = dialogView.findViewById(R.id.cb_cfg_secondary)
        val cbDefault: CheckBox = dialogView.findViewById(R.id.cb_cfg_default)

        etLang.setText(track.lang)
        etDelay.setText(track.timeshiftMs.toString())
        etFps.setText(track.fpsOverride)
        etAr.setText(track.aspectRatioOverride)
        etLevel.setText(track.h264LevelOverride)
        cbInsertSei.isChecked = track.insertSei
        cbForceSei.isChecked = track.forceSei
        cbContSps.isChecked = track.contSps
        cbDelPulldown.isChecked = track.delPulldown
        cbDownDts.isChecked = track.downToDts
        cbDownAc3.isChecked = track.downToAc3
        etSubW.setText(track.subVideoWidth)
        etSubH.setText(track.subVideoHeight)
        cbSecondary.isChecked = track.markSecondary
        cbDefault.isChecked = track.markDefault

        tilDelay.visibility = if (track.type == TrackType.AUDIO || track.type == TrackType.SUBTITLE) View.VISIBLE else View.GONE
        layoutVideo.visibility = if (track.type == TrackType.VIDEO) View.VISIBLE else View.GONE
        tilLevel.visibility = if (track.isAvc) View.VISIBLE else View.GONE
        cbInsertSei.visibility = if (track.isAvc) View.VISIBLE else View.GONE
        cbForceSei.visibility = if (track.isAvc) View.VISIBLE else View.GONE
        cbContSps.visibility = if (track.isAvc) View.VISIBLE else View.GONE

        layoutAudio.visibility = if (track.type == TrackType.AUDIO) View.VISIBLE else View.GONE
        cbDownDts.visibility = if (track.isDts) View.VISIBLE else View.GONE
        cbDownAc3.visibility = if (track.isAc3OrTrueHd) View.VISIBLE else View.GONE

        layoutSub.visibility = if (track.type == TrackType.SUBTITLE) View.VISIBLE else View.GONE

        AlertDialog.Builder(requireContext())
            .setTitle("${getString(R.string.dialog_track_config_title)} #${track.trackId}")
            .setView(dialogView)
            .setPositiveButton("Apply") { _, _ ->
                val delayVal = etDelay.text.toString().trim().toIntOrNull() ?: 0
                val langVal = etLang.text.toString().trim().lowercase().ifBlank { "und" }
                viewModel.updateTrack(
                    track.copy(
                        lang = langVal,
                        timeshiftMs = delayVal,
                        fpsOverride = etFps.text.toString().trim(),
                        aspectRatioOverride = etAr.text.toString().trim(),
                        h264LevelOverride = etLevel.text.toString().trim(),
                        insertSei = cbInsertSei.isChecked,
                        forceSei = cbForceSei.isChecked,
                        contSps = cbContSps.isChecked,
                        delPulldown = cbDelPulldown.isChecked,
                        downToDts = cbDownDts.isChecked,
                        downToAc3 = cbDownAc3.isChecked,
                        subVideoWidth = etSubW.text.toString().trim(),
                        subVideoHeight = etSubH.text.toString().trim(),
                        markSecondary = cbSecondary.isChecked,
                        markDefault = cbDefault.isChecked
                    )
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
