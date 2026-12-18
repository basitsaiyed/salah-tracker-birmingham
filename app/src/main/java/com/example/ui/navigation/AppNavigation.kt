package com.example.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.history.HistoryScreen
import com.example.ui.history.HistoryViewModel
import com.example.ui.logs.LogsScreen
import com.example.ui.qada.QadaScreen
import com.example.ui.qada.QadaViewModel
import com.example.ui.qada.RecordEditQadaSheet
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.SalahTheme
import com.example.ui.today.TodayScreen
import com.example.ui.today.TodayViewModel

enum class AppTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    TODAY("today", R.string.nav_today, Icons.Filled.Schedule, Icons.Outlined.Schedule, "tab_today"),
    HISTORY("history", R.string.nav_history, Icons.Filled.BarChart, Icons.Outlined.BarChart, "tab_history"),
    QADA("qada", R.string.nav_qada, Icons.Filled.CheckCircle, Icons.Outlined.CheckCircle, "tab_qada"),
    LOGS("logs", R.string.nav_logs, Icons.Filled.History, Icons.Outlined.History, "tab_logs"),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "tab_settings")
}

@Composable
fun SalahTrackerRoot(
    todayViewModel: TodayViewModel,
    historyViewModel: HistoryViewModel,
    qadaViewModel: QadaViewModel,
    settingsViewModel: SettingsViewModel,
    isLaunchSplashVisible: Boolean = false
) {
    var currentTab by rememberSaveable { mutableStateOf(AppTab.TODAY) }

    BackHandler(enabled = currentTab != AppTab.TODAY) {
        currentTab = AppTab.TODAY
    }

    val todayState by todayViewModel.uiState.collectAsStateWithLifecycle()
    val historyState by historyViewModel.uiState.collectAsStateWithLifecycle()
    val qadaAndLogsState by qadaViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = SalahTheme.colors.navBarContainer,
                        tonalElevation = 0.dp
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(tab.labelRes),
                                        maxLines = 1
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = SalahTheme.colors.navIndicator,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = SalahTheme.colors.navBarContainer
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = SalahTheme.colors.navIndicator,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        AppTab.TODAY -> TodayScreen(
                            uiState = todayState,
                            onSelectDate = todayViewModel::selectDate,
                            onRefresh = todayViewModel::refreshTimetable,
                            onTogglePrayed = todayViewModel::togglePrayed,
                            onToggleJamaat = todayViewModel::toggleJamaat,
                            onRescheduleNotifications = todayViewModel::rescheduleNotifications,
                            isLaunchSplashVisible = isLaunchSplashVisible
                        )
                        AppTab.HISTORY -> HistoryScreen(
                            uiState = historyState,
                            onPreviousMonth = historyViewModel::previousMonth,
                            onNextMonth = historyViewModel::nextMonth,
                            onSelectDay = historyViewModel::selectDay
                        )
                        AppTab.QADA -> QadaScreen(
                            uiState = qadaAndLogsState,
                            onOpenRecordSheet = qadaViewModel::openRecordSheet,
                            onOpenEditSheet = qadaViewModel::openEditSheet,
                            onCompleteQada = qadaViewModel::completeQada,
                            onIncrementTally = qadaViewModel::incrementTally,
                            onDecrementTally = qadaViewModel::decrementTally
                        )
                        AppTab.LOGS -> LogsScreen(
                            uiState = qadaAndLogsState,
                            onSelectFilter = qadaViewModel::setLogFilter
                        )
                        AppTab.SETTINGS -> SettingsScreen(
                            uiState = settingsState,
                            onToggleDarkMode = settingsViewModel::setDarkMode,
                            onSelectSourceMode = settingsViewModel::setTimetableSourceMode,
                            onSelectUploadMonthKey = settingsViewModel::selectUploadMonthKey,
                            onImportTimetableImage = settingsViewModel::importTimetableImage,
                            onClearTimetableImage = settingsViewModel::clearTimetableImage,
                            onClearImageUploadMessage = settingsViewModel::clearImageUploadMessage,
                            onToggle24Hour = settingsViewModel::set24HourFormat,
                            onToggleBirminghamClock = settingsViewModel::setBirminghamClock,
                            onToggleNotifyStart = settingsViewModel::setNotifyPrayerStart,
                            onToggleNotifyEndingSoon = settingsViewModel::setNotifyEndingSoon,
                            onSelectDailySyncMinutes = settingsViewModel::setDailySyncMinutes,
                            onExportJson = settingsViewModel::exportJsonToUri,
                            onImportJson = settingsViewModel::importJsonFromUri,
                            onExportCsv = settingsViewModel::exportCsvToUri,
                            onShareSummary = settingsViewModel::prepareShareSummary,
                            onClearExportStatus = settingsViewModel::clearExportStatus,
                            onRescheduleNotifications = settingsViewModel::rescheduleNotifications,
                            onRefreshFcm = settingsViewModel::refreshFcmSync
                        )
                    }
                }
            }

            RecordEditQadaSheet(
                sheetState = qadaAndLogsState.sheetState,
                useBirminghamClock = qadaAndLogsState.useBirminghamClock,
                onSelectPrayer = qadaViewModel::updateSheetPrayer,
                onSelectDate = qadaViewModel::updateSheetDate,
                onReasonChange = qadaViewModel::updateSheetReason,
                onDismiss = qadaViewModel::dismissSheet,
                onSave = qadaViewModel::saveSheet,
                onDelete = qadaViewModel::deleteEditingEntry
            )
        }
    }
}
