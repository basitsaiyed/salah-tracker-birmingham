package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.SalahTrackerApp
import com.example.ui.history.HistoryViewModel
import com.example.ui.qada.QadaViewModel
import com.example.ui.settings.SettingsViewModel
import com.example.ui.today.TodayViewModel

class AppViewModelFactory(private val app: SalahTrackerApp) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(TodayViewModel::class.java) -> {
                TodayViewModel(
                    timetableRepository = app.timetableRepository,
                    trackerRepository = app.trackerRepository,
                    preferencesRepository = app.userPreferencesRepository,
                    notificationScheduler = app.notificationScheduler
                ) as T
            }
            modelClass.isAssignableFrom(HistoryViewModel::class.java) -> {
                HistoryViewModel(
                    trackerRepository = app.trackerRepository,
                    preferencesRepository = app.userPreferencesRepository
                ) as T
            }
            modelClass.isAssignableFrom(QadaViewModel::class.java) -> {
                QadaViewModel(
                    trackerRepository = app.trackerRepository,
                    preferencesRepository = app.userPreferencesRepository
                ) as T
            }
            modelClass.isAssignableFrom(SettingsViewModel::class.java) -> {
                SettingsViewModel(
                    preferencesRepository = app.userPreferencesRepository,
                    trackerRepository = app.trackerRepository,
                    timetableRepository = app.timetableRepository,
                    monthlyImageStore = app.monthlyImageTimetableStore,
                    notificationScheduler = app.notificationScheduler,
                    fcmPushManager = app.fcmPushManager
                ) as T
            }
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
