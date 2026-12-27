package hu.xtn.nova.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings.ACTION_APP_LOCALE_SETTINGS
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import hu.xtn.nova.data.Contact
import hu.xtn.nova.protocol.account.SessionFile
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.ConfirmDialog
import hu.xtn.nova.ui.components.InfoRow
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.navigation.AppearanceRoute
import hu.xtn.nova.ui.navigation.ChatSettingsRoute
import hu.xtn.nova.ui.navigation.ConnectionRoute
import hu.xtn.nova.ui.navigation.EncryptionRoute
import hu.xtn.nova.ui.navigation.LinkedDevicesRoute
import hu.xtn.nova.ui.navigation.NotificationSettingsRoute
import hu.xtn.nova.ui.navigation.PrivacyRoute
import hu.xtn.nova.ui.navigation.SafetyNumberRoute
import hu.xtn.nova.ui.navigation.SettingsRoute
import hu.xtn.nova.ui.navigation.StorageRoute
import hu.xtn.nova.ui.people.PersonRow
import java.io.OutputStream

fun NavGraphBuilder.settingsScreens(navController: NavController) {
    val back: () -> Unit = { navController.popBackStack() }
    composable<SettingsRoute> { SettingsScreen(navController::navigate) }
    composable<ConnectionRoute> { ConnectionScreen(back) }
    composable<AppearanceRoute> { AppearanceScreen(back) }
    composable<PrivacyRoute> { PrivacyScreen(back) }
    composable<ChatSettingsRoute> { ChatSettingsScreen(back) }
    composable<NotificationSettingsRoute> { NotificationSettingsScreen(back) }
    composable<StorageRoute> { StorageScreen(back) }
    composable<EncryptionRoute> { EncryptionScreen(back) { navController.navigate(SafetyNumberRoute(it)) } }
    composable<LinkedDevicesRoute> { LinkedDevicesScreen(back) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(onOpen: (route: Any) -> Unit) {
    val context = LocalContext.current
    val session = LocalSession.current
    val self by remember { session.database.contacts().observe(session.account.memberId) }.collectAsStateWithLifecycle(null)
    val connection by session.client.state.collectAsStateWithLifecycle()

    @Composable
    fun Page(label: Int, icon: ImageVector, route: Any) = SettingRow(stringResource(label), Modifier.clickable { onOpen(route) }, icon)

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.tab_settings)) }) }) { padding ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(padding).padding(bottom = 24.dp)) {
            PersonRow(self ?: Contact(session.account.memberId), detail = self?.phone.orEmpty())
            SettingRow(
                stringResource(R.string.connection), Modifier.clickable { onOpen(ConnectionRoute) }, Icons.Outlined.Cloud, connectionStatus(),
            ) { StatusDot(connection) }
            Page(R.string.appearance, Icons.Outlined.Palette, AppearanceRoute)
            Page(R.string.tab_chats, Icons.Outlined.ChatBubbleOutline, ChatSettingsRoute)
            Page(R.string.notifications, Icons.Outlined.Notifications, NotificationSettingsRoute)
            Page(R.string.privacy, Icons.Outlined.Shield, PrivacyRoute)
            Page(R.string.encryption, Icons.Outlined.Lock, EncryptionRoute)
            Page(R.string.storage, Icons.Outlined.Storage, StorageRoute)
            Page(R.string.linked_devices, Icons.Outlined.Devices, LinkedDevicesRoute)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) SettingRow(
                stringResource(R.string.language),
                Modifier.clickable { context.startActivity(Intent(ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}"))) },
                Icons.Outlined.Language,
            )
            AccountSection(session, context.container::signOut)
            InfoRow(stringResource(R.string.version), context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty())
        }
    }
}

@Composable
private fun AccountSection(session: AccountSession, onSignOut: () -> Unit) {
    val context = LocalContext.current
    var isExporting by remember { mutableStateOf(false) }
    var isSigningOut by remember { mutableStateOf(false) }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { file ->
        if (file != null) session.launch { session.export { context.contentResolver.openOutputStream(file, "wt") } }
    }
    SectionTitle(stringResource(R.string.account))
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
    open()?.let { SessionFile(account.credentials, account.keys, preKeys, account.isLinked).write(it) }
}
