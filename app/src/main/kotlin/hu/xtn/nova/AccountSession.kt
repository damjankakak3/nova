package hu.xtn.nova

import android.content.Context
import android.util.Log
import hu.xtn.nova.account.Account
import hu.xtn.nova.chat.ChatService
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.engine.KeyExchange
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.protocol.client.ClientStore
import hu.xtn.nova.protocol.client.ViberClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** Everything that exists only while an account is signed in. */
class AccountSession(context: Context, val account: Account, settings: SettingsStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database = NovaDatabase.open(context)
    val client = ViberClient(account.credentials, account.profile, Counters(database)) { message, failure ->
        Log.i("Nova", message, failure)
    }
    val contacts = ContactService(database)
    val chats = ChatService(database)

    private val messageStore = MessageStore(database)
    private val keyExchange = KeyExchange(account, client, database, contacts, scope)

    init {
        keyExchange.register()
        client.start(scope)
    }

    fun close() {
        scope.cancel()
        database.close()
    }
}

private class Counters(database: NovaDatabase) : ClientStore {
    private val counters = database.counters()

    override suspend fun nextStartupCounter() = counters.increment("startup")
    override suspend fun communitiesCursor() = counters.get(COMMUNITIES_CURSOR) ?: 0
    suspend fun setCommunitiesCursor(token: Long) = counters.put(Counter(COMMUNITIES_CURSOR, token))

    private companion object {
        const val COMMUNITIES_CURSOR = "communities"
    }
}
