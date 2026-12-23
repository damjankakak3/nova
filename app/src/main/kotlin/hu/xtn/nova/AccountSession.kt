package hu.xtn.nova

import android.content.Context
import android.util.Log
import hu.xtn.nova.account.Account
import hu.xtn.nova.chat.ChatService
import hu.xtn.nova.contact.AddressBook
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.contact.PresenceService
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.engine.GroupKeys
import hu.xtn.nova.engine.Inbox
import hu.xtn.nova.engine.KeyExchange
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.engine.MessageTimers
import hu.xtn.nova.engine.Outbox
import hu.xtn.nova.engine.ReadReceipts
import hu.xtn.nova.engine.runCatchingNetwork
import hu.xtn.nova.group.GroupService
import hu.xtn.nova.protocol.client.ClientStore
import hu.xtn.nova.protocol.client.CommunitiesUpdate
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.ViberClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/** Everything that exists only while an account is signed in. */
class AccountSession(context: Context, val account: Account, settings: SettingsStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mediaDirectory = File(context.filesDir, "media")

    val database = NovaDatabase.open(context)
    private val counters = Counters(database)
    val client = ViberClient(account.credentials, account.profile, counters) { message, failure ->
        Log.i("Nova", message, failure)
    }

    private val messageStore = MessageStore(database)
    val contacts = ContactService(account, client, database, AddressBook(context), messageStore, scope)
    private val keyExchange = KeyExchange(account, client, database, contacts, scope)
    private val groupKeys = GroupKeys(account, client, database, keyExchange, scope)
    val groups = GroupService(account, client, database, contacts, keyExchange, groupKeys, messageStore, scope)
    val chats = ChatService(database)
    val presence = PresenceService(account, client, contacts, settings, scope)
    val inbox = Inbox(account, client, database, contacts, groups, keyExchange, groupKeys, messageStore)
    private val outbox = Outbox(account, client, database, contacts, groups, keyExchange, groupKeys, messageStore, scope)

    init {
        client.on(CommunitiesUpdate.TYPE) { counters.setCommunitiesCursor(CommunitiesUpdate.read(it).cursor) }
        contacts.register()
        presence.register()
        keyExchange.register()
        groups.register()
        inbox.register()
        outbox.start()
        MessageTimers(account, client, database, contacts, messageStore, mediaDirectory, scope).start()
        ReadReceipts(account, client, database, settings, scope).start()
        scope.launch { client.state.collectLatest { if (it is ConnectionState.Online) catchUp() } }
        client.start(scope)
    }

    private suspend fun catchUp() {
        runCatchingNetwork { groups.recover() }
        contacts.refreshSelf()
        runCatchingNetwork { contacts.syncAddressBook() }
        database.receivedTokens().prune(before = System.currentTimeMillis() - TOKEN_MEMORY_MS)
    }

    fun close() {
        scope.cancel()
        database.close()
    }

    private companion object {
        /** Longer than the server keeps messages for a device that is offline. */
        const val TOKEN_MEMORY_MS = 90L * 24 * 60 * 60_000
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
