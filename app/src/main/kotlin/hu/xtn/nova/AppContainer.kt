package hu.xtn.nova

import android.content.Context
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.account.AccountStore
import hu.xtn.nova.backup.unpackBackup
import hu.xtn.nova.connection.NetworkMonitor
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.data.StoredPreKey
import hu.xtn.nova.media.MediaFiles
import hu.xtn.nova.protocol.e2e.PreKey
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The objects that live as long as the process. */
class AppContainer(private val context: Context) {
    val settings = SettingsStore(context)
    val network = NetworkMonitor(context)
    private val accounts = AccountStore(context)
    private val _session = MutableStateFlow(accounts.account.value?.let(::open))

    /** Null while nobody is signed in. */
    val session: StateFlow<AccountSession?> = _session.asStateFlow()

    /** Starts using [account]. The [preKeys] are those that were handed out before it was moved here. */
    suspend fun signIn(account: Account, phone: String = "", preKeys: List<PreKey> = emptyList()) {
        check(_session.value == null) { "already signed in" }
        settings.update { it.copy(isInvisibleOnServer = false) } // that was another account
        val session = AccountSession(context, account, settings, network)
        session.database.keys().addPreKeys(preKeys.map(StoredPreKey::of))
        session.database.contacts().put(listOf(Contact(account.memberId, phone = phone)))
        begin(session)
    }

    /**
     * Continues with the account and the messages of a backup. The sessions with other people have moved on since
     * it was made, so new ones are started; the keys of groups can catch up. What was waiting then may have been
     * sent long ago.
     */
    suspend fun restore(backup: InputStream, password: String) {
        check(_session.value == null) { "already signed in" }
        val files = MediaFiles(context)
        try {
            val saved = withContext(Dispatchers.IO) { backup.use { unpackBackup(context, it, password, files, settings) } }
            val session = AccountSession(context, Account.create(saved.credentials, saved.country, saved.keys), settings, network)
            session.database.withTransaction {
                session.database.keys().deleteAllSessions()
                session.database.outbox().removeAll()
                session.database.messages().giveUpQueued()
                session.groups.forgetRecovery()
            }
            begin(session)
        } catch (failure: Exception) {
            NovaDatabase.delete(context)
            files.deleteAll()
            throw if (failure is IllegalStateException && failure !is CancellationException) IOException("made by a newer version", failure) else failure
        }
    }

    private fun begin(session: AccountSession) {
        accounts.save(session.account)
        session.start()
        _session.value = session
    }

    /** Forgets the account and everything stored for it on this phone. */
    fun signOut() {
        _session.value?.run {
            close()
            files.deleteAll()
            notifications.cancelAll()
            shortcuts.removeAll()
        }
        _session.value = null
        NovaDatabase.delete(context)
        accounts.clear()
    }

    private fun open(account: Account) = AccountSession(context, account, settings, network).apply { start() }
}
