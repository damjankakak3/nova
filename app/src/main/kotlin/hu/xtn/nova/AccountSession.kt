package hu.xtn.nova

import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import hu.xtn.nova.account.Account
import hu.xtn.nova.backup.BackupService
import hu.xtn.nova.call.CallService
import hu.xtn.nova.chat.ChatService
import hu.xtn.nova.connection.Awake
import hu.xtn.nova.connection.NetworkMonitor
import hu.xtn.nova.contact.AddressBook
import hu.xtn.nova.contact.ContactService
import hu.xtn.nova.contact.PresenceService
import hu.xtn.nova.data.Counter
import hu.xtn.nova.data.CounterDao
import hu.xtn.nova.data.NovaDatabase
import hu.xtn.nova.data.SettingsStore
import hu.xtn.nova.device.DeviceService
import hu.xtn.nova.engine.GroupKeys
import hu.xtn.nova.engine.Inbox
import hu.xtn.nova.engine.KeyExchange
import hu.xtn.nova.engine.MessageStore
import hu.xtn.nova.engine.MessageTimers
import hu.xtn.nova.engine.Outbox
import hu.xtn.nova.engine.ReadReceipts
import hu.xtn.nova.engine.runCatchingNetwork
import hu.xtn.nova.group.GroupService
import hu.xtn.nova.link.LinkPreviews
import hu.xtn.nova.media.MediaFiles
import hu.xtn.nova.media.MediaPreparer
import hu.xtn.nova.media.MediaService
import hu.xtn.nova.media.VideoCompressor
import hu.xtn.nova.media.VoiceRecorder
import hu.xtn.nova.notification.ChatShortcuts
import hu.xtn.nova.notification.Notifications
import hu.xtn.nova.protocol.call.CallSignalsReply
import hu.xtn.nova.protocol.call.HangUpReply
import hu.xtn.nova.protocol.chat.ResendRequested
import hu.xtn.nova.protocol.client.ClientStore
import hu.xtn.nova.protocol.client.CommunitiesUpdate
import hu.xtn.nova.protocol.client.ConnectionState
import hu.xtn.nova.protocol.client.OfflineMessagesDelivered
import hu.xtn.nova.protocol.client.ViberClient
import hu.xtn.nova.protocol.media.MediaServer
import hu.xtn.nova.protocol.media.MediaToken
import hu.xtn.nova.protocol.transport.ServerAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Everything that exists only while an account is signed in. */
class AccountSession(context: Context, val account: Account, private val settings: SettingsStore, private val network: NetworkMonitor) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database = NovaDatabase.open(context)
    private val counters = Counters(database)
    private val awake = Awake(context)
    /** `adb shell setprop log.tag.Nova DEBUG` shows the type and size of every message from the next start on. */
    private val isTracing = Log.isLoggable("Nova", Log.DEBUG)
    val client = ViberClient(
        account.credentials, account.profile, counters, ::chooseServer, awake::forAMoment,
        trace = { if (isTracing) Log.d("Nova", it()) },
    ) { message, failure -> Log.i("Nova", message, failure) }

    private val messageStore = MessageStore(database, settings)
    val contacts = ContactService(account, client, database, AddressBook(context), messageStore, scope)
    private val keyExchange = KeyExchange(account, client, database, contacts, scope)
    private val groupKeys = GroupKeys(account, client, database, keyExchange, scope)
    val groups = GroupService(account, client, database, contacts, keyExchange, groupKeys, messageStore, scope)
    val chats = ChatService(database)
    val presence = PresenceService(account, client, contacts, settings, scope)
    val inbox = Inbox(account, client, database, contacts, groups, keyExchange, groupKeys, messageStore, scope)
    val devices = DeviceService(account, client)
    val calls = CallService(context, account, client, database, contacts, groups, messageStore, settings, awake, scope)
    private val outbox = Outbox(account, client, database, contacts, groups, keyExchange, groupKeys, messageStore, scope)

    val files = MediaFiles(context)
    private val videos = VideoCompressor(context, settings)
    val media = MediaService(
        context, client, database,
        MediaServer(OkHttpClient(), MediaToken(client)::get, account.profile, account.credentials.udid),
        files, videos, settings, awake, scope,
    )
    val backup = BackupService(context, account, database, files, settings, awake)
    val shortcuts = ChatShortcuts(context, database, scope)
    val notifications = Notifications(context, database, settings, shortcuts, scope)
    val linkPreviews = LinkPreviews(database, settings)
    val preparer = MediaPreparer(context, files, videos, settings)
    val voiceRecorder = VoiceRecorder(context, files)

    /** Connects. Nothing is received before this. */
    fun start() {
        val unimportant = listOf(OfflineMessagesDelivered.TYPE, ResendRequested.TYPE, CallSignalsReply.TYPE, HangUpReply.TYPE)
        for (type in unimportant) client.on(type) {}
        client.on(CommunitiesUpdate.TYPE) { counters.setCommunitiesCursor(CommunitiesUpdate.read(it).cursor) }
        contacts.register()
        presence.register()
        keyExchange.register()
        groups.register()
        inbox.register()
        devices.register()
        calls.register()
        outbox.start()
        media.start(inbox.arrivals)
        shortcuts.start()
        notifications.start(merge(inbox.arrivals, calls.missed))
        MessageTimers(account, client, database, contacts, messageStore, files, scope).start()
        ReadReceipts(account, client, database, settings, scope).start()
        presence.start()
        scope.launch { client.state.collectLatest { if (it is ConnectionState.Online) catchUp() } }
        connect()
    }

    /** Connects while the user wants that, and again when the network or the chosen server changes. */
    private fun connect() {
        scope.launch {
            settings.settings.map { it.isConnected }.distinctUntilChanged().collect { if (it) client.start(scope) else client.stop() }
        }
        scope.launch {
            val app = ProcessLifecycleOwner.get().lifecycle
            combine(app.currentStateFlow, settings.settings) { state, chosen ->
                // An app in the background does not count as online, which hides the user until the server does.
                state.isAtLeast(Lifecycle.State.STARTED) && (!chosen.isInvisible || chosen.isInvisibleOnServer)
            }.distinctUntilChanged().collect(client::setInForeground)
        }
        scope.launch { settings.settings.map { it.server }.distinctUntilChanged().drop(1).collect { client.reconnect() } }
        scope.launch { network.network.map { it?.id }.distinctUntilChanged().drop(1).filterNotNull().collect { client.reconnect() } }
    }

    private fun chooseServer(failures: Int): ServerAddress =
        ServerAddress.parse(settings.settings.value.server) ?: ServerAddress.KNOWN[failures % ServerAddress.KNOWN.size]

    private suspend fun catchUp() {
        runCatchingNetwork { groups.recover() }
        contacts.refreshSelf()
        // The phone does not look for linked devices. They have to start the sessions in which it sends them what it sends to others.
        if (account.isLinked) runCatchingNetwork { keyExchange.refresh(account.memberId) }
        calls.refreshRunning()
        runCatchingNetwork { contacts.syncAddressBook() }
        files.deleteUnused(database)
        database.receivedTokens().prune(before = System.currentTimeMillis() - TOKEN_MEMORY_MS)
    }

    /** Runs something that should be finished even if the screen that started it is closed. */
    fun launch(action: suspend () -> Unit) {
        scope.launch { action() }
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

/** Lets the server see that a device goes on after it has logged in [count] times without this database. */
suspend fun CounterDao.skipLogins(count: Long) = put(Counter(LOGINS, maxOf(get(LOGINS) ?: 0, count)))

private const val LOGINS = "startup"

private class Counters(database: NovaDatabase) : ClientStore {
    private val counters = database.counters()

    override suspend fun nextStartupCounter() = counters.increment(LOGINS)
    override suspend fun addressBookRevision() = counters.get(ContactService.PHONE_ADDRESS_BOOK)?.toInt() ?: 1
    override suspend fun communitiesCursor() = counters.get(COMMUNITIES_CURSOR) ?: 0
    suspend fun setCommunitiesCursor(token: Long) = counters.put(Counter(COMMUNITIES_CURSOR, token))

    private companion object {
        const val COMMUNITIES_CURSOR = "communities"
    }
}
