/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.ui

import android.Manifest
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.hecht.wasambi.R
import de.hecht.wasambi.schedule.Schedule
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Lists the [schedules] of a light and lets the user edit them. */
@Composable
fun ScheduleSection(
    schedules: List<Schedule>,
    canDim: Boolean,
    newSchedule: () -> Schedule,
    onSave: (Schedule) -> Unit,
    onDelete: (Schedule) -> Unit,
) {
    var edited by remember { mutableStateOf<Schedule?>(null) }
    // The notifications are optional, so it doesn't matter what the user decides.
    val notificationRequest = rememberLauncherForActivityResult(RequestPermission()) {}

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.schedules),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { edited = newSchedule() }) { Text(stringResource(R.string.add)) }
        }
        Text(stringResource(R.string.schedules_hint), style = MaterialTheme.typography.bodySmall)
        for (schedule in schedules.sortedBy { it.on }) {
            ScheduleItem(
                schedule = schedule,
                onClick = { edited = schedule },
                onEnable = { onSave(schedule.copy(enabled = it)) },
            )
        }
    }

    edited?.let { schedule ->
        ScheduleDialog(
            initial = schedule,
            canDim = canDim,
            isNew = schedules.none { it.id == schedule.id },
            onSave = {
                edited = null
                onSave(it)
                notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onDelete = {
                edited = null
                onDelete(schedule)
            },
            onDismiss = { edited = null },
        )
    }
}

@Composable
private fun ScheduleItem(schedule: Schedule, onClick: () -> Unit, onEnable: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.time_span, formatTime(schedule.on), formatTime(schedule.off)),
                style = MaterialTheme.typography.bodyLarge,
            )
            val locale = currentLocale()
            Text(
                text = if (schedule.days.size == DayOfWeek.entries.size) {
                    stringResource(R.string.every_day)
                } else {
                    daysOfWeek(locale).filter { it in schedule.days }
                        .joinToString { it.getDisplayName(TextStyle.SHORT, locale) }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            schedule.rampUp?.let {
                Text(
                    text = stringResource(R.string.ramp_up_duration, formatDuration(it)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = schedule.enabled, onCheckedChange = onEnable)
    }
}

@Composable
private fun ScheduleDialog(
    initial: Schedule,
    canDim: Boolean,
    isNew: Boolean,
    onSave: (Schedule) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var schedule by remember { mutableStateOf(initial) }
    var pickingOn by remember { mutableStateOf(false) }
    var pickingOff by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.new_schedule else R.string.edit_schedule)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DaySelection(schedule.days, onChange = { schedule = schedule.copy(days = it) })
                TimeRow(stringResource(R.string.turn_on_at), schedule.on) { pickingOn = true }
                TimeRow(stringResource(R.string.turn_off_at), schedule.off) { pickingOff = true }
                if (schedule.on == schedule.off) {
                    Text(stringResource(R.string.times_equal), color = MaterialTheme.colorScheme.error)
                } else if (schedule.endsOnNextDay) {
                    Text(stringResource(R.string.ends_next_day))
                }
                if (canDim) RampUpSetting(schedule.rampUp) { schedule = schedule.copy(rampUp = it) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(schedule) },
                enabled = schedule.days.isNotEmpty() && schedule.on != schedule.off,
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )

    if (pickingOn) {
        TimeDialog(schedule.on, onDismiss = { pickingOn = false }) {
            schedule = schedule.copy(on = it)
            pickingOn = false
        }
    }
    if (pickingOff) {
        TimeDialog(schedule.off, onDismiss = { pickingOff = false }) {
            schedule = schedule.copy(off = it)
            pickingOff = false
        }
    }
}

@Composable
private fun DaySelection(selected: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val locale = currentLocale()
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (day in daysOfWeek(locale)) {
            val isSelected = day in selected
            val fullName = day.getDisplayName(TextStyle.FULL, locale)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .toggleable(isSelected) { onChange(if (it) selected + day else selected - day) }
                    .semantics { contentDescription = fullName },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = day.getDisplayName(TextStyle.NARROW, locale),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/** The durations that the user can choose from. */
private val RAMP_UP_STEPS = listOf(10.seconds, 15.seconds, 20.seconds, 30.seconds, 45.seconds) +
    listOf(1.0, 1.5, 2.0, 3.0, 4.0, 5.0).map { it.minutes }

private val DEFAULT_RAMP_UP = 1.minutes

@Composable
private fun RampUpSetting(rampUp: Duration?, onChange: (Duration?) -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(rampUp != null) { onChange(if (it) DEFAULT_RAMP_UP else null) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ramp_up),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = rampUp != null, onCheckedChange = null)
        }
        if (rampUp != null) {
            Text(
                text = stringResource(R.string.ramp_up_duration, formatDuration(rampUp)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = RAMP_UP_STEPS.indices.minBy { (RAMP_UP_STEPS[it] - rampUp).absoluteValue }.toFloat(),
                onValueChange = { onChange(RAMP_UP_STEPS[it.roundToInt()]) },
                valueRange = 0f..RAMP_UP_STEPS.lastIndex.toFloat(),
                steps = RAMP_UP_STEPS.size - 2,
            )
        }
    }
}

@Composable
private fun formatDuration(duration: Duration): String {
    val minutes = duration.inWholeMinutes.toInt()
    val seconds = (duration.inWholeSeconds % 60).toInt()
    return when {
        minutes == 0 -> stringResource(R.string.duration_seconds, seconds)
        seconds == 0 -> stringResource(R.string.duration_minutes, minutes)
        else -> stringResource(R.string.duration_minutes_seconds, minutes, seconds)
    }
}

@Composable
private fun TimeRow(label: String, time: LocalTime, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(formatTime(time), style = MaterialTheme.typography.headlineSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(initial: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(LocalContext.current),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun formatTime(time: LocalTime): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    return time.format(DateTimeFormatter.ofPattern(pattern, currentLocale()))
}

@Composable
private fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** The days in the order in which they are common at the user's place. */
private fun daysOfWeek(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return List(7) { first.plus(it.toLong()) }
}
