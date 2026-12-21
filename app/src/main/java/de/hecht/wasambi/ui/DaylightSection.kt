/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.hecht.wasambi.LightId
import de.hecht.wasambi.R
import de.hecht.wasambi.casambi.Light
import de.hecht.wasambi.hcl.Daylight
import de.hecht.wasambi.hcl.HclController
import de.hecht.wasambi.hcl.Sun
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Lets the user make a light follow the daylight (human centric lighting). */
@Composable
fun DaylightSection(hcl: HclController, id: LightId, light: Light) {
    val enabled = id in hcl.enabled.collectAsStateWithLifecycle().value
    val paused = id in hcl.paused.collectAsStateWithLifecycle().value
    val savedLocation by hcl.places.saved.collectAsStateWithLifecycle()
    val now by produceState(Instant.now()) {
        while (true) {
            delay(60_000)
            value = Instant.now()
        }
    }
    val hasTemperature = light.unit.fixture.temperatureRange != null

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(enabled) { hcl.setEnabled(id, it) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.daylight), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = stringResource(if (hasTemperature) R.string.daylight_hint else R.string.daylight_hint_brightness),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = enabled, onCheckedChange = null)
        }
        if (!enabled) return@Column

        if (paused) {
            Text(stringResource(R.string.daylight_paused), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { hcl.resume(id) }) { Text(stringResource(R.string.resume)) }
        } else {
            val target = hcl.target(light, now)
            val values = listOfNotNull(
                stringResource(R.string.kelvin, target.kelvin).takeIf { hasTemperature },
                stringResource(R.string.percent, (target.brightness * 100).roundToInt()),
            )
            Text(stringResource(R.string.daylight_now, values.joinToString(" · ")), style = MaterialTheme.typography.bodyMedium)
        }

        // The time zone may change, so the place is looked up again every hour.
        val place = remember(savedLocation, now.epochSecond / 3600) { hcl.places.current() }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val dawn = remember(place, today) {
            Sun.crossings(today, zone, place.location, Daylight.DAWN_ELEVATION).first
        }
        val evening = arrayOf(formatTime(Daylight.EVENING_START), formatTime(Daylight.NIGHT))
        Text(
            text = when {
                dawn == null -> stringResource(R.string.daylight_no_dawn, *evening)
                place.city != null -> stringResource(R.string.daylight_times_city, formatTime(dawn, zone), place.city, *evening)
                else -> stringResource(R.string.daylight_times_here, formatTime(dawn, zone), *evening)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LocationButton(hcl, usesTimeZone = savedLocation == null)
    }
}

@Composable
private fun LocationButton(hcl: HclController, usesTimeZone: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var locating by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    @SuppressLint("MissingPermission") // Only called with the permission.
    fun locate() {
        locating = true
        scope.launch {
            failed = !hcl.places.locate()
            locating = false
        }
    }
    val permissionRequest = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (granted) locate() else failed = true
    }

    if (usesTimeZone) {
        TextButton(
            enabled = !locating,
            onClick = {
                val permission = Manifest.permission.ACCESS_COARSE_LOCATION
                if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                    locate()
                } else {
                    permissionRequest.launch(permission)
                }
            },
        ) { Text(stringResource(if (locating) R.string.locating else R.string.use_my_location)) }
    } else {
        TextButton(onClick = { hcl.places.useTimeZone() }) { Text(stringResource(R.string.use_time_zone)) }
    }
    if (failed) {
        Text(
            text = stringResource(R.string.location_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun formatTime(time: Instant, zone: ZoneId): String = formatTime(time.atZone(zone).toLocalTime())

@Composable
private fun formatTime(time: LocalTime): String {
    val pattern = if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"
    return time.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
}
