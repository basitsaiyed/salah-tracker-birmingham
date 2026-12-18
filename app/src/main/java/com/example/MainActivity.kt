package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.notifications.PrayerNotificationHelper
import com.example.ui.AppViewModelFactory
import com.example.ui.components.LaunchSplashOverlay
import com.example.ui.history.HistoryViewModel
import com.example.ui.navigation.SalahTrackerRoot
import com.example.ui.qada.QadaViewModel
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.SalahTrackerTheme
import com.example.ui.today.TodayViewModel

class MainActivity : ComponentActivity() {

    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as SalahTrackerApp
        val factory = AppViewModelFactory(app)

        setContent {
            val todayViewModel: TodayViewModel = viewModel(factory = factory)
            val historyViewModel: HistoryViewModel = viewModel(factory = factory)
            val qadaViewModel: QadaViewModel = viewModel(factory = factory)
            val settingsViewModel: SettingsViewModel = viewModel(factory = factory)

            val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
            var showLaunchAnimation by rememberSaveable { mutableStateOf(true) }
            var askedNotifPermission by rememberSaveable { mutableStateOf(false) }

            LaunchedEffect(showLaunchAnimation) {
                if (!showLaunchAnimation && !askedNotifPermission) {
                    askedNotifPermission = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !PrayerNotificationHelper.hasNotificationPermission(this@MainActivity)
                    ) {
                        requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            SalahTrackerTheme(darkTheme = settingsState.preferences.isDarkMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SalahTrackerRoot(
                        todayViewModel = todayViewModel,
                        historyViewModel = historyViewModel,
                        qadaViewModel = qadaViewModel,
                        settingsViewModel = settingsViewModel,
                        isLaunchSplashVisible = showLaunchAnimation
                    )
                    if (showLaunchAnimation) {
                        LaunchSplashOverlay(
                            onFinished = { showLaunchAnimation = false }
                        )
                    }
                }
            }
        }
    }
}
