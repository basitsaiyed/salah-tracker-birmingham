package com.example.ui.today

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.domain.model.PrayerType
import com.example.domain.model.PrayerWindowUi
import com.example.domain.model.WeekDaySummaryUi
import com.example.ui.theme.SalahTheme

@Composable
fun TodayScreen(
    uiState: TodayUiState,
    onSelectDate: (String) -> Unit,
    onRefresh: () -> Unit,
    onTogglePrayed: (PrayerType) -> Unit,
    onToggleJamaat: (PrayerType) -> Unit,
    onRescheduleNotifications: () -> Unit = {},
    isLaunchSplashVisible: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val alarmManager = remember { context.getSystemService(Context.ALARM_SERVICE) as AlarmManager }
    var canExactAlarm by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) alarmManager.canScheduleExactAlarms() else true
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val nowCanExact = alarmManager.canScheduleExactAlarms()
                if (nowCanExact != canExactAlarm) {
                    canExactAlarm = nowCanExact
                    onRescheduleNotifications()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val exactAlarmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            canExactAlarm = alarmManager.canScheduleExactAlarms()
            onRescheduleNotifications()
        }
    }

    val showExactAlarmPrompt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !canExactAlarm &&
        uiState.notificationsEnabled

    var dismissedExactDialog by rememberSaveable { mutableStateOf(false) }

    val launchExactAlarmSettings = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            exactAlarmLauncher.launch(intent)
        }
    }

    if (showExactAlarmPrompt && !dismissedExactDialog && !isLaunchSplashVisible) {
        AlertDialog(
            onDismissRequest = { dismissedExactDialog = true },
            title = {
                Text(
                    text = stringResource(R.string.exact_alarm_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.exact_alarm_dialog_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        dismissedExactDialog = true
                        launchExactAlarmSettings()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("dialog_allow_exact_alarms")
                ) {
                    Text(stringResource(R.string.action_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { dismissedExactDialog = true },
                    modifier = Modifier.testTag("dialog_later_exact_alarms")
                ) {
                    Text(stringResource(R.string.action_later))
                }
            }
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        val useScrollableFallback = maxHeight < 520.dp

        if (useScrollableFallback) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    TodayHeader(
                        dateLabel = uiState.headerDateLabel,
                        hijriLabel = uiState.hijriDateLabel,
                        prayedCount = uiState.prayedCount,
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh
                    )
                }
                item {
                    SourceAndClockBar(uiState = uiState)
                }
                if (showExactAlarmPrompt) {
                    item {
                        ExactAlarmPromptStrip(onAllowClick = launchExactAlarmSettings)
                    }
                }
                item {
                    WeekStripCard(
                        weekDays = uiState.weekDays,
                        onSelectDate = onSelectDate
                    )
                }
                item {
                    PrayerSectionHeader()
                }
                if (uiState.offlineError != null && uiState.prayerWindows.isEmpty()) {
                    item { OfflineErrorCard(error = uiState.offlineError, onRefresh = onRefresh) }
                } else if (uiState.prayerWindows.isEmpty() && uiState.isRefreshing) {
                    item { LoadingIndicatorBox() }
                } else {
                    val fajr = uiState.prayerWindows.firstOrNull { it.prayerType == PrayerType.FAJR }
                    if (fajr != null) {
                        item(key = "FAJR") {
                            PrayerWindowCard(
                                window = fajr,
                                onTogglePrayed = { onTogglePrayed(PrayerType.FAJR) },
                                onToggleJamaat = { onToggleJamaat(PrayerType.FAJR) },
                                modifier = Modifier.heightIn(min = 66.dp)
                            )
                        }
                        item(key = "SUNRISE") {
                            SunriseStrip(sunriseDisplay = uiState.sunriseDisplay)
                        }
                    }
                    val remaining = uiState.prayerWindows.filter { it.prayerType != PrayerType.FAJR }
                    items(remaining, key = { it.prayerType.name }) { window ->
                        PrayerWindowCard(
                            window = window,
                            onTogglePrayed = { onTogglePrayed(window.prayerType) },
                            onToggleJamaat = { onToggleJamaat(window.prayerType) },
                            modifier = Modifier.heightIn(min = 66.dp)
                        )
                    }
                }
            }
        } else {
            // Fill the full viewport proportionally so all 5 prayers + Sunrise fit with zero dead bottom space
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TodayHeader(
                    dateLabel = uiState.headerDateLabel,
                    hijriLabel = uiState.hijriDateLabel,
                    prayedCount = uiState.prayedCount,
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh
                )

                SourceAndClockBar(uiState = uiState)

                if (showExactAlarmPrompt) {
                    ExactAlarmPromptStrip(onAllowClick = launchExactAlarmSettings)
                }

                WeekStripCard(
                    weekDays = uiState.weekDays,
                    onSelectDate = onSelectDate
                )

                PrayerSectionHeader()

                if (uiState.offlineError != null && uiState.prayerWindows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        OfflineErrorCard(error = uiState.offlineError, onRefresh = onRefresh)
                    }
                } else if (uiState.prayerWindows.isEmpty() && uiState.isRefreshing) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val fajr = uiState.prayerWindows.firstOrNull { it.prayerType == PrayerType.FAJR }
                        if (fajr != null) {
                            PrayerWindowCard(
                                window = fajr,
                                onTogglePrayed = { onTogglePrayed(PrayerType.FAJR) },
                                onToggleJamaat = { onToggleJamaat(PrayerType.FAJR) },
                                modifier = Modifier.weight(1f)
                            )
                            SunriseStrip(sunriseDisplay = uiState.sunriseDisplay)
                        }
                        val remaining = uiState.prayerWindows.filter { it.prayerType != PrayerType.FAJR }
                        remaining.forEach { window ->
                            PrayerWindowCard(
                                window = window,
                                onTogglePrayed = { onTogglePrayed(window.prayerType) },
                                onToggleJamaat = { onToggleJamaat(window.prayerType) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceAndClockBar(uiState: TodayUiState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(50),
            modifier = Modifier.weight(1f, fill = false)
        ) {
            Text(
                text = uiState.sourceLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${uiState.clockRegionTag} ${uiState.clockLabel}",
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ExactAlarmPromptStrip(onAllowClick: () -> Unit) {
    Surface(
        color = SalahTheme.colors.amberContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.upcomingBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onAllowClick)
            .testTag("today_exact_alarm_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Alarm,
                contentDescription = null,
                tint = SalahTheme.colors.amberAccent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.exact_alarm_banner_text),
                style = MaterialTheme.typography.labelMedium,
                color = SalahTheme.colors.onAmberContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = stringResource(R.string.action_allow),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun PrayerSectionHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.prayer_times_birmingham),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = stringResource(R.string.begins_jamaat_header),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OfflineErrorCard(error: String, onRefresh: () -> Unit) {
    Surface(
        color = SalahTheme.colors.amberContainer,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.upcomingBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = SalahTheme.colors.onAmberContainer
            )
            Text(
                text = "Tap to retry",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onRefresh() }
                    .padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun LoadingIndicatorBox() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun TodayHeader(
    dateLabel: String,
    hijriLabel: String,
    prayedCount: Int,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = dateLabel.ifBlank { stringResource(R.string.today_label) },
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = hijriLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            DailyProgressRing(prayedCount = prayedCount)
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("refresh_timings_button")
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_timings),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun DailyProgressRing(prayedCount: Int) {
    val progress by animateFloatAsState(
        targetValue = (prayedCount / 5f).coerceIn(0f, 1f),
        animationSpec = spring(),
        label = "daily_ring"
    )
    val trackColor = MaterialTheme.colorScheme.outline
    val activeColor = if (prayedCount >= 5) MaterialTheme.colorScheme.primary else SalahTheme.colors.amberAccent

    Box(
        modifier = Modifier.size(44.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 3.8.dp.toPx()
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (progress > 0f) {
                drawArc(
                    color = activeColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Text(
            text = "$prayedCount/5",
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun WeekStripCard(
    weekDays: List<WeekDaySummaryUi>,
    onSelectDate: (String) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            weekDays.forEach { day ->
                val isSelected = day.isSelected
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    label = "day_bg"
                )
                val textColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                val subTextColor = if (isSelected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(bgColor)
                        .clickable { onSelectDate(day.dateIso) }
                        .padding(vertical = 6.dp)
                        .testTag("week_day_${day.dateIso}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = day.dayLetter,
                        style = MaterialTheme.typography.labelSmall,
                        color = subTextColor
                    )
                    MiniDayRing(
                        dayNumber = day.dayNumber,
                        prayedCount = day.prayedCount,
                        isSelected = isSelected,
                        textColor = textColor
                    )
                    Box(
                        modifier = Modifier
                            .size(4.5.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isSelected -> MaterialTheme.colorScheme.onPrimary
                                    day.isToday -> MaterialTheme.colorScheme.primary
                                    else -> Color.Transparent
                                }
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniDayRing(
    dayNumber: String,
    prayedCount: Int,
    isSelected: Boolean,
    textColor: Color
) {
    val trackColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.3f)
    } else {
        MaterialTheme.colorScheme.outline
    }
    val ringColor = when {
        isSelected -> MaterialTheme.colorScheme.onPrimary
        prayedCount >= 5 -> MaterialTheme.colorScheme.primary
        prayedCount > 0 -> SalahTheme.colors.amberAccent
        else -> Color.Transparent
    }
    val progress = (prayedCount / 5f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier.size(31.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 2.3.dp.toPx()
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            if (progress > 0f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Text(
            text = dayNumber,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = textColor
        )
    }
}

@Composable
private fun SunriseStrip(sunriseDisplay: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, SalahTheme.colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.WbSunny,
                contentDescription = null,
                tint = SalahTheme.colors.amberAccent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Sunrise",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = sunriseDisplay,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PrayerWindowCard(
    window: PrayerWindowUi,
    onTogglePrayed: () -> Unit,
    onToggleJamaat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val salahColors = SalahTheme.colors

    val containerColor by animateColorAsState(
        targetValue = when {
            window.isJamaat -> salahColors.jamaatTint
            window.isPrayed -> salahColors.prayedTint
            window.isNext -> salahColors.upcomingTint
            else -> MaterialTheme.colorScheme.surface
        },
        label = "card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            window.isJamaat -> salahColors.jamaatBorder
            window.isNow -> MaterialTheme.colorScheme.primary
            window.isPrayed -> salahColors.prayedBorder
            window.isNext -> salahColors.upcomingBorder
            else -> salahColors.cardBorder
        },
        label = "card_border"
    )
    val borderWidth = if (window.isJamaat || window.isNow) 1.5.dp else 1.dp

    val iconBoxColor = when {
        window.isJamaat -> salahColors.jamaatPillContainer
        window.isPrayed || window.isNow -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val iconTint = when {
        window.isJamaat -> salahColors.jamaatAccent
        window.isPrayed || window.isNow -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("prayer_card_${window.prayerType.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBoxColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = prayerIcon(window.prayerType),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = window.prayerType.displayName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    if (window.isNow) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = stringResource(R.string.badge_now),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    letterSpacing = 0.4.sp
                                ),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.5.dp)
                            )
                        }
                    } else if (window.countdownLabel != null) {
                        Text(
                            text = window.countdownLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum",
                                fontSize = 11.sp
                            ),
                            color = salahColors.amberAccent,
                            maxLines = 1
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = window.displayStartTime,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            fontSize = 13.5.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = " · Jama'at ${window.displayJamaatTime}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFeatureSettings = "tnum",
                            fontSize = 11.5.sp
                        ),
                        color = if (window.isJamaat) salahColors.jamaatAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            JamaatTogglePill(
                isJamaat = window.isJamaat,
                prayerName = window.prayerType.displayName,
                onClick = onToggleJamaat
            )

            PrayedCircleToggle(
                isPrayed = window.isPrayed,
                isJamaat = window.isJamaat,
                prayerName = window.prayerType.displayName,
                onClick = onTogglePrayed
            )
        }
    }
}

@Composable
private fun JamaatTogglePill(
    isJamaat: Boolean,
    prayerName: String,
    onClick: () -> Unit
) {
    val salahColors = SalahTheme.colors
    val pillBg by animateColorAsState(
        targetValue = if (isJamaat) salahColors.jamaatAccent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        label = "jamaat_pill_bg"
    )
    val pillContent = if (isJamaat) salahColors.jamaatOnAccent else MaterialTheme.colorScheme.onSurfaceVariant
    val pillBorder = if (isJamaat) BorderStroke(1.dp, salahColors.jamaatAccent) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp)
            .testTag("jamaat_pill_${prayerName.lowercase()}"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = pillBg,
            shape = RoundedCornerShape(50),
            border = pillBorder
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (isJamaat) Icons.Rounded.Groups else Icons.Outlined.Groups,
                    contentDescription = "${stringResource(R.string.cd_toggle_jamaat)} $prayerName",
                    tint = pillContent,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.badge_jamaat),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp
                    ),
                    color = pillContent,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PrayedCircleToggle(
    isPrayed: Boolean,
    isJamaat: Boolean,
    prayerName: String,
    onClick: () -> Unit
) {
    val circleColor by animateColorAsState(
        targetValue = if (isPrayed) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "prayed_circle_bg"
    )
    val borderColor = if (isPrayed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(6.dp)
            .testTag("prayed_circle_${prayerName.lowercase()}"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(29.dp)
                .clip(CircleShape)
                .background(circleColor)
                .border(
                    width = if (isJamaat) 2.dp else 1.75.dp,
                    color = if (isJamaat) SalahTheme.colors.jamaatAccent else borderColor,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isPrayed) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "${stringResource(R.string.cd_toggle_prayed)} $prayerName",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private fun prayerIcon(prayer: PrayerType): ImageVector = when (prayer) {
    PrayerType.FAJR -> Icons.Outlined.WbTwilight
    PrayerType.DHUHR -> Icons.Outlined.LightMode
    PrayerType.ASR -> Icons.Outlined.WbSunny
    PrayerType.MAGHRIB -> Icons.Outlined.NightsStay
    PrayerType.ISHA -> Icons.Rounded.Bedtime
}
