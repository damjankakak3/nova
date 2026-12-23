package hu.xtn.nova.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.container
import hu.xtn.nova.data.AutoDownload
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.Settings
import hu.xtn.nova.data.ThemeMode
import hu.xtn.nova.protocol.account.SessionFile
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.ChoiceRow
import hu.xtn.nova.ui.components.ConfirmDialog
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.SwitchRow
import hu.xtn.nova.ui.navigation.LinkedDevicesRoute
import hu.xtn.nova.ui.navigation.SettingsRoute
import hu.xtn.nova.ui.people.PersonRow
import java.io.OutputStream

fun NavGraphBuilder.settingsScreens(navController: NavController) {
    composable<SettingsRoute> { SettingsScreen { navController.navigate(LinkedDevicesRoute) } }
    composable<LinkedDevicesRoute> { LinkedDevicesScreen(navController::popBackStack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(onOpenDevices: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val session = LocalSession.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val self by remember { session.database.contacts().observe(session.account.memberId) }.collectAsStateWithLifecycle(null)
    val change = { update: (Settings) -> Settings -> container.settings.update(update) }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_settings)) }) }) { padding ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp)) {
            PersonRow(self ?: Contact(session.account.memberId), detail = self?.phone.orEmpty())

            SectionTitle(stringResource(R.string.appearance))
            ChoiceRow(
                stringResource(R.string.theme),
                ThemeMode.entries,
                settings.theme,
                {
                    stringResource(
                        when (it) {
                            ThemeMode.SYSTEM -> R.string.theme_system
                            ThemeMode.LIGHT -> R.string.theme_light
                            ThemeMode.DARK -> R.string.theme_dark
                        },
                    )
                },
                { theme -> change { it.copy(theme = theme) } },
                Icons.Outlined.Contrast,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(
                    stringResource(R.string.wallpaper_colors), settings.useWallpaperColors,
                    { isOn -> change { it.copy(useWallpaperColors = isOn) } }, Icons.Outlined.Palette,
                )
            }

            SectionTitle(stringResource(R.string.privacy))
            SwitchRow(
                stringResource(R.string.read_receipts), settings.sendsReadReceipts,
                { isOn -> change { it.copy(sendsReadReceipts = isOn) } }, Icons.Outlined.DoneAll,
            )
            SwitchRow(
                stringResource(R.string.typing_status), settings.sendsTyping,
                { isOn -> change { it.copy(sendsTyping = isOn) } }, Icons.Outlined.Keyboard,
            )

            SectionTitle(stringResource(R.string.messages))
            ChoiceRow(
                stringResource(R.string.auto_download),
                AutoDownload.entries,
                settings.autoDownload,
                {
                    stringResource(
                        when (it) {
                            AutoDownload.ALWAYS -> R.string.always
                            AutoDownload.WIFI -> R.string.on_wifi
                            AutoDownload.NEVER -> R.string.never
                        },
                    )
                },
                { choice -> change { it.copy(autoDownload = choice) } },
                Icons.Outlined.Download,
            )
            SwitchRow(
                stringResource(R.string.send_with_enter), settings.sendsWithEnter,
                { isOn -> change { it.copy(sendsWithEnter = isOn) } }, Icons.AutoMirrored.Outlined.KeyboardReturn,
            )
            SwitchRow(
                stringResource(R.string.notification_previews), settings.showsMessagePreviews,
                { isOn -> change { it.copy(showsMessagePreviews = isOn) } }, Icons.Outlined.Preview,
            )
            SwitchRow(
                stringResource(R.string.stay_connected), settings.staysConnected,
                { isOn -> change { it.copy(staysConnected = isOn) } }, Icons.Outlined.Sync,
            )

            AccountSection(session, onOpenDevices, container::signOut)
        }
    }
}

@Composable
private fun AccountSection(session: AccountSession, onOpenDevices: () -> Unit, onSignOut: () -> Unit) {
    val context = LocalContext.current
    var isExporting by remember { mutableStateOf(false) }
    var isSigningOut by remember { mutableStateOf(false) }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { file ->
        if (file != null) session.launch { session.export { context.contentResolver.openOutputStream(file, "wt") } }
    }
    SectionTitle(stringResource(R.string.account))
    SettingRow(stringResource(R.string.linked_devices), Modifier.clickable(onClick = onOpenDevices), Icons.Outlined.Devices)
    SettingRow(stringResource(R.string.export_session), Modifier.clickable { isExporting = true }, Icons.Outlined.FileUpload)
    SettingRow(
        stringResource(R.string.sign_out),
        Modifier.clickable { isSigningOut = true },
        Icons.AutoMirrored.Outlined.Logout,
        color = MaterialTheme.colorScheme.error,
    )
    if (isExporting) {
        ConfirmDialog(
            stringResource(R.string.export_session),
            stringResource(R.string.save),
            { target.launch("nova-session.zip") },
            { isExporting = false },
            text = stringResource(R.string.export_session_warning),
        )
    }
    if (isSigningOut) {
        ConfirmDialog(
            stringResource(R.string.sign_out_question),
            stringResource(R.string.sign_out),
            onSignOut,
            { isSigningOut = false },
            text = stringResource(R.string.sign_out_warning),
        )
    }
}

private suspend fun AccountSession.export(open: () -> OutputStream?) {
    val preKeys = database.keys().allPreKeys().map { it.toPreKey() }
    open()?.let { SessionFile(account.credentials, account.keys, preKeys).write(it) }
}
