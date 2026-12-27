package com.example.tsmuxerandroid

import android.os.Bundle
import android.view.MenuItem
import android.widget.TextView
import androidx.activity.viewModels
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.tsmuxerandroid.engine.TsMuxerEngine
import com.example.tsmuxerandroid.ui.screens.AboutFragment
import com.example.tsmuxerandroid.ui.screens.HistoryFragment
import com.example.tsmuxerandroid.ui.screens.LogFragment
import com.example.tsmuxerandroid.ui.screens.MetaEditorFragment
import com.example.tsmuxerandroid.ui.screens.MuxerFragment
import com.example.tsmuxerandroid.ui.screens.SettingsFragment
import com.example.tsmuxerandroid.ui.screens.TracksFragment
import com.example.tsmuxerandroid.viewmodel.MainViewModel
import com.google.android.material.navigation.NavigationView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), NavigationView.OnNavigationItemSelectedListener {

    private val viewModel: MainViewModel by viewModels()
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var toolbar: Toolbar
    private var currentNavId: Int = R.id.nav_muxer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)

        drawerLayout = findViewById(R.id.drawer_layout)
        navView = findViewById(R.id.nav_view)
        navView.setNavigationItemSelectedListener(this)

        val toggle = ActionBarDrawerToggle(
            this,
            drawerLayout,
            toolbar,
            R.string.drawer_open,
            R.string.drawer_close
        )
        drawerLayout.addDrawerListener(toggle)
        toggle.syncState()

        val headerSubtitle = navView.getHeaderView(0)?.findViewById<TextView>(R.id.nav_header_subtitle)
        headerSubtitle?.text = "tsMuxeR ${TsMuxerEngine.getVersion()} (Offline)"

        if (savedInstanceState == null) {
            navigateTo(R.id.nav_muxer)
        } else {
            currentNavId = savedInstanceState.getInt(STATE_NAV_ID, R.id.nav_muxer)
            navView.setCheckedItem(currentNavId)
            toolbar.title = titleForNav(currentNavId)
        }

        lifecycleScope.launchWhenStarted {
            launch {
                viewModel.events.collect { msg ->
                    Snackbar.make(findViewById(R.id.coordinator_root), msg, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_NAV_ID, currentNavId)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        navigateTo(item.itemId)
        drawerLayout.closeDrawer(GravityCompat.START)
        return true
    }

    fun navigateTo(navId: Int) {
        currentNavId = navId
        navView.setCheckedItem(navId)
        toolbar.title = titleForNav(navId)

        val fragment: Fragment = when (navId) {
            R.id.nav_muxer -> MuxerFragment()
            R.id.nav_tracks -> TracksFragment()
            R.id.nav_meta -> MetaEditorFragment()
            R.id.nav_history -> HistoryFragment()
            R.id.nav_logs -> LogFragment()
            R.id.nav_settings -> SettingsFragment()
            R.id.nav_about -> AboutFragment()
            else -> MuxerFragment()
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .commit()
    }

    private fun titleForNav(navId: Int): CharSequence = when (navId) {
        R.id.nav_muxer -> getString(R.string.app_name)
        R.id.nav_tracks -> getString(R.string.nav_tracks)
        R.id.nav_meta -> getString(R.string.nav_meta)
        R.id.nav_history -> getString(R.string.nav_history)
        R.id.nav_logs -> getString(R.string.nav_logs)
        R.id.nav_settings -> getString(R.string.nav_settings)
        R.id.nav_about -> getString(R.string.nav_about)
        else -> getString(R.string.app_name)
    }

    override fun onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawer(GravityCompat.START)
        } else if (currentNavId != R.id.nav_muxer) {
            navigateTo(R.id.nav_muxer)
        } else {
            super.onBackPressed()
        }
    }

    companion object {
        private const val STATE_NAV_ID = "state_nav_id"
    }
}
