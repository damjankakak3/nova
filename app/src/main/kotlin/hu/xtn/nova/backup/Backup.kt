package hu.xtn.nova.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.connection.Awake
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.media.MediaFiles
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val ACCOUNT = "account.json"
private const val SETTINGS = "settings.json"
private const val DATABASE = "database/"
private const val MEDIA = "media/"

sealed interface BackupState {
    data object Idle : BackupState
    data class Running(val progress: Float) : BackupState
    data object Failed : BackupState
}

/** Puts the account, its messages and their files into one encrypted file. */
class BackupService(
    private val context: Context,
    private val account: Account,
    private val database: NovaDatabase,
    private val files: MediaFiles,
    private val settings: SettingsStore,
    private val awake: Awake,
) {
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    /** When the last backup was made. */
    val lastAt: Flow<Long?> = database.counters().observe(LAST_BACKUP)

    suspend fun write(target: Uri, password: String, withMedia: Boolean) {
        _state.value = BackupState.Running(0f)
        _state.value = try {
            awake.during(LONGEST_MS) { withContext(Dispatchers.IO) { writeTo(target, password, withMedia) } }
            database.counters().put(Counter(LAST_BACKUP, System.currentTimeMillis()))
            BackupState.Idle
        } catch (failure: Exception) {
            // Half a backup would only look like one.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) }
            if (failure is CancellationException) throw failure
            Log.w("Nova", "the backup failed", failure)
            BackupState.Failed
        }
    }

    private suspend fun writeTo(target: Uri, password: String, withMedia: Boolean) {
        val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("the file cannot be written")
        val media = if (withMedia) database.messages().localFiles().distinct().mapNotNull(files::find) else emptyList()
        val total = media.sumOf(File::length).coerceAtLeast(1)
        ZipOutputStream(SealedOutput(output, password)).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            zip.add(ACCOUNT, account.encode().inputStream())
            zip.add(SETTINGS, settings.encode().inputStream())
            for ((name, copy) in copyDatabase()) {
                zip.add(DATABASE + name, copy.inputStream())
                copy.delete()
            }
            zip.setLevel(Deflater.NO_COMPRESSION) // photos and videos cannot get any smaller
            var done = 0L
            for (file in media.filter(File::exists)) {
                zip.add(MEDIA + file.name, file.inputStream())
                done += file.length()
                _state.value = BackupState.Running((done.toFloat() / total).coerceAtMost(1f))
            }
        }
    }

    /** The log that belongs to the database is copied with it. Nothing changes either while a transaction is open. */
    private suspend fun copyDatabase(): Map<String, File> = database.withTransaction {
        NovaDatabase.files(context).filter(File::exists).associate { it.name to it.copyTo(files.scratch(), overwrite = true) }
    }

    private fun ZipOutputStream.add(name: String, content: InputStream) {
        putNextEntry(ZipEntry(name))
        content.use { it.copyTo(this) }
        closeEntry()
    }

    private companion object {
        const val LAST_BACKUP = "last backup"
        const val LONGEST_MS = 2 * 60 * 60_000L
    }
}

/** Puts everything from [backup] back in its place and returns the account. Nobody may be signed in meanwhile. */
fun unpackBackup(context: Context, backup: InputStream, password: String, files: MediaFiles, settings: SettingsStore): Account {
    val databaseFiles = NovaDatabase.files(context).associateBy { DATABASE + it.name }
    var account: Account? = null
    ZipInputStream(SealedInput(backup, password)).use { zip ->
        while (true) {
            val name = zip.nextEntry?.name ?: break
            when {
                name == ACCOUNT -> account = Account.decode(zip.readBytes())
                name == SETTINGS -> settings.restore(zip.readBytes())
                name in databaseFiles -> databaseFiles.getValue(name).run {
                    parentFile?.mkdirs()
                    outputStream().use { zip.copyTo(it) }
                }
                name.startsWith(MEDIA) -> files[File(name).name].outputStream().use { zip.copyTo(it) }
            }
        }
    }
    return account ?: throw IOException("the backup has no account")
}
