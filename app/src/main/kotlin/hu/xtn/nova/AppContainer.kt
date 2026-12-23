package hu.xtn.nova

import android.content.Context
import hu.xtn.nova.account.Account
import hu.xtn.nova.account.AccountStore
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The objects that live as long as the process. */
class AppContainer(private val context: Context) {
    val settings = SettingsStore(context)
    private val accounts = AccountStore(context)
    private val _session = MutableStateFlow(accounts.account.value?.let(::open))

    /** Null while nobody is signed in. */
    val session: StateFlow<AccountSession?> = _session.asStateFlow()

    fun signIn(account: Account) {
        check(_session.value == null) { "already signed in" }
        accounts.save(account)
        _session.value = open(account)
    }

    /** Forgets the account and everything stored for it on this phone. */
    fun signOut() {
        _session.value?.close()
        _session.value = null
        NovaDatabase.delete(context)
        accounts.clear()
    }

    private fun open(account: Account) = AccountSession(context, account, settings)
}
