/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package de.hecht.wasambi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.hecht.wasambi.ui.LightsApp
import de.hecht.wasambi.ui.MessageScreen
import de.hecht.wasambi.ui.theme.WasambiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WasambiTheme { Content() }
        }
    }

    @SuppressLint("MissingPermission") // Lint doesn't see that hasPermissions() checks them.
    @Composable
    private fun Content() {
        var granted by remember { mutableStateOf(hasPermissions()) }
        var denied by remember { mutableStateOf(false) }
        val permissionRequest = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
            granted = hasPermissions()
            denied = !granted
        }
        val bluetoothRequest = rememberLauncherForActivityResult(StartActivityForResult()) {}

        LaunchedEffect(Unit) {
            if (!granted) permissionRequest.launch(PERMISSIONS)
        }
        LifecycleStartEffect(granted) {
            // The permission can also be granted in the system settings.
            granted = hasPermissions()
            val started = granted
            if (started) wasambi.networks.start()
            onStopOrDispose { if (started) wasambi.networks.stop() }
        }

        val bluetoothEnabled by wasambi.networks.bluetoothEnabled.collectAsStateWithLifecycle()
        when {
            !granted -> MessageScreen(
                message = stringResource(R.string.permission_required),
                action = stringResource(R.string.grant_permission),
                onAction = {
                    // Android doesn't show the dialog anymore after it has been denied twice.
                    if (denied && !shouldShowRequestPermissionRationale(PERMISSIONS.first())) {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", packageName, null),
                            ),
                        )
                    } else {
                        permissionRequest.launch(PERMISSIONS)
                    }
                },
            )

            !bluetoothEnabled -> MessageScreen(
                message = stringResource(R.string.bluetooth_disabled),
                action = stringResource(R.string.enable_bluetooth),
                onAction = { bluetoothRequest.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
            )

            else -> LightsApp(wasambi.networks, wasambi.schedules, wasambi.hcl)
        }
    }

    private fun hasPermissions() = PERMISSIONS.all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}
