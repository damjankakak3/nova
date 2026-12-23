package hu.xtn.nova

import android.content.Context
import hu.xtn.nova.account.Account
import hu.xtn.nova.account.AccountStore
import hu.xtn.nova.connection.NetworkMonitor
import hu.xtn.nova.data.Contact
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.data.StoredPreKey
import hu.xtn.nova.protocol.e2e.PreKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
        val session = AccountSession(context, account, settings, network)
        session.database.keys().addPreKeys(preKeys.map(StoredPreKey::of))
        session.database.contacts().put(listOf(Contact(account.memberId, phone = phone)))
        accounts.save(account)
        session.start()
        _session.value = session
    }

    /** Forgets the account and everything stored for it on this phone. */
    fun signOut() {
        _session.value?.run {
            close()
            files.deleteAll()
            notifications.cancelAll()
        }
        _session.value = null
        NovaDatabase.delete(context)
        accounts.clear()
    }

    private fun open(account: Account) = AccountSession(context, account, settings, network).apply { start() }
}
