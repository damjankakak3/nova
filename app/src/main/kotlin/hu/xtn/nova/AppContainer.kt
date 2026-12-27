package hu.xtn.nova

import android.content.Context
import androidx.room.withTransaction
import hu.xtn.nova.account.Account
import hu.xtn.nova.account.AccountStore
import hu.xtn.nova.account.Country
import hu.xtn.nova.backup.unpackBackup
import hu.xtn.nova.connection.NetworkMonitor
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.data.StoredPreKey
import hu.xtn.nova.media.MediaFiles
import hu.xtn.nova.protocol.device.LinkedAccount
import hu.xtn.nova.protocol.e2e.PreKey
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The chats on this phone belong to another account than the one it has been linked to. */
class OtherAccount : Exception()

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
     * Uses an account that this phone has been linked to. The chats stay if the phone was signed in to the same account
     * before, which happens when the account is registered on another phone.
     */
    suspend fun link(linked: LinkedAccount) {
        val country = Country.ofCallingCode(linked.callingCode).code
        val account = Account.create(linked.credentials, country, linked.keys, isLinked = true)
        val previous = _session.value
        if (previous != null && previous.account.memberId != account.memberId) throw OtherAccount()
        if (previous == null) settings.update { it.copy(isInvisibleOnServer = false) }
        val current = previous ?: AccountSession(context, account, settings, network)
        current.database.withTransaction {
            current.forgetSessions()
            current.contacts.forgetRevision()
            current.database.keys().deleteAllPreKeys()
            current.database.keys().addPreKeys(linked.preKeys.map(StoredPreKey::of))
            current.database.counters().skipLogins(linked.logins)
            val contacts = current.database.contacts()
            if (contacts.find(account.memberId) == null) contacts.put(listOf(Contact(account.memberId, phone = linked.phone)))
        }
        previous?.close()
        begin(if (previous == null) current else AccountSession(context, account, settings, network))
    }

    /** Sessions are lost with the device they were made for, and so is what was waiting to be sent in them. */
    private suspend fun AccountSession.forgetSessions() {
        database.keys().deleteAllSessions()
        database.outbox().removeAll()
        database.messages().giveUpQueued()
        groups.forgetRecovery()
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
            val account = Account.create(saved.credentials, saved.country, saved.keys, saved.isLinked)
            val session = AccountSession(context, account, settings, network)
            session.database.withTransaction { session.forgetSessions() }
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
