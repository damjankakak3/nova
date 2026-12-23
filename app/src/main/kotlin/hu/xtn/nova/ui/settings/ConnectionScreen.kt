package hu.xtn.nova.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import hu.xtn.nova.R
import hu.xtn.nova.connection.ActiveNetwork
import hu.xtn.nova.connection.describe
import hu.xtn.nova.connection.describeFailure
import hu.xtn.nova.container
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.transport.ServerAddress
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.ChoiceRow
import hu.xtn.nova.ui.components.InfoRow
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.SettingsPage
import hu.xtn.nova.ui.components.SwitchRow
import hu.xtn.nova.ui.components.formatDateTime
import hu.xtn.nova.ui.components.formatDuration
import hu.xtn.nova.ui.components.formatTime
import kotlinx.coroutines.delay

@Composable
fun ConnectionScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.connection), onBack) {
    val context = LocalContext.current
    val client = LocalSession.current.client
    val store = context.container.settings
    val settings by store.settings.collectAsStateWithLifecycle()
    val state by client.state.collectAsStateWithLifecycle()
    val network by context.container.network.network.collectAsStateWithLifecycle()

    SettingRow(connectionStatus(), value = (state as? ConnectionState.Online)?.server?.toString().orEmpty()) { StatusDot(state) }
    SwitchRow(
        stringResource(R.string.connect_to_viber), settings.isConnected,
        { isOn -> store.update { it.copy(isConnected = isOn) } }, Icons.Outlined.PowerSettingsNew,
    )
    ServerRow(settings.server) { server -> store.update { it.copy(server = server) } }
    FilledTonalButton(client::reconnect, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(), enabled = settings.isConnected) {
        Text(stringResource(R.string.reconnect))
    }

    SectionTitle(stringResource(R.string.details))
    Details(state, network)

    SectionTitle(stringResource(R.string.background))
    SwitchRow(
        stringResource(R.string.stay_connected), settings.staysConnected,
        { isOn -> store.update { it.copy(staysConnected = isOn) } }, Icons.Outlined.Sync,
    )
    BatteryRow()
}

@Composable
private fun Details(state: ConnectionState, network: ActiveNetwork?) {
    val context = LocalContext.current
    val session = LocalSession.current
    val check by session.client.lastCheck.collectAsStateWithLifecycle()
    val failure by session.client.lastFailure.collectAsStateWithLifecycle()
    val waiting by remember { session.database.outbox().observeCount() }.collectAsStateWithLifecycle(0)
    InfoRow(
        stringResource(R.string.network),
        stringResource(
            when (network?.kind) {
                ActiveNetwork.Kind.WIFI -> R.string.wifi
                ActiveNetwork.Kind.MOBILE -> R.string.mobile_data
                ActiveNetwork.Kind.OTHER -> R.string.other_network
                null -> R.string.no_network
            },
        ),
    )
    if (state is ConnectionState.Online) {
        InfoRow(stringResource(R.string.connected_for), formatDuration(now() - state.sinceMs))
        InfoRow(stringResource(R.string.connection_id), state.clientId.toString())
    }
    check?.let { InfoRow(stringResource(R.string.response_time), "${it.roundTripMs} ms  ·  ${formatTime(context, it.atMs)}") }
    InfoRow(stringResource(R.string.waiting_messages), waiting.toString())
    failure?.let { InfoRow(stringResource(R.string.last_problem), describeFailure(context, it.cause) + "\n" + formatDateTime(context, it.atMs)) }
}

@Composable
private fun ServerRow(server: String, onSelect: (String) -> Unit) {
    var isTyping by remember { mutableStateOf(false) }
    val known = ServerAddress.KNOWN.map { it.toString() }
    val options = listOf("") + known + listOfNotNull(server.takeIf { it.isNotEmpty() && it !in known }) + OTHER
    ChoiceRow(
        stringResource(R.string.server), options, server,
        {
            when (it) {
                "" -> stringResource(R.string.automatic)
                OTHER -> stringResource(R.string.other_server)
                else -> it
            }
        },
        { if (it == OTHER) isTyping = true else onSelect(it) },
        Icons.Outlined.Dns,
    )
    if (!isTyping) return
    var text by rememberSaveable { mutableStateOf("") }
    val address = ServerAddress.parse(text)
    AlertDialog(
        onDismissRequest = { isTyping = false },
        title = { Text(stringResource(R.string.server)) },
        text = {
            OutlinedTextField(
                text, { text = it }, placeholder = { Text("52.0.252.2:${ServerAddress.DEFAULT_PORT}") },
                isError = text.isNotEmpty() && address == null, singleLine = true,
            )
        },
        confirmButton = {
            TextButton({ isTyping = false; onSelect(address.toString()) }, enabled = address != null) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton({ isTyping = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val OTHER = "other"

/** Without this permission a sleeping phone cuts the app off from the network. */
@SuppressLint("BatteryLife") // a messenger that has no push service depends on it
@Composable
private fun BatteryRow() {
    val context = LocalContext.current
    fun isUnrestricted() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    var isUnrestricted by remember { mutableStateOf(isUnrestricted()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isUnrestricted = isUnrestricted() }
    SettingRow(
        stringResource(R.string.battery),
        Modifier.clickable(enabled = !isUnrestricted) { context.askForBattery() },
        Icons.Outlined.BatteryFull,
        stringResource(if (isUnrestricted) R.string.battery_unrestricted else R.string.battery_restricted),
    )
}

@SuppressLint("BatteryLife")
private fun Context.askForBattery() = startActivity(Intent(ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

/** The state of the connection, counting down to the next attempt while there is none. */
@Composable
fun connectionStatus(): String {
    val context = LocalContext.current
    val state by LocalSession.current.client.state.collectAsStateWithLifecycle()
    val network by context.container.network.network.collectAsStateWithLifecycle()
    val retryAt = (state as? ConnectionState.Offline)?.retryAtMs
    val status = state.describe(context, network)
    if (retryAt == null || network == null) return status
    val seconds = ((retryAt - now()) / 1000).coerceAtLeast(0)
    return status + "  ·  " + stringResource(R.string.retry_in, seconds)
}

@Composable
fun StatusDot(state: ConnectionState, modifier: Modifier = Modifier) = Box(
    modifier.size(8.dp).background(
        when (state) {
            is ConnectionState.Online -> Color(0xFF22A559)
            is ConnectionState.Connecting -> Color(0xFFE0A100)
            is ConnectionState.Offline, is ConnectionState.SignedOut -> MaterialTheme.colorScheme.error
        },
        CircleShape,
    ),
)

/** The current time, updated every second. */
@Composable
private fun now(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    return now
}
