package com.example.tsmuxerandroid.ui.screens

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.tsmuxerandroid.BuildConfig
import com.example.tsmuxerandroid.R
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.engine.TsMuxerNative

class AboutFragment : Fragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_about, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val tvEngine: TextView = view.findViewById(R.id.tv_about_engine)
        val tvCaps: TextView = view.findViewById(R.id.tv_about_capabilities)

        val loaded = TsMuxerNative.isLibraryLoaded
        val version = if (loaded) TsMuxerEngine.getVersion() else "Not loaded"
        val srtStatus = if (loaded && TsMuxerEngine.supportsSrtRendering()) {
            "Linked (FreeType2 enabled)"
        } else {
            "Not linked (PGS subtitles supported; SRT requires FreeType2)"
        }
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")

        tvEngine.text = if (loaded) {
            "Native engine: tsMuxeR $version (libtsmuxer_jni.so loaded)"
        } else {
            "Native engine failed to load: ${TsMuxerNative.libraryLoadError?.message ?: "Unknown error"}"
        }
        tvCaps.text = buildString {
            appendLine("Application ID: ${BuildConfig.APPLICATION_ID}")
            appendLine("App version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("SRT text-to-PGS rendering: $srtStatus")
            appendLine("SDK target: minSdk 23 / targetSdk 26 / compileSdk 29")
            append("Device API: ${Build.VERSION.SDK_INT} • ABIs: $abis")
        }
    }
}
