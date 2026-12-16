/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.hecht.wasambi.R
import de.hecht.wasambi.casambi.HueSaturation
import de.hecht.wasambi.casambi.Light
import de.hecht.wasambi.casambi.UnitState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LightScreen(
    light: Light,
    onBack: () -> Unit,
    onPower: (Boolean) -> Unit,
    onChange: (UnitState) -> Unit,
    schedules: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(light.name)
                        if (!light.online) {
                            Text(stringResource(R.string.offline), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                    }
                },
                actions = {
                    Switch(
                        checked = light.isOn,
                        onCheckedChange = onPower,
                        modifier = Modifier.padding(end = 16.dp),
                        enabled = light.online,
                    )
                },
            )
        },
    ) { padding ->
        val state = light.state
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            state.brightness?.let { brightness ->
                LabeledSlider(
                    label = stringResource(R.string.brightness),
                    valueText = stringResource(R.string.percent, (brightness * 100).roundToInt()),
                    value = brightness,
                    enabled = light.online,
                    onChange = { onChange(state.withBrightness(it)) },
                )
            }
            state.color?.let { color ->
                ColorWheel(
                    // While white is shown, the last color is stored but not visible.
                    color = if (state.showsTemperature) HueSaturation(0f, 0f) else color,
                    enabled = light.online,
                    onChange = { onChange(state.litUp().withColor(it)) },
                    modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
                )
            }
            val temperature = state.temperature
            val range = light.unit.fixture.temperatureRange
            if (temperature != null && range != null) {
                LabeledSlider(
                    label = stringResource(R.string.temperature),
                    valueText = stringResource(R.string.kelvin, temperature),
                    value = temperature.toFloat(),
                    range = range.first.toFloat()..range.last.toFloat(),
                    enabled = light.online,
                    onChange = { onChange(state.litUp().withTemperature(it.roundToInt())) },
                )
            }
            state.white?.let { white ->
                LabeledSlider(
                    label = stringResource(R.string.white),
                    valueText = stringResource(R.string.percent, (white * 100).roundToInt()),
                    value = white,
                    enabled = light.online,
                    onChange = { onChange(state.litUp().withWhite(it)) },
                )
            }
            schedules()
        }
    }
}

/** Choosing a color for a light that is off turns it on, as one couldn't see the color otherwise. */
private fun UnitState.litUp(): UnitState = if (brightness == 0f) withBrightness(1f) else this

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(valueText)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, enabled = enabled)
    }
}
