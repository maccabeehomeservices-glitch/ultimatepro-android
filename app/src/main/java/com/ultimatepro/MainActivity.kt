package com.ultimatepro

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ultimatepro.domain.model.CompanyRef
import com.ultimatepro.service.AlertLink
import com.ultimatepro.ui.App
import com.ultimatepro.ui.common.ThemePreference
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * What this start of the app should open and say; App() handles and clears both. One per activity: on
 * a switch the closing screen must not take what is meant for the new one.
 */
class AppStart {
    val link = MutableStateFlow<AlertLink?>(null)
    val switchedTo = MutableStateFlow<CompanyRef?>(null)
    companion object {
    const val SWITCHED_NAME = "switched_to_name"
    const val SWITCHED_LOGO = "switched_to_logo"

    /** Starts the app fresh in the company the session is now in, so nothing of the other one stays on screen. */
    fun restart(activity: Activity, company: CompanyRef, route: String? = null) {
        activity.startActivity(Intent(activity, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(SWITCHED_NAME, company.name).putExtra(SWITCHED_LOGO, company.logo_url)
            .apply { if (route != null) putExtra(AlertLink.EXTRA_ROUTE, route) })
    }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var themePreference: ThemePreference
    private val start = AppStart()

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op — permission result handled silently */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) readIntent(intent)
        enableEdgeToEdge()
        requestPostNotificationsPermissionIfNeeded()
        setContent {
            val isDark by themePreference.darkTheme.collectAsState(initial = false)
            // testTags show as resource ids so the Maestro flows can find them (manual-close-btn, job-split, ...).
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.semantics { testTagsAsResourceId = true }) {
                App(
                    start        = start,
                    darkTheme    = isDark,
                    onToggleDark = { dark -> lifecycleScope.launch { themePreference.setDarkTheme(dark) } }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    // A tapped alert, or the start in another company. Reopening the app from the recent apps list
    // hands over the old intent again: that is not a new tap.
    private fun readIntent(intent: Intent?) {
        if (intent == null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        start.link.value = AlertLink.from(intent)
        intent.getStringExtra(AppStart.SWITCHED_NAME)?.let {
            start.switchedTo.value = CompanyRef(name = it, logo_url = intent.getStringExtra(AppStart.SWITCHED_LOGO))
        }
    }

    private fun requestPostNotificationsPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
