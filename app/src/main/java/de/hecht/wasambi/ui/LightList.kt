/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.hecht.wasambi.LightId
import de.hecht.wasambi.NetworkManager
import de.hecht.wasambi.R
import de.hecht.wasambi.casambi.CasambiNetwork
import de.hecht.wasambi.casambi.Light
import de.hecht.wasambi.casambi.LoginError
import de.hecht.wasambi.casambi.NetworkState
import de.hecht.wasambi.casambi.NetworkStatus
import de.hecht.wasambi.hcl.HclController
import de.hecht.wasambi.schedule.Schedule
import de.hecht.wasambi.schedule.ScheduleStore
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
fun LightsApp(networkManager: NetworkManager, scheduleStore: ScheduleStore, hcl: HclController) {
    val schedules by scheduleStore.schedules.collectAsStateWithLifecycle()
    val networks by networkManager.networks.collectAsStateWithLifecycle()
    var selectedAddress by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedUnit by rememberSaveable { mutableStateOf<Int?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val states = networks.map { network ->
        val state by network.state.collectAsStateWithLifecycle()
        network to state
    }
    val selected = states.find { (network, _) -> network.address == selectedAddress }
    val light = selected?.second?.lights?.find { it.id == selectedUnit }

    // Turning on a light that follows the daylight with the right values avoids a visible change.
    val setPower = { network: CasambiNetwork, light: Light, on: Boolean ->
        val onState = if (on) hcl.stateWhenTurnedOn(LightId(network.address, light.id)) else null
        if (onState != null) network.setState(light, onState(light)) else network.setPower(light, on)
    }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(hcl, onBack = { showSettings = false })
    } else if (selected != null && light != null) {
        val close = { selectedUnit = null }
        BackHandler(onBack = close)
        val network = selected.first
        val id = LightId(network.address, light.id)
        LightScreen(
            light = light,
            onBack = close,
            onPower = { setPower(network, light, it) },
            onChange = {
                hcl.pause(id)
                network.setState(light, it)
            },
        ) {
            if (light.state.brightness != null || light.unit.fixture.temperatureRange != null) {
                DaylightSection(hcl, id, light)
            }
            ScheduleSection(
                schedules = schedules.filter { it.network == selectedAddress && it.unitId == light.id },
                canDim = light.state.brightness != null,
                newSchedule = {
                    Schedule(
                        network = selected.first.address,
                        unitId = light.id,
                        days = DayOfWeek.entries.toSet(),
                        on = LocalTime.of(18, 0),
                        off = LocalTime.of(22, 0),
                    )
                },
                onSave = scheduleStore::save,
                onDelete = scheduleStore::delete,
            )
        }
    } else {
        LightList(
            networks = states,
            onSettings = { showSettings = true },
            onPower = setPower,
            onForget = networkManager::forget,
            onSelect = { network, unit ->
                selectedAddress = network.address
                selectedUnit = unit.id
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LightList(
    networks: List<Pair<CasambiNetwork, NetworkState>>,
    onSettings: () -> Unit,
    onPower: (CasambiNetwork, Light, Boolean) -> Unit,
    onForget: (CasambiNetwork) -> Unit,
    onSelect: (CasambiNetwork, Light) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { padding ->
        if (networks.isEmpty()) {
            Column(
                modifier = Modifier.padding(padding).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Text(stringResource(R.string.searching))
            }
        }
        LazyColumn(contentPadding = padding, modifier = Modifier.fillMaxSize()) {
            for ((network, state) in networks) {
                item(key = network.address) {
                    NetworkHeader(network, state, onForget = { onForget(network) })
                }
                items(
                    items = state.lights.sortedWith(compareBy({ !it.online }, { it.name.lowercase() })),
                    key = { "${network.address}/${it.id}" },
                ) { light ->
                    LightItem(
                        light = light,
                        onClick = { onSelect(network, light) },
                        onPower = { onPower(network, light, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkHeader(network: CasambiNetwork, state: NetworkState, onForget: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.name ?: stringResource(R.string.unknown_network, network.address),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                val status = when (state.status) {
                    NetworkStatus.LOADING -> R.string.loading
                    NetworkStatus.UNREGISTERED -> R.string.unregistered
                    NetworkStatus.PASSWORD_REQUIRED -> R.string.password_required
                    NetworkStatus.LOGGING_IN -> R.string.logging_in
                    NetworkStatus.CONNECTING -> R.string.connecting
                    NetworkStatus.CONNECTED -> null
                }
                if (status != null) {
                    Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.status == NetworkStatus.CONNECTING || state.status == NetworkStatus.CONNECTED) {
                NetworkMenu(onForget)
            }
        }
        if (state.status == NetworkStatus.PASSWORD_REQUIRED) {
            PasswordForm(state.loginError, network::submitPassword)
        }
    }
}

@Composable
private fun NetworkMenu(onForget: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.forget_network)) },
                onClick = {
                    expanded = false
                    onForget()
                },
            )
        }
    }
}

@Composable
private fun PasswordForm(error: LoginError?, onSubmit: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val submit = { if (password.isNotEmpty()) onSubmit(password) }
    Row(
        modifier = Modifier.padding(end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            modifier = Modifier.weight(1f),
            label = { Text(stringResource(R.string.password)) },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let {
                {
                    Text(
                        stringResource(
                            when (it) {
                                LoginError.WRONG_PASSWORD -> R.string.wrong_password
                                LoginError.NOT_REACHABLE -> R.string.cloud_not_reachable
                            },
                        ),
                    )
                }
            },
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        stringResource(if (visible) R.string.hide_password else R.string.show_password),
                    )
                }
            },
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
        Button(onClick = submit, enabled = password.isNotEmpty()) {
            Text(stringResource(R.string.log_in))
        }
    }
}

@Composable
private fun LightItem(light: Light, onClick: () -> Unit, onPower: (Boolean) -> Unit) {
    ListItem(
        modifier = Modifier
            .clickable(enabled = light.online, onClick = onClick)
            .alpha(if (light.online) 1f else 0.5f),
        headlineContent = { Text(light.name) },
        supportingContent = {
            val brightness = light.state.brightness
            Text(
                when {
                    !light.online -> stringResource(R.string.offline)
                    !light.isOn -> stringResource(R.string.off)
                    brightness != null -> stringResource(R.string.percent, (brightness * 100).roundToInt())
                    else -> stringResource(R.string.on)
                },
            )
        },
        leadingContent = {
            val color = if (light.isOn && light.online) {
                light.state.displayColor
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
            Box(Modifier.size(40.dp).clip(CircleShape).background(color))
        },
        trailingContent = {
            Switch(checked = light.isOn, onCheckedChange = onPower, enabled = light.online)
        },
    )
}

@Composable
fun MessageScreen(message: String, action: String, onAction: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(32.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(message, textAlign = TextAlign.Center)
            Button(onClick = onAction) { Text(action) }
        }
    }
}
