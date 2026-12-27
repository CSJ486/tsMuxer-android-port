package com.example.tsmuxerandroid.ui.screens

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.repository.PreferencesManager
import com.example.tsmuxerandroid.storage.SafStorageBridge
import com.google.android.material.snackbar.Snackbar

@Suppress("DEPRECATION")
class SettingsFragment : PreferenceFragmentCompat() {

    private lateinit var prefs: PreferencesManager
    private var defaultOutDirPref: Preference? = null

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_DIR && resultCode == Activity.RESULT_OK) {
            data?.data?.let { uri ->
                SafStorageBridge.takePersistablePermission(requireContext(), uri, writable = true)
                prefs.defaultOutputDirUri = uri.toString()
                defaultOutDirPref?.summary = uri.toString()
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences, rootKey)
        prefs = PreferencesManager(requireContext())

        findPreference<ListPreference>(PreferencesManager.KEY_THEME)?.setOnPreferenceChangeListener { _, newValue ->
            PreferencesManager.applyTheme(newValue as? String)
            true
        }

        val dirPref = findPreference<Preference>("pref_default_output_dir")
        defaultOutDirPref = dirPref
        dirPref?.summary = prefs.defaultOutputDirUri ?: "Not set (prompt on each job)"
        dirPref?.setOnPreferenceClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            startActivityForResult(intent, REQ_PICK_DIR)
            true
        }

        findPreference<Preference>("pref_clear_temp")?.setOnPreferenceClickListener {
            val freed = SafStorageBridge.clearTempDir(requireContext())
            view?.let { v ->
                Snackbar.make(v, "Cleared ${SafStorageBridge.formatBytes(freed)} of temporary files.", Snackbar.LENGTH_SHORT).show()
            }
            true
        }

        findPreference<Preference>("pref_engine_version")?.summary = buildString {
            append(TsMuxerEngine.getVersion())
            append(" • SRT FreeType2: ")
            append(if (TsMuxerEngine.supportsSrtRendering()) "Enabled" else "Not linked")
        }
    }

    companion object {
        private const val REQ_PICK_DIR = 401
    }
}
