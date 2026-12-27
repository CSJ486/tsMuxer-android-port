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
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.model.MetaGenerator
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

@Suppress("DEPRECATION")
class MetaEditorFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private lateinit var etMeta: EditText

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        when (requestCode) {
            REQ_EXPORT_META -> {
                data?.data?.let { uri ->
                    try {
                        requireContext().contentResolver.openOutputStream(uri, "w")?.use { out ->
                            out.write(etMeta.text.toString().toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        Snackbar.make(requireView(), "Exported UTF-8 .meta file.", Snackbar.LENGTH_SHORT).show()
                    } catch (t: Throwable) {
                        Snackbar.make(requireView(), "Export failed: ${t.message}", Snackbar.LENGTH_LONG).show()
                    }
                }
            }
            REQ_IMPORT_META -> {
                data?.data?.let { uri ->
                    try {
                        val content = requireContext().contentResolver.openInputStream(uri)?.use { input ->
                            input.bufferedReader(Charsets.UTF_8).readText()
                        }.orEmpty()
                        if (content.isBlank()) {
                            Snackbar.make(requireView(), "Selected .meta file is empty.", Snackbar.LENGTH_LONG).show()
                        } else {
                            etMeta.setText(content)
                            val check = MetaGenerator.validateRawMeta(content, TsMuxerEngine.supportsSrtRendering())
                            val msg = if (check.valid) {
                                "Imported .meta file. Tap 'Use Custom META' to apply."
                            } else {
                                "Imported with issues: ${check.errors.first()}"
                            }
                            Snackbar.make(requireView(), msg, Snackbar.LENGTH_LONG).show()
                        }
                    } catch (t: Throwable) {
                        Snackbar.make(requireView(), "Import failed: ${t.message}", Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_meta_editor, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val tvMode: TextView = view.findViewById(R.id.tv_meta_mode)
        etMeta = view.findViewById(R.id.et_meta_content)
        val btnRegen: Button = view.findViewById(R.id.btn_meta_regenerate)
        val btnApply: Button = view.findViewById(R.id.btn_meta_apply)
        val btnValidate: Button = view.findViewById(R.id.btn_meta_validate)
        val btnCopy: Button = view.findViewById(R.id.btn_meta_copy)
        val btnImport: Button = view.findViewById(R.id.btn_meta_import)
        val btnReset: Button = view.findViewById(R.id.btn_meta_reset)
        val btnExport: Button = view.findViewById(R.id.btn_meta_export)

        etMeta.setText(viewModel.buildPreviewMeta())

        btnRegen.setOnClickListener {
            viewModel.setCustomMeta(null)
            etMeta.setText(viewModel.buildPreviewMeta())
            Snackbar.make(view, "Regenerated META from detected tracks and options.", Snackbar.LENGTH_SHORT).show()
        }

        btnApply.setOnClickListener {
            val content = etMeta.text.toString().trim()
            val result = MetaGenerator.validateRawMeta(content, TsMuxerEngine.supportsSrtRendering())
            if (!result.valid) {
                Snackbar.make(view, result.errors.first(), Snackbar.LENGTH_LONG).show()
                return@setOnClickListener
            }
            viewModel.setCustomMeta(content + "\n")
            val suffix = if (result.warnings.isNotEmpty()) " (${result.warnings.size} warning(s))" else ""
            Snackbar.make(view, "Custom META saved for next mux job$suffix.", Snackbar.LENGTH_SHORT).show()
        }

        btnValidate.setOnClickListener {
            val result = MetaGenerator.validateRawMeta(
                metaText = etMeta.text.toString(),
                supportsSrtRendering = TsMuxerEngine.supportsSrtRendering()
            )
            val sb = StringBuilder()
            if (result.valid && result.warnings.isEmpty()) {
                sb.append("META syntax check passed with no errors or warnings.")
            } else {
                if (result.errors.isNotEmpty()) {
                    sb.appendLine("Errors:")
                    result.errors.forEach { sb.appendLine("• $it") }
                }
                if (result.warnings.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.appendLine()
                    sb.appendLine("Warnings:")
                    result.warnings.forEach { sb.appendLine("• $it") }
                }
            }
            AlertDialog.Builder(requireContext())
                .setTitle(if (result.valid) "META Valid" else "META Validation Failed")
                .setMessage(sb.toString().trim())
                .setPositiveButton("OK", null)
                .show()
        }

        btnCopy.setOnClickListener {
            val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("tsMuxer META", etMeta.text.toString()))
            Snackbar.make(view, getString(R.string.meta_copied), Snackbar.LENGTH_SHORT).show()
        }

        btnImport.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQ_IMPORT_META)
        }

        btnReset.setOnClickListener {
            viewModel.setCustomMeta(null)
            etMeta.setText(viewModel.buildPreviewMeta())
            Snackbar.make(view, "Switched back to automatic META generation.", Snackbar.LENGTH_SHORT).show()
        }

        btnExport.setOnClickListener {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "tsmuxer_config.meta")
            }
            startActivityForResult(intent, REQ_EXPORT_META)
        }

        viewLifecycleOwner.lifecycleScope.launchWhenStarted {
            launch {
                viewModel.customMeta.collect { custom ->
                    tvMode.text = if (custom.isNullOrBlank()) {
                        getString(R.string.meta_mode_auto)
                    } else {
                        getString(R.string.meta_mode_custom)
                    }
                }
            }
        }
    }

    companion object {
        private const val REQ_EXPORT_META = 301
        private const val REQ_IMPORT_META = 302
    }
}
