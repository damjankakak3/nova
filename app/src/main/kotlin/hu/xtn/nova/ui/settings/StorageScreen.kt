package hu.xtn.nova.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import hu.xtn.nova.AccountSession
import hu.xtn.nova.R
import hu.xtn.nova.backup.BackupState
import hu.xtn.nova.data.MessageType
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.components.ConfirmDialog
import hu.xtn.nova.ui.components.InfoRow
import hu.xtn.nova.ui.components.SectionTitle
import hu.xtn.nova.ui.components.SettingRow
import hu.xtn.nova.ui.components.SettingsPage
import hu.xtn.nova.ui.components.SwitchRow
import hu.xtn.nova.ui.components.TextDialog
import hu.xtn.nova.ui.components.formatDateTime
import hu.xtn.nova.ui.sessionViewModel
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private enum class FileGroup(val label: Int, vararg types: MessageType) {
    PHOTOS(R.string.photos, MessageType.PHOTO, MessageType.GIF),
    VIDEOS(R.string.videos, MessageType.VIDEO, MessageType.VIDEO_NOTE),
    VOICE(R.string.voice_messages, MessageType.VOICE),
    FILES(R.string.files, MessageType.FILE),
    ;

    val types = types.toList()
}

private class StorageUse(val byGroup: Map<FileGroup, Long>, val messages: Long, val cache: Long) {
    val total: Long get() = byGroup.values.sum() + messages + cache
}

private class StorageViewModel(private val session: AccountSession, private val databaseSize: () -> Long) : ViewModel() {
    private val _use = MutableStateFlow<StorageUse?>(null)
    val use = _use.asStateFlow()

    init {
        measure()
    }

    private fun measure() {
        viewModelScope.launch(Dispatchers.IO) {
            val sizes = session.database.messages().filesByType().groupBy({ it.type }) { session.files[it.localFile].length() }
            _use.value = StorageUse(
                FileGroup.entries.associateWith { group -> group.types.sumOf { sizes[it].orEmpty().sum() } }, databaseSize(), session.files.cacheSize,
            )
        }
    }

    /** Deletes the files that others sent. The messages stay. */
    fun delete(group: FileGroup) {
        viewModelScope.launch(Dispatchers.IO) {
            session.database.messages().forgetFiles(group.types)
            session.files.deleteUnused(session.database)
            measure()
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            session.files.clearCache()
            measure()
        }
    }
}

@Composable
fun StorageScreen(onBack: () -> Unit) = SettingsPage(stringResource(R.string.storage), onBack) {
    val context = LocalContext.current
    val viewModel = sessionViewModel { StorageViewModel(it) { NovaDatabase.size(context) } }
    val use by viewModel.use.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<FileGroup?>(null) }
    val current = use ?: return@SettingsPage
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    InfoRow(stringResource(R.string.total), size(current.total))
    InfoRow(stringResource(R.string.messages), size(current.messages))
    SectionTitle(stringResource(R.string.media))
    current.byGroup.forEach { (group, bytes) ->
        SettingRow(stringResource(group.label), Modifier.clickable(enabled = bytes > 0) { deleting = group }, value = size(bytes))
    }
    SectionTitle(stringResource(R.string.cache))
    SettingRow(stringResource(R.string.clear_cache), Modifier.clickable(onClick = viewModel::clearCache), Icons.Outlined.CleaningServices, size(current.cache))

    BackupSection()
    deleting?.let { group ->
        ConfirmDialog(
            stringResource(R.string.delete_received, stringResource(group.label)), stringResource(R.string.delete),
            { viewModel.delete(group) }, { deleting = null },
            text = stringResource(R.string.delete_received_warning),
        )
    }
}

@Composable
private fun BackupSection() {
    val context = LocalContext.current
    val session = LocalSession.current
    val state by session.backup.state.collectAsStateWithLifecycle()
    val lastAt by session.backup.lastAt.collectAsStateWithLifecycle(null)
    var withMedia by rememberSaveable { mutableStateOf(true) }
    var password by rememberSaveable { mutableStateOf("") }
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { file ->
        val chosen = password
        password = ""
        if (file != null) session.launch { session.backup.write(file, chosen, withMedia) }
    }
    val status = when (val current = state) {
        is BackupState.Running -> "${(current.progress * 100).toInt()} %"
        BackupState.Failed -> stringResource(R.string.backup_failed)
        BackupState.Idle -> lastAt?.let { formatDateTime(context, it) }.orEmpty()
    }
    SectionTitle(stringResource(R.string.backup))
    SwitchRow(stringResource(R.string.backup_media), withMedia, { withMedia = it })
    SettingRow(
        stringResource(R.string.save_backup), Modifier.clickable(enabled = state !is BackupState.Running) { isAsking = true }, Icons.Outlined.Save, status,
    )
    if (isAsking) TextDialog(
        stringResource(R.string.new_password), stringResource(R.string.next),
        onConfirm = {
            password = it
            target.launch("Nova ${LocalDate.now()}.backup")
        },
        onDismiss = { isAsking = false }, keyboard = KeyboardType.Password, isValid = { it.length >= 8 },
    )
}
