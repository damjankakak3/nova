package hu.xtn.nova.ui.settings

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.TabletAndroid
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.protocol.device.DeviceKind
import hu.xtn.nova.protocol.device.LinkedDevice
import hu.xtn.nova.protocol.device.PairingCode
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.Requests
import hu.xtn.nova.ui.components.BackButton
import hu.xtn.nova.ui.components.EmptyState
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.formatDateTime
import hu.xtn.nova.ui.rememberSnackbar
import hu.xtn.nova.ui.sessionViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class LinkedDevicesViewModel(private val session: AccountSession) : ViewModel() {
    private val _devices = MutableStateFlow<List<LinkedDevice>?>(null)

    val requests = Requests(viewModelScope)

    /** Null until the server has answered. */
    val devices = _devices.asStateFlow()

    init {
        requests.run { _devices.value = session.devices.list() }
    }

    fun link(code: PairingCode) = requests.run {
        if (session.devices.link(code)) _devices.value = session.devices.list() else requests.fail(R.string.linking_failed)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkedDevicesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel = sessionViewModel { LinkedDevicesViewModel(it) }
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val isBusy by viewModel.requests.isBusy.collectAsStateWithLifecycle()
    val snackbar = viewModel.requests.rememberSnackbar()
    var isScanning by remember { mutableStateOf(false) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isScanning = it }

    if (isScanning) {
        BackHandler { isScanning = false }
        return QrScanner { text ->
            PairingCode.parse(text)?.let {
                isScanning = false
                viewModel.link(it)
            }
        }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.linked_devices)) }, navigationIcon = { BackButton(onBack) }) },
        floatingActionButton = {
            // Only the phone of the account can link others.
            if (!LocalSession.current.account.isLinked) ExtendedFloatingActionButton(
                { Text(stringResource(R.string.scan_code)) },
                { Icon(Icons.Rounded.QrCodeScanner, null) },
                { camera.launch(Manifest.permission.CAMERA) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (devices?.isEmpty() == true) EmptyState(Icons.Outlined.Devices, stringResource(R.string.no_linked_devices))
            LazyColumn {
                items(devices.orEmpty()) { device ->
                    SettingRow(
                        device.name.ifBlank { stringResource(R.string.unknown_device) },
                        icon = when (device.kind) {
                            DeviceKind.COMPUTER -> Icons.Outlined.Computer
                            DeviceKind.TABLET -> Icons.Outlined.TabletAndroid
                            DeviceKind.OTHER -> Icons.Outlined.Devices
                        },
                        value = listOf(device.location, formatDateTime(context, device.lastLoginMs)).filter(String::isNotBlank).joinToString("  ·  "),
                    )
                }
            }
            if (isBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
    }
}
