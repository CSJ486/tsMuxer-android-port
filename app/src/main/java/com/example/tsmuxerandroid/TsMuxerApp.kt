package com.example.tsmuxerandroid

import android.app.Application
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.repository.JobRepository
import com.example.tsmuxerandroid.repository.PreferencesManager

class TsMuxerApp : Application() {

    lateinit var prefs: PreferencesManager
        private set

    lateinit var jobRepository: JobRepository
        private set

    override fun onCreate() {
        super.onCreate()
        prefs = PreferencesManager(this)
        prefs.applyTheme()
        jobRepository = JobRepository(this)
        TsMuxerEngine.ensureInitialized()
    }
}
