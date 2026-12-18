package com.example.ui.settings

import android.Manifest
import android.app.AlarmManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.local.MonthlyImageStatus
import com.example.domain.model.PrayerType
import com.example.domain.model.TimetableSourceMode
import com.example.notifications.PrayerNotificationHelper
import com.example.ui.theme.SalahTheme
import com.example.util.PrayerTimeUtils

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onToggleDarkMode: (Boolean) -> Unit,
    onSelectSourceMode: (TimetableSourceMode) -> Unit,
    onSelectUploadMonthKey: (String) -> Unit,
    onImportTimetableImage: (Context, Uri) -> Unit,
    onClearTimetableImage: () -> Unit,
    onClearImageUploadMessage: () -> Unit,
    onToggle24Hour: (Boolean) -> Unit,
    onToggleBirminghamClock: (Boolean) -> Unit,
    onToggleNotifyStart: (Boolean) -> Unit,
    onToggleNotifyEndingSoon: (Boolean) -> Unit,
    onSelectDailySyncMinutes: (Int) -> Unit = {},
    onExportJson: (ContentResolver, Uri) -> Unit,
    onImportJson: (ContentResolver, Uri) -> Unit = { _, _ -> },
    onExportCsv: (ContentResolver, Uri) -> Unit,
    onShareSummary: ((String) -> Unit) -> Unit,
    onClearExportStatus: () -> Unit,
    onRescheduleNotifications: () -> Unit = {},
    onRefreshFcm: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasNotifPermission by remember {
        mutableStateOf(PrayerNotificationHelper.hasNotificationPermission(context))
    }
    val alarmManager = remember { context.getSystemService(Context.ALARM_SERVICE) as AlarmManager }
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var canExactAlarm by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) alarmManager.canScheduleExactAlarms() else true
        )
    }
    var isBatteryUnrestricted by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(context.packageName))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPermission = PrayerNotificationHelper.hasNotificationPermission(context)
                isBatteryUnrestricted = powerManager.isIgnoringBatteryOptimizations(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val updated = alarmManager.canScheduleExactAlarms()
                    if (updated != canExactAlarm) {
                        canExactAlarm = updated
                        onRescheduleNotifications()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }
    val exactAlarmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            canExactAlarm = alarmManager.canScheduleExactAlarms()
            onRescheduleNotifications()
        }
    }

    val pickTimetableImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onImportTimetableImage(context, uri)
        }
    }

    val jsonExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            onExportJson(context.contentResolver, uri)
        }
    }

    val jsonImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportJson(context.contentResolver, uri)
        }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            onExportCsv(context.contentResolver, uri)
        }
    }

    val prefs = uiState.preferences

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            item {
                QadaBreakdownCard(
                    totalQada = uiState.totalQada,
                    breakdown = uiState.qadaBreakdown
                )
            }

            // Appearance (Light / Dark mode switch)
            item {
                SettingsSectionCard(title = stringResource(R.string.appearance_title)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (prefs.isDarkMode) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.dark_mode_title),
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.dark_mode_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = prefs.isDarkMode,
                            onCheckedChange = onToggleDarkMode,
                            colors = appSwitchColors(),
                            modifier = Modifier.testTag("switch_dark_mode")
                        )
                    }
                }
            }

            // Prayer Times Source & Monthly Timetable Image (Tier 3)
            item {
                SettingsSectionCard(title = stringResource(R.string.prayer_times_source_title)) {
                    SourceRadioRow(
                        title = stringResource(R.string.source_option_mosque_title),
                        subtitle = stringResource(R.string.source_option_mosque_desc),
                        selected = prefs.timetableSourceMode == TimetableSourceMode.MOSQUE_WITH_FALLBACK,
                        onClick = { onSelectSourceMode(TimetableSourceMode.MOSQUE_WITH_FALLBACK) },
                        testTag = "radio_source_mosque"
                    )
                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    SourceRadioRow(
                        title = stringResource(R.string.source_option_aladhan_title),
                        subtitle = stringResource(R.string.source_option_aladhan_desc),
                        selected = prefs.timetableSourceMode == TimetableSourceMode.ALADHAN_ONLY,
                        onClick = { onSelectSourceMode(TimetableSourceMode.ALADHAN_ONLY) },
                        testTag = "radio_source_aladhan"
                    )

                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    MonthlyTimetableImagePanel(
                        status = uiState.monthlyImageStatus,
                        monthOptions = uiState.monthOptions,
                        selectedMonthKey = uiState.selectedUploadMonthKey,
                        isParsing = uiState.isParsingImage,
                        uploadMessage = uiState.imageUploadMessage,
                        onSelectMonthKey = onSelectUploadMonthKey,
                        onUploadClick = {
                            pickTimetableImageLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onClearClick = onClearTimetableImage,
                        onDismissMessage = onClearImageUploadMessage
                    )
                }
            }

            // Clock & Calculation
            item {
                SettingsSectionCard(title = stringResource(R.string.clock_calc_title)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.format_24h_title),
                        subtitle = stringResource(R.string.format_24h_desc),
                        checked = prefs.use24HourFormat,
                        onCheckedChange = onToggle24Hour,
                        testTag = "switch_24h_format"
                    )
                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.uk_clock_title),
                        subtitle = stringResource(R.string.uk_clock_desc),
                        checked = prefs.useBirminghamClock,
                        onCheckedChange = onToggleBirminghamClock,
                        testTag = "switch_uk_clock"
                    )
                }
            }

            // Notifications
            item {
                SettingsSectionCard(title = stringResource(R.string.notifications_title)) {
                    if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Surface(
                            color = SalahTheme.colors.amberContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.NotificationsActive,
                                    contentDescription = null,
                                    tint = SalahTheme.colors.amberAccent
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.permission_needed_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = SalahTheme.colors.onAmberContainer
                                    )
                                    Text(
                                        text = stringResource(R.string.permission_needed_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SalahTheme.colors.onAmberContainer
                                    )
                                }
                                Button(
                                    onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("enable_notif_permission_button")
                                ) {
                                    Text(stringResource(R.string.action_enable))
                                }
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = stringResource(R.string.notify_start_title),
                        subtitle = stringResource(R.string.notify_start_desc),
                        checked = prefs.notifyPrayerStart,
                        onCheckedChange = { enabled ->
                            if (enabled && !hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            onToggleNotifyStart(enabled)
                        },
                        testTag = "switch_notify_start"
                    )
                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    SettingsSwitchRow(
                        title = stringResource(R.string.notify_ending_title),
                        subtitle = stringResource(R.string.notify_ending_desc),
                        checked = prefs.notifyEndingSoon,
                        onCheckedChange = { enabled ->
                            if (enabled && !hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            onToggleNotifyEndingSoon(enabled)
                        },
                        testTag = "switch_notify_ending"
                    )

                    if (!canExactAlarm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            color = SalahTheme.colors.amberContainer,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.exact_alarm_needed_title),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = SalahTheme.colors.onAmberContainer
                                    )
                                    Text(
                                        text = stringResource(R.string.exact_alarm_needed_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SalahTheme.colors.onAmberContainer
                                    )
                                }
                                Button(
                                    onClick = {
                                        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                        exactAlarmLauncher.launch(intent)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("enable_exact_alarm_button")
                                ) {
                                    Text(stringResource(R.string.action_enable))
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    BatteryOptimizationStatusRow(
                        isUnrestricted = isBatteryUnrestricted,
                        onOpenSettings = {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            context.startActivity(intent)
                        }
                    )

                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    DailySyncScheduleRow(
                        selectedMinutes = prefs.dailySyncMinutes,
                        use24Hour = prefs.use24HourFormat,
                        onSelectMinutes = onSelectDailySyncMinutes
                    )

                    if (uiState.upcomingAlertsPreview.isNotEmpty()) {
                        HorizontalDivider(
                            color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                        QueuedAlertsPreviewBlock(
                            alerts = uiState.upcomingAlertsPreview,
                            isExactActive = canExactAlarm
                        )
                    }

                    HorizontalDivider(
                        color = SalahTheme.colors.cardBorder.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    FcmPushStatusBlock(
                        fcmStatus = uiState.fcmStatus,
                        use24Hour = prefs.use24HourFormat,
                        useBirminghamClock = prefs.useBirminghamClock,
                        onRefreshFcm = onRefreshFcm
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                PrayerNotificationHelper.showTestNotifications(context)
                            }
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("test_salah_alert_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.test_salah_alert_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Data & Export
            item {
                SettingsSectionCard(title = stringResource(R.string.data_export_title)) {
                    Text(
                        text = stringResource(R.string.data_export_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
                                jsonExportLauncher.launch("salah_tracker_backup_$today.json")
                            },
                            enabled = !uiState.isExporting,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("export_json_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "JSON",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val today = PrayerTimeUtils.todayIso(prefs.useBirminghamClock)
                                csvExportLauncher.launch("salah_tracker_report_$today.csv")
                            },
                            enabled = !uiState.isExporting,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("export_csv_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.TableChart,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "CSV",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            jsonImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        enabled = !uiState.isExporting,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("import_json_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.UploadFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.import_json_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            onShareSummary { summaryText ->
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "Salah Tracker Summary")
                                    putExtra(Intent.EXTRA_TEXT, summaryText)
                                }
                                context.startActivity(
                                    Intent.createChooser(sendIntent, "Share Salah Tracker Summary")
                                )
                            }
                        },
                        enabled = !uiState.isExporting,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("share_summary_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.share_summary_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    val status = uiState.exportStatusMessage
                    if (!status.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onClearExportStatus)
                                .testTag("export_status_banner")
                        ) {
                            Text(
                                text = status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun QadaBreakdownCard(
    totalQada: Int,
    breakdown: Map<PrayerType, Int>
) {
    val maxCount = (breakdown.values.maxOrNull() ?: 0).coerceAtLeast(1)

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.prayedBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.qada_breakdown_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "Total: $totalQada",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            PrayerType.entries.forEach { prayer ->
                val count = breakdown[prayer] ?: 0
                val fraction = if (totalQada == 0) 0f else (count.toFloat() / maxCount).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = prayer.displayName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "$count missed",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                    ) {
                        if (fraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 2.dp)
            )
            content()
        }
    }
}

@Composable
private fun SourceRadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
            colors = RadioButtonDefaults.colors(selectedColor = MaterialTheme.colorScheme.primary)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = appSwitchColors(),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun appSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
)

@Composable
private fun MonthlyTimetableImagePanel(
    status: MonthlyImageStatus,
    monthOptions: List<MonthChoiceOption>,
    selectedMonthKey: String,
    isParsing: Boolean,
    uploadMessage: String?,
    onSelectMonthKey: (String) -> Unit,
    onUploadClick: () -> Unit,
    onClearClick: () -> Unit,
    onDismissMessage: () -> Unit
) {
    val isActive = status is MonthlyImageStatus.Active

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.timetable_image_title),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            when (status) {
                is MonthlyImageStatus.Active -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "Active · ${status.dayCount}d",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                is MonthlyImageStatus.Expired -> {
                    Surface(
                        color = SalahTheme.colors.amberContainer,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "Expired",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = SalahTheme.colors.amberAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                MonthlyImageStatus.None -> Unit
            }
        }

        val description = when (status) {
            is MonthlyImageStatus.Active ->
                "Active for ${status.monthDisplayName} (${status.dayCount} days extracted). Expires automatically after ${status.expiresAtMonthEndLabel}."
            is MonthlyImageStatus.Expired ->
                "${status.previousMonthDisplayName} timetable image expired at month end. Upload this month's timetable image."
            MonthlyImageStatus.None ->
                stringResource(R.string.timetable_image_empty_desc)
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (monthOptions.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.timetable_image_target_month),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                monthOptions.forEach { option ->
                    val selected = option.monthKey == selectedMonthKey
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectMonthKey(option.monthKey) },
                        label = {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("chip_month_${option.monthKey}")
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onUploadClick,
                enabled = !isParsing,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("upload_timetable_image_button")
            ) {
                if (isParsing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Reading Timetable...",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (isActive) R.string.timetable_image_replace_button else R.string.timetable_image_upload_button
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (isActive) {
                IconButton(
                    onClick = onClearClick,
                    enabled = !isParsing,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_timetable_image_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.timetable_image_clear_cd),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        if (!uploadMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDismissMessage)
                    .testTag("timetable_image_status_banner")
            ) {
                Text(
                    text = uploadMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun BatteryOptimizationStatusRow(
    isUnrestricted: Boolean,
    onOpenSettings: () -> Unit
) {
    Surface(
        color = if (isUnrestricted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        } else {
            SalahTheme.colors.amberContainer
        },
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.battery_opt_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isUnrestricted) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        SalahTheme.colors.onAmberContainer
                    }
                )
                Text(
                    text = stringResource(
                        if (isUnrestricted) R.string.battery_opt_unrestricted else R.string.battery_opt_restricted
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isUnrestricted) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    } else {
                        SalahTheme.colors.onAmberContainer
                    }
                )
            }
            if (!isUnrestricted) {
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("open_battery_settings_button")
                ) {
                    Text(
                        text = stringResource(R.string.battery_opt_action),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailySyncScheduleRow(
    selectedMinutes: Int,
    use24Hour: Boolean,
    onSelectMinutes: (Int) -> Unit
) {
    val options = listOf(
        5,        // 12:05 AM
        4 * 60 + 30, // 4:30 AM
        5 * 60,   // 5:00 AM
        6 * 60    // 6:00 AM
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.daily_sync_title),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.daily_sync_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { mins ->
                val label = PrayerTimeUtils.formatTimeDisplay(
                    PrayerTimeUtils.minutesToTime24(mins),
                    use24Hour
                )
                FilterChip(
                    selected = selectedMinutes == mins,
                    onClick = { onSelectMinutes(mins) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.testTag("chip_daily_sync_$mins")
                )
            }
        }
    }
}

@Composable
private fun QueuedAlertsPreviewBlock(
    alerts: List<com.example.notifications.ScheduledPrayerAlert>,
    isExactActive: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.queued_alerts_title),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                color = if (isExactActive) MaterialTheme.colorScheme.primaryContainer else SalahTheme.colors.amberContainer,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = if (isExactActive) "Exact Queue" else "OS Delayed",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isExactActive) MaterialTheme.colorScheme.primary else SalahTheme.colors.amberAccent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        alerts.forEach { alert ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = alert.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = alert.displayTriggerTime,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FcmPushStatusBlock(
    fcmStatus: com.example.notifications.FcmPushStatus,
    use24Hour: Boolean,
    useBirminghamClock: Boolean,
    onRefreshFcm: () -> Unit
) {
    val clipboardManager = LocalClipboardManager.current
    var tokenCopied by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("fcm_status_block"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (fcmStatus.isConfigured) Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
                contentDescription = null,
                tint = if (fcmStatus.isConfigured) MaterialTheme.colorScheme.primary else SalahTheme.colors.amberAccent,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(R.string.fcm_section_title),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = if (fcmStatus.isConfigured) MaterialTheme.colorScheme.primaryContainer else SalahTheme.colors.amberContainer,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = stringResource(
                        if (fcmStatus.isConfigured) R.string.fcm_badge_connected else R.string.fcm_badge_setup_needed
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (fcmStatus.isConfigured) MaterialTheme.colorScheme.primary else SalahTheme.colors.amberAccent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Text(
            text = stringResource(
                if (fcmStatus.isConfigured) R.string.fcm_connected_desc else R.string.fcm_setup_needed_desc
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (fcmStatus.isConfigured) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TopicStatusChip(
                    label = if (fcmStatus.subscribedStartTopic) "Topic: bhm_salah_start ✓" else "Topic: bhm_salah_start (Off)",
                    active = fcmStatus.subscribedStartTopic
                )
                TopicStatusChip(
                    label = if (fcmStatus.subscribedEndingTopic) "Topic: bhm_salah_ending_20m ✓" else "Topic: bhm_salah_ending_20m (Off)",
                    active = fcmStatus.subscribedEndingTopic
                )
            }

            if (fcmStatus.fcmToken.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.fcm_token_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = fcmStatus.fcmToken,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("fcm_token_text")
                        )
                    }
                }
            }

            if (fcmStatus.lastPushReceivedAtMillis > 0L && fcmStatus.lastPushSummary.isNotBlank()) {
                val formattedTs = PrayerTimeUtils.formatActionTimestamp(
                    fcmStatus.lastPushReceivedAtMillis,
                    use24Hour,
                    useBirminghamClock
                )
                Text(
                    text = "Last FCM push: ${fcmStatus.lastPushSummary} ($formattedTs)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (!fcmStatus.errorMessage.isNullOrBlank()) {
                Text(
                    text = fcmStatus.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = SalahTheme.colors.amberAccent
                )
            }

            if (tokenCopied) {
                Text(
                    text = stringResource(R.string.fcm_token_copied),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (fcmStatus.fcmToken.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(fcmStatus.fcmToken))
                            tokenCopied = true
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("fcm_copy_token_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.fcm_copy_token),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                OutlinedButton(
                    onClick = onRefreshFcm,
                    enabled = !fcmStatus.isSyncing,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("fcm_sync_button")
                ) {
                    if (fcmStatus.isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Sync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.fcm_sync_button),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun TopicStatusChip(
    label: String,
    active: Boolean
) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}


